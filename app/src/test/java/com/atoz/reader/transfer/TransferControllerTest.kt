package com.atoz.reader.transfer

import com.atoz.reader.core.AppDispatchers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files

class TransferControllerTest {

    private val dispatchers = object : AppDispatchers {
        override val io = Dispatchers.IO
        override val default = Dispatchers.Default
        override val main = Dispatchers.Unconfined
    }

    private lateinit var root: File
    private lateinit var targetDir: File
    private var controller: TransferController? = null

    @Before
    fun setUp() {
        root = Files.createTempDirectory("reader-transfer-controller").toFile()
        targetDir = File(root, "target").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        controller?.let { c ->
            if (c.state.value.running) runBlocking { c.stop(TransferStopReason.USER_CLOSE) }
        }
        root.deleteRecursively()
    }

    private fun fakeWlan(): List<LanInterface> =
        listOf(LanInterface("wlan0", InetAddress.getByName("192.168.1.50"), isUp = true, isLoopback = false))

    private fun newController(
        now: () -> Long,
        interfaces: () -> List<LanInterface> = { fakeWlan() },
        range: IntRange = freePortRange(),
    ): TransferController = TransferController(
        dispatchers = dispatchers,
        clock = now,
        interfaceProvider = interfaces,
        portRange = range,
        startTicker = false,
        tickIntervalMs = 50L,
    ).also { controller = it }

    @Test
    fun selectLanIpFiltersLoopbackDownIpv6AndNonSiteLocal() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val ipv6 = InetAddress.getByName("fe80::1")
        val siteLocal = InetAddress.getByName("192.168.1.20")
        val publicAddr = InetAddress.getByName("8.8.8.8")
        val linkLocal = InetAddress.getByName("169.254.3.4")

        assertNull(selectLanIp(emptyList()))
        assertNull(selectLanIp(listOf(LanInterface("lo", loopback, true, true))))
        assertNull(selectLanIp(listOf(LanInterface("eth0", siteLocal, isUp = false, isLoopback = false))))
        assertNull(selectLanIp(listOf(LanInterface("rmnet0", publicAddr, true, false))))
        assertNull(selectLanIp(listOf(LanInterface("eth0", ipv6, true, false))))

