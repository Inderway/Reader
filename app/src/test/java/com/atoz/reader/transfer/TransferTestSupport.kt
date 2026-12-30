package com.atoz.reader.transfer

import java.net.HttpURLConnection
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLEncoder

internal data class TestHttpResponse(
    val code: Int,
    val body: String,
    val contentType: String?,
)

internal fun findFreePort(): Int = ServerSocket(0).use { it.localPort }

internal fun freePortRange(span: Int = 8): IntRange {
    repeat(30) {
        val base = findFreePort()
        if (base in 1024..(65535 - span)) return base..(base + span)
    }
    error("无法找到空闲端口段")
}

internal fun httpRequest(
    method: String,
    url: String,
    body: ByteArray? = null,
    connectTimeoutMs: Int = 5000,
    readTimeoutMs: Int = 15000,
): TestHttpResponse {
    val connection = URL(url).openConnection(Proxy.NO_PROXY) as HttpURLConnection
    connection.requestMethod = method
    connection.connectTimeout = connectTimeoutMs
    connection.readTimeout = readTimeoutMs
    connection.instanceFollowRedirects = false
    try {
        if (body != null) {
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
        }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        return TestHttpResponse(code, text, connection.contentType)
    } finally {
        connection.disconnect()
    }
}

internal fun uploadUrl(port: Int, rawName: String): String =
    "http://127.0.0.1:$port/upload?name=" + URLEncoder.encode(rawName, "UTF-8").replace("+", "%20")

internal fun uploadText(port: Int, rawName: String, content: String): TestHttpResponse =
    httpRequest("POST", uploadUrl(port, rawName), content.toByteArray(Charsets.UTF_8))

internal fun awaitUntil(
    timeoutMs: Long = 8000,
    description: String = "condition",
    condition: () -> Boolean,
) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        if (condition()) return
        Thread.sleep(15)
    }
    if (!condition()) throw AssertionError("等待超时：$description")
}

internal fun rawStatusLine(port: Int, requestText: String, timeoutMs: Int = 5000): String {
    Socket("127.0.0.1", port).use { socket ->
        socket.soTimeout = timeoutMs
        socket.getOutputStream().write(requestText.toByteArray(Charsets.US_ASCII))
        socket.getOutputStream().flush()
        val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
        return reader.readLine() ?: ""
    }
}
