package com.atoz.reader.transfer

import fi.iki.elonen.NanoHTTPD
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class TransferServerTest {

    private lateinit var root: File
    private lateinit var targetDir: File
    private var server: TransferServer? = null

    @Before
    fun setUp() {
        root = Files.createTempDirectory("reader-transfer-server").toFile()
        targetDir = File(root, "target").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        runCatching { server?.stop() }
        root.deleteRecursively()
    }

    private fun startServer(
        dir: File = targetDir,
        onDone: () -> Unit = {},
        onStarted: () -> Unit = {},
        onFinished: (UploadedFileInfo?) -> Unit = {},
    ): TransferServer {
        val s = TransferServer(
            port = findFreePort(),
            targetDir = dir,
            onDone = onDone,
            onUploadStarted = onStarted,
            onUploadFinished = onFinished,
        )
        s.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
        server = s
        return s
    }

    @Test
    fun getRootServesEmbeddedUploadPage() {
        val s = startServer()
        val res = httpRequest("GET", "http://127.0.0.1:${s.listeningPort}/")
        assertEquals(200, res.code)
        assertTrue(res.contentType.orEmpty().contains("text/html"))
        val html = res.body
        assertTrue(html.contains("隔空传书"))
        assertTrue(html.contains("/upload"))
        assertTrue(html.contains("/done"))
        assertTrue(html.contains("type=\"file\""))
        assertTrue(html.contains("multiple"))
        // 页面不引用任何外链资源。
        assertFalse(html.contains("http://"))
        assertFalse(html.contains("https://"))
        assertFalse(html.contains("<script src"))
        assertFalse(html.contains("<link "))

        assertEquals(404, httpRequest("GET", "http://127.0.0.1:${s.listeningPort}/unknown").code)
    }

    @Test
    fun uploadTxtStreamsToTargetAndReturnsJson() {
        val started = AtomicInteger()
        val finished = CopyOnWriteArrayList<UploadedFileInfo?>()
        val s = startServer(
            onStarted = { started.incrementAndGet() },
            onFinished = { finished.add(it) },
        )
        val content = "第一章 测试\r\n第二行内容\n"
        val bytes = content.toByteArray(Charsets.UTF_8)
        val res = uploadText(s.listeningPort, "我的书.txt", content)
        assertEquals(200, res.code)
        assertTrue(res.contentType.orEmpty().contains("application/json"))
        assertTrue(res.body.contains("\"name\":\"我的书.txt\""))
        assertTrue(res.body.contains("\"size\":${bytes.size}"))

        val file = File(targetDir, "我的书.txt")
        assertTrue(file.isFile)
        assertArrayEquals(bytes, file.readBytes())
        assertFalse(File(targetDir, "我的书.txt.part").exists())

        assertEquals(1, started.get())
        assertEquals(1, finished.size)
        assertEquals("我的书.txt", finished[0]!!.name)
        assertEquals(bytes.size.toLong(), finished[0]!!.size)
        assertEquals(file.absolutePath, finished[0]!!.path)
        assertEquals(0, s.activeUploadCount)
    }

    @Test
    fun uploadsEpubWithLowercaseExtension() {
        val s = startServer()
        val bytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x7F, 0xFF.toByte())
        val res = httpRequest(
            "POST",
            uploadUrl(s.listeningPort, "我的 书.EPUB"),
            bytes,
        )
        assertEquals(200, res.code)
        assertTrue(res.body.contains("\"name\":\"我的 书.epub\""))
        val saved = File(targetDir, "我的 书.epub")
        assertTrue(saved.isFile)
        assertArrayEquals(bytes, saved.readBytes())
        // 同名再传按 epub 扩展名编号，不覆盖原文件。
        val res2 = httpRequest("POST", uploadUrl(s.listeningPort, "我的 书.EPUB"), bytes)
        assertTrue(res2.body.contains("\"name\":\"我的 书(1).epub\""))
        assertTrue(File(targetDir, "我的 书(1).epub").isFile)
    }

    @Test
    fun uploadsLargerBinarySafeTxtStreaming() {
        val s = startServer()
        val content = buildString { repeat(30_000) { append("第").append(it).append("行 测试内容 with ascii.\n") } }
        val bytes = content.toByteArray(Charsets.UTF_8)
        assertTrue(bytes.size > 512 * 1024)
        val res = uploadText(s.listeningPort, "big.txt", content)
        assertEquals(200, res.code)
        assertTrue(res.body.contains("\"size\":${bytes.size}"))
        assertArrayEquals(bytes, File(targetDir, "big.txt").readBytes())
    }

    @Test
    fun rejectsNonTxtAndInvalidNames() {
        val s = startServer()
        val names = listOf("a.pdf", "noext", ".txt", "..", "foo..bar.txt", "evil\u0000.txt", "a/b/..", "...txt", "a.txt.exe")
        for (name in names) {
            val res = httpRequest("POST", uploadUrl(s.listeningPort, name), "data".toByteArray())
            assertEquals("name=$name 应被拒绝", 400, res.code)
            assertTrue("name=$name body=${res.body}", res.body.contains("\"ok\":false"))
        }
        assertTrue(targetDir.listFiles()!!.isEmpty())
        assertEquals(0, s.activeUploadCount)
    }

    @Test
    fun sanitizesTraversalAndPathNamesInsideTargetDir() {
        val s = startServer()
        val cases = listOf(
            "../evil.txt" to "evil.txt",
            "a/b.txt" to "b.txt",
            "sub/../../x.txt" to "x.txt",
            "C:\\Windows\\..\\hack.txt" to "hack.txt",
        )
        var index = 0
        for ((raw, expected) in cases) {
            val res = uploadText(s.listeningPort, raw, "content-$index")
            assertEquals("raw=$raw", 200, res.code)
            assertTrue("raw=$raw body=${res.body}", res.body.contains("\"name\":\"$expected\""))
            val file = File(targetDir, expected)
            assertTrue("raw=$raw 应落在目标目录内", file.isFile)
            assertEquals("content-$index", file.readText())
            index++
        }
        // 原始查询串直接发 name=..%2Fevil.txt（解码后为 ../evil.txt）→ 清洗为 evil.txt，重名后为 evil(1).txt。
        val rawQuery = "http://127.0.0.1:${s.listeningPort}/upload?name=..%2Fevil.txt"
        val res2 = httpRequest("POST", rawQuery, "raw-traversal".toByteArray())
        assertEquals(200, res2.code)
        assertTrue(res2.body.contains("\"name\":\"evil(1).txt\""))
        assertTrue(File(targetDir, "evil(1).txt").isFile)
        assertTrue(File(targetDir, "evil.txt").isFile)

        // 二次编码：解码一次后仍是 "..%2Fevil.txt"（含 ".."）→ 拒绝。
        val doubleEncoded = "http://127.0.0.1:${s.listeningPort}/upload?name=..%252Fevil.txt"
        assertEquals(400, httpRequest("POST", doubleEncoded, "x".toByteArray()).code)

        // 目标目录之外没有写出任何文件或子目录。
        assertEquals(setOf("target"), root.listFiles()!!.map { it.name }.toSet())
        assertFalse(File(targetDir, "a").exists())
        assertFalse(File(targetDir, "sub").exists())
        assertFalse(File(targetDir, "C:").exists())
    }

    @Test
    fun sanitizeFunctionHandlesEdgeCases() {
        assertEquals("c.txt", sanitizeUploadFileName("a/b\\c.txt"))
        assertEquals("x.txt", sanitizeUploadFileName("../../x.TXT"))
        assertEquals("spaced.txt", sanitizeUploadFileName("  spaced.txt  "))
        assertEquals("book.txt", sanitizeUploadFileName("dir/book.Txt"))
        assertEquals("novel.epub", sanitizeUploadFileName("a/b\\novel.EPUB"))
        assertEquals("x.epub", sanitizeUploadFileName("../../x.Epub"))
        assertNull(sanitizeUploadFileName(""))
        assertNull(sanitizeUploadFileName(".epub"))
        assertNull(sanitizeUploadFileName("evil.epub.exe"))
        assertNull(sanitizeUploadFileName(".."))
        assertNull(sanitizeUploadFileName("a/b/.."))
        assertNull(sanitizeUploadFileName("evil.exe"))
        assertNull(sanitizeUploadFileName("noext"))
        assertNull(sanitizeUploadFileName(".txt"))
        assertNull(sanitizeUploadFileName("bad\u0001name.txt"))
        assertNull(sanitizeUploadFileName("a..b.txt"))
        assertEquals(200, sanitizeUploadFileName("a".repeat(500) + ".txt")!!.length)
    }

    @Test
    fun truncatesOverlongFilename() {
        val s = startServer()
        val asciiName = "a".repeat(260) + ".txt"
        val res = uploadText(s.listeningPort, asciiName, "x")
        assertEquals(200, res.code)
        val savedAscii = targetDir.listFiles()!!.filter { it.name.endsWith(".txt") }
        assertEquals(1, savedAscii.size)
        assertTrue(savedAscii[0].name.length <= 200)
        assertTrue(savedAscii[0].name.endsWith(".txt"))
        assertEquals("x", savedAscii[0].readText())

        val chineseName = "长".repeat(300) + ".txt"
        val res2 = uploadText(s.listeningPort, chineseName, "y")
        assertEquals(200, res2.code)
        val all = targetDir.listFiles()!!.filter { it.name.endsWith(".txt") }
        assertEquals(2, all.size)
        val savedChinese = all.single { it.name != savedAscii[0].name }
        assertTrue(savedChinese.name.length <= 200)
        assertTrue(savedChinese.name.endsWith(".txt"))
        assertEquals("y", savedChinese.readText())
    }

    @Test
    fun duplicateNamesGetNumberedSuffixes() {
        val s = startServer()
        val r1 = uploadText(s.listeningPort, "book.txt", "first")
        val r2 = uploadText(s.listeningPort, "book.txt", "second")
        val r3 = uploadText(s.listeningPort, "book.TXT", "third")
        assertTrue(r1.body.contains("\"name\":\"book.txt\""))
        assertTrue(r2.body.contains("\"name\":\"book(1).txt\""))
        assertTrue(r3.body.contains("\"name\":\"book(2).txt\""))
        assertEquals("first", File(targetDir, "book.txt").readText())
        assertEquals("second", File(targetDir, "book(1).txt").readText())
        assertEquals("third", File(targetDir, "book(2).txt").readText())
    }

    @Test
    fun rejectsMissingContentLengthWith411() {
        val s = startServer()
        val status = rawStatusLine(
            s.listeningPort,
            "POST /upload?name=a.txt HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n",
        )
        assertTrue("status=$status", status.contains(" 411 "))
        assertTrue(targetDir.listFiles()!!.isEmpty())
    }

    @Test
    fun rejectsPayloadBeyondOneGigabyteWith413() {
        val s = startServer()
        val tooLarge = TransferServer.MAX_FILE_BYTES + 1
        val status = rawStatusLine(
            s.listeningPort,
            "POST /upload?name=a.txt HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: $tooLarge\r\nConnection: close\r\n\r\n",
        )
        assertTrue("status=$status", status.contains(" 413 "))
        assertTrue(targetDir.listFiles()!!.isEmpty())
        assertEquals(0, s.activeUploadCount)
    }

    @Test
    fun returns500WhenTargetDirectoryUnavailable() {
        val notADir = File(root, "not-a-dir.txt").apply { writeText("x") }
        val s = startServer(dir = notADir)
        val res = uploadText(s.listeningPort, "a.txt", "abc")
        assertEquals(500, res.code)
        assertTrue(res.body.contains("\"ok\":false"))
        assertEquals(0, s.activeUploadCount)
    }

    @Test
    fun incompleteBodyReturnsErrorAndCleansUpPartialFiles() {
        val started = AtomicInteger()
        val finished = CopyOnWriteArrayList<UploadedFileInfo?>()
        val s = startServer(
            onStarted = { started.incrementAndGet() },
            onFinished = { finished.add(it) },
        )
        Socket("127.0.0.1", s.listeningPort).use { socket ->
            socket.soTimeout = 5000
            val out = socket.getOutputStream()
            out.write(
                ("POST /upload?name=partial.txt HTTP/1.1\r\nHost: 127.0.0.1\r\n" +
                    "Content-Length: 10\r\nConnection: close\r\n\r\nabc").toByteArray(),
            )
            out.flush()
            socket.shutdownOutput()
            val line = socket.getInputStream().bufferedReader(Charsets.UTF_8).readLine() ?: ""
            assertTrue("status=$line", line.contains(" 500 ") || line.contains(" 400 "))
        }
        awaitUntil(description = "upload finished callback") { finished.size == 1 }
        assertNull(finished[0])
        assertEquals(1, started.get())
        assertTrue(targetDir.listFiles()!!.isEmpty())
        assertEquals(0, s.activeUploadCount)
    }

    @Test
    fun doneEndpointInvokesCallbackAndKeepsServerUntilStopped() {
        val doneCount = AtomicInteger()
        val s = startServer(onDone = { doneCount.incrementAndGet() })
        val res = httpRequest("POST", "http://127.0.0.1:${s.listeningPort}/done", ByteArray(0))
        assertEquals(200, res.code)
        assertTrue(res.body.contains("\"ok\":true"))
        assertEquals(1, doneCount.get())
        // 单独使用服务端时 /done 只回调，不自行关闭（由 Controller 决定停止）。
        assertEquals(200, httpRequest("GET", "http://127.0.0.1:${s.listeningPort}/").code)
    }
}