        // 第一个满足条件（站点本地 IPv4）的地址。
        assertEquals(
            "192.168.1.20",
            selectLanIp(
                listOf(
                    LanInterface("rmnet0", publicAddr, true, false),
                    LanInterface("eth0", siteLocal, true, false),
                    LanInterface("wlan0", InetAddress.getByName("10.0.0.5"), true, false),
                ),
            ),
        )
        // 网卡名含 wlan：即使不是站点本地地址也接受（按需求规则）。
        assertEquals("169.254.3.4", selectLanIp(listOf(LanInterface("wlan0", linkLocal, true, false))))
        assertEquals("10.0.0.5", selectLanIp(listOf(LanInterface("WLAN1", InetAddress.getByName("10.0.0.5"), true, false))))
    }

    @Test
    fun startProbesNextPortWhenFirstIsBusyAndStopClosesPort() = runBlocking {
        val range = freePortRange(6)
        val blocker = ServerSocket(range.first)
        try {
            val c = newController(now = { 1000L }, range = range)
            val result = c.start(targetDir)
            assertTrue(result.isSuccess)
            val info = result.getOrThrow()
            assertTrue("port=${info.port}", info.port > range.first && info.port <= range.last)
            assertEquals("http://192.168.1.50:${info.port}/", info.url)
            assertEquals(targetDir.canonicalPath, info.targetDir)

            val snap = c.state.value
            assertTrue(snap.running)
            assertEquals(info.url, snap.url)
            assertEquals("192.168.1.50", snap.ip)
            assertEquals(info.port, snap.port)
            assertEquals(1000L, snap.lastActivityAt)
            assertEquals(TransferController.IDLE_TIMEOUT_MS, snap.remainingIdleMillis)
            assertNull(snap.stopReason)

            // 服务真实可用。
            val res = httpRequest("GET", "http://127.0.0.1:${info.port}/")
            assertEquals(200, res.code)
            assertTrue(res.body.contains("隔空传书"))

            c.stop(TransferStopReason.USER_CLOSE)
            assertFalse(c.state.value.running)
            assertEquals(TransferStopReason.USER_CLOSE, c.state.value.stopReason)
            assertTrue(runCatching { Socket("127.0.0.1", info.port).use { } }.isFailure)
        } finally {
            blocker.close()
        }
    }

    @Test
    fun idleTimeoutOnlyStopsAfterMoreThanSixtySecondsWithoutActivity() = runBlocking {
        var now = 1_000_000L
        val c = newController(now = { now })
        val info = c.start(targetDir).getOrThrow()

        now += 15_000L
        c.tick(now)
        assertTrue(c.state.value.running)
        assertEquals(45_000L, c.state.value.remainingIdleMillis)

        now = 1_000_000L + 60_000L
        c.tick(now)
        assertTrue(c.state.value.running)
        assertEquals(0L, c.state.value.remainingIdleMillis)

        now = 1_000_000L + 60_001L
        c.tick(now)
        assertFalse(c.state.value.running)
        assertEquals(TransferStopReason.IDLE_TIMEOUT, c.state.value.stopReason)
        assertEquals(0L, c.state.value.remainingIdleMillis)
        assertTrue(runCatching { Socket("127.0.0.1", info.port).use { } }.isFailure)
    }

    @Test
    fun activeUploadsPauseIdleCountdownAndFinishResetsIt() = runBlocking {
        var now = 2_000_000L
        val c = newController(now = { now })
        val info = c.start(targetDir).getOrThrow()
        val port = info.port

        val socket = Socket("127.0.0.1", port)
        socket.soTimeout = 8000
        val out = socket.getOutputStream()
        out.write(
            ("POST /upload?name=slow.txt HTTP/1.1\r\nHost: 127.0.0.1\r\n" +
                "Content-Length: 5\r\nConnection: close\r\n\r\n").toByteArray(),
        )
        out.flush()
        awaitUntil(description = "upload started") { c.state.value.activeUploads == 1 }

        // 上传进行中：时间过去很久也不停止，也不倒计时。
        now += 500_000L
        c.tick(now)
        c.tick(now + 100_000L)
        assertTrue(c.state.value.running)
        assertEquals(1, c.state.value.activeUploads)
        assertEquals(TransferController.IDLE_TIMEOUT_MS, c.state.value.remainingIdleMillis)

        // 上传完成：以完成时刻重新开始 60 秒空闲计时。
        now += 600_000L
        val finishedAt = now
        out.write("HELLO".toByteArray())
        out.flush()
        awaitUntil(description = "upload finished") {
            c.state.value.activeUploads == 0 && c.state.value.uploadedFiles.size == 1
        }
        socket.close()
        assertEquals("slow.txt", c.state.value.uploadedFiles.single().name)
        assertEquals(5L, c.state.value.uploadedFiles.single().size)
        assertEquals(finishedAt, c.state.value.lastActivityAt)
        assertEquals(TransferController.IDLE_TIMEOUT_MS, c.state.value.remainingIdleMillis)
        assertTrue(File(targetDir, "slow.txt").isFile)

        c.tick(finishedAt + 30_000L)
        assertTrue(c.state.value.running)
        assertEquals(30_000L, c.state.value.remainingIdleMillis)
        c.tick(finishedAt + 60_000L)
        assertTrue(c.state.value.running)
        c.tick(finishedAt + 60_001L)
        assertFalse(c.state.value.running)
        assertEquals(TransferStopReason.IDLE_TIMEOUT, c.state.value.stopReason)
    }

    @Test
    fun doneEndpointStopsControllerWithPageDoneReason() = runBlocking {
        val c = newController(now = { 5000L })
        val info = c.start(targetDir).getOrThrow()
        runCatching {
            rawStatusLine(
                info.port,
                "POST /done HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
            )
        }
        awaitUntil(description = "page done stop") { !c.state.value.running }
        assertEquals(TransferStopReason.PAGE_DONE, c.state.value.stopReason)
        assertTrue(runCatching { Socket("127.0.0.1", info.port).use { } }.isFailure)
    }

    @Test
    fun manualStopKeepsUploadedFilesListedAndClosesPort() = runBlocking {
        val c = newController(now = { 7000L })
        val info = c.start(targetDir).getOrThrow()
        val res = uploadText(info.port, "a.txt", "hello")
        assertEquals(200, res.code)
        awaitUntil(description = "uploaded file recorded") { c.state.value.uploadedFiles.size == 1 }
        assertEquals(File(targetDir, "a.txt").absolutePath, c.state.value.uploadedFiles.single().path)
        assertEquals(0, c.state.value.activeUploads)

        c.stop(TransferStopReason.USER_CLOSE)
        val snap = c.state.value
        assertFalse(snap.running)
        assertEquals(TransferStopReason.USER_CLOSE, snap.stopReason)
        assertEquals(1, snap.uploadedFiles.size)
        assertEquals(0L, snap.remainingIdleMillis)
        assertTrue(runCatching { Socket("127.0.0.1", info.port).use { } }.isFailure)
    }

    @Test
    fun startFailsWithoutLanAddressOrUsableDirectory() = runBlocking {
        val noIp = newController(now = { 0L }, interfaces = { emptyList() })
        assertTrue(noIp.start(targetDir).isFailure)
        assertFalse(noIp.state.value.running)

        val badDir = newController(now = { 0L })
        assertTrue(badDir.start(File(root, "missing-dir")).isFailure)
        assertFalse(badDir.state.value.running)

        val fileAsDir = File(root, "plain.txt").apply { writeText("x") }
        assertTrue(badDir.start(fileAsDir).isFailure)
        assertFalse(badDir.state.value.running)
    }
}
