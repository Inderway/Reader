package com.atoz.reader.transfer

import com.atoz.reader.core.AppDispatchers
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections

enum class TransferStopReason {
    USER_CLOSE,
    PAGE_DONE,
    IDLE_TIMEOUT,
    LEFT_PAGE,
}

data class TransferStartInfo(
    val url: String,
    val ip: String,
    val port: Int,
    val targetDir: String,
)

data class TransferSnapshot(
    val running: Boolean = false,
    val url: String? = null,
    val ip: String? = null,
    val port: Int? = null,
    val targetDir: String? = null,
    val activeUploads: Int = 0,
    val uploadedFiles: List<UploadedFileInfo> = emptyList(),
    val lastActivityAt: Long = 0L,
    val remainingIdleMillis: Long = 0L,
    val stopReason: TransferStopReason? = null,
)

data class LanInterface(
    val name: String,
    val address: InetAddress,
    val isUp: Boolean,
    val isLoopback: Boolean,
)

/** 局域网地址选择：非回环、IPv4、且为站点本地地址或网卡名包含 wlan，取第一个满足条件的地址。 */
fun selectLanIp(candidates: List<LanInterface>): String? {
    for (candidate in candidates) {
        if (!candidate.isUp || candidate.isLoopback) continue
        val address = candidate.address
        if (address !is Inet4Address) continue
        if (address.isLoopbackAddress || address.isAnyLocalAddress) continue
        if (address.isSiteLocalAddress || candidate.name.contains("wlan", ignoreCase = true)) {
            address.hostAddress?.let { return it }
        }
    }
    return null
}

fun enumerateLanInterfaces(): List<LanInterface> {
    val result = ArrayList<LanInterface>()
    val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return result
    for (networkInterface in Collections.list(interfaces)) {
        val up = runCatching { networkInterface.isUp }.getOrDefault(false)
        val loopbackInterface = runCatching { networkInterface.isLoopback }.getOrDefault(false)
        val name = networkInterface.name.orEmpty()
        for (address in Collections.list(networkInterface.inetAddresses)) {
            result.add(
                LanInterface(
                    name = name,
                    address = address,
                    isUp = up,
                    isLoopback = loopbackInterface || address.isLoopbackAddress,
                ),
            )
        }
    }
    // 优先 wlan 网卡：手机同时开 WiFi 与移动数据时，避免把蜂窝网卡的站点本地地址当成局域网地址。
    result.sortByDescending { it.name.contains("wlan", ignoreCase = true) }
    return result
}

/**
 * 隔空传书的服务生命周期：端口探测、局域网地址、空闲计时与停止。
 * 时钟、网卡枚举、端口范围、是否启动后台计时协程都可注入，便于 JVM 单测直接驱动 tick()。
 */
class TransferController(
    private val dispatchers: AppDispatchers,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val interfaceProvider: () -> List<LanInterface> = ::enumerateLanInterfaces,
    private val portRange: IntRange = DEFAULT_PORT_RANGE,
    private val startTicker: Boolean = true,
    private val tickIntervalMs: Long = 500L,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val lock = Any()
    private val _state = MutableStateFlow(TransferSnapshot())
    val state: StateFlow<TransferSnapshot> = _state.asStateFlow()

    private var server: TransferServer? = null
    private var activeToken: Any? = null
    private var tickerJob: Job? = null

    suspend fun start(targetDir: File): Result<TransferStartInfo> = withContext(dispatchers.io) {
        if (_state.value.running) stopInternal(TransferStopReason.USER_CLOSE)
        val dir = runCatching { targetDir.canonicalFile }.getOrNull()
            ?: return@withContext Result.failure(IOException("目标文件夹不可用"))
        if (!dir.isDirectory) return@withContext Result.failure(IOException("目标文件夹不可用"))
        val ip = selectLanIp(interfaceProvider())
            ?: return@withContext Result.failure(IOException("未找到局域网地址，请确认手机已连接 WiFi"))

        val token = Any()
        var startedServer: TransferServer? = null
        var lastError: Exception? = null
        for (port in portRange) {
            val candidate = TransferServer(
                port = port,
                targetDir = dir,
                onActivity = { handleActivity(token) },
                onUploadStarted = { handleUploadStarted(token) },
                onUploadFinished = { info -> handleUploadFinished(token, info) },
                onDone = { requestStop(TransferStopReason.PAGE_DONE) },
            )
            try {
                candidate.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
                startedServer = candidate
                break
            } catch (e: IOException) {
                lastError = e
                runCatching { candidate.stop() }
            }
        }
        val srv = startedServer
            ?: return@withContext Result.failure(
                IOException("没有可用端口（${portRange.first}-${portRange.last}）", lastError),
            )
        val now = clock()
        val snapshot = TransferSnapshot(
            running = true,
            url = "http://$ip:${srv.listeningPort}/",
            ip = ip,
            port = srv.listeningPort,
            targetDir = dir.absolutePath,
            activeUploads = 0,
            uploadedFiles = emptyList(),
            lastActivityAt = now,
            remainingIdleMillis = IDLE_TIMEOUT_MS,
            stopReason = null,
        )
        synchronized(lock) {
            activeToken = token
            server = srv
            _state.value = snapshot
        }
        if (startTicker) {
            tickerJob = scope.launch {
                while (isActive) {
                    delay(tickIntervalMs)
                    tick(clock())
                    if (!_state.value.running) break
                }
            }
        }
        Result.success(TransferStartInfo(snapshot.url!!, ip, srv.listeningPort, dir.absolutePath))
    }

    /** 非挂起停止请求：供服务器 /done 回调、界面销毁等无法挂起的场景调用。 */
    fun requestStop(reason: TransferStopReason) {
        scope.launch { stopInternal(reason) }
    }

    suspend fun stop(reason: TransferStopReason = TransferStopReason.USER_CLOSE) {
        withContext(dispatchers.io) { stopInternal(reason) }
    }

    /** 空闲计时驱动：上传进行中不计时；连续空闲超过 60 秒自动停止。 */
    internal fun tick(now: Long) {
        var shouldStop = false
        synchronized(lock) {
            val current = _state.value
            if (!current.running || server == null) return
            if (current.activeUploads > 0) {
                if (current.remainingIdleMillis != IDLE_TIMEOUT_MS) {
                    _state.value = current.copy(remainingIdleMillis = IDLE_TIMEOUT_MS)
                }
            } else {
                val elapsed = (now - current.lastActivityAt).coerceAtLeast(0L)
                val remaining = (IDLE_TIMEOUT_MS - elapsed).coerceAtLeast(0L)
                _state.value = current.copy(remainingIdleMillis = remaining)
                if (elapsed > IDLE_TIMEOUT_MS) shouldStop = true
            }
        }
        if (shouldStop) stopInternal(TransferStopReason.IDLE_TIMEOUT)
    }

    private fun stopInternal(reason: TransferStopReason) {
        var toStop: TransferServer? = null
        synchronized(lock) {
            val srv = server ?: return
            server = null
            activeToken = null
            tickerJob?.cancel()
            tickerJob = null
            val current = _state.value
            _state.value = current.copy(
                running = false,
                activeUploads = 0,
                remainingIdleMillis = 0L,
                stopReason = reason,
            )
            toStop = srv
        }
        if (toStop != null) runCatching { toStop.stop() }
    }

    private fun handleActivity(token: Any) {
        synchronized(lock) {
            if (activeToken !== token || server == null) return
            val current = _state.value
            _state.value = current.copy(lastActivityAt = clock(), remainingIdleMillis = IDLE_TIMEOUT_MS)
        }
    }

    private fun handleUploadStarted(token: Any) {
        synchronized(lock) {
            if (activeToken !== token || server == null) return
            val current = _state.value
            _state.value = current.copy(
                activeUploads = current.activeUploads + 1,
                lastActivityAt = clock(),
                remainingIdleMillis = IDLE_TIMEOUT_MS,
            )
        }
    }

    private fun handleUploadFinished(token: Any, info: UploadedFileInfo?) {
        synchronized(lock) {
            if (activeToken !== token || server == null) return
            val current = _state.value
            _state.value = current.copy(
                activeUploads = (current.activeUploads - 1).coerceAtLeast(0),
                lastActivityAt = clock(),
                remainingIdleMillis = IDLE_TIMEOUT_MS,
                uploadedFiles = if (info != null) current.uploadedFiles + info else current.uploadedFiles,
            )
        }
    }

    companion object {
        const val IDLE_TIMEOUT_MS = 60_000L
        val DEFAULT_PORT_RANGE: IntRange = 8080..8099
    }
}
