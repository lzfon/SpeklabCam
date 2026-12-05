/*
 * 本文件的 HTTP/1.1 语义参照 open-eos-control (https://github.com/js051/open-eos-control)
 * 的 CcapiClient.kt 端点与用法整理而成，按 Apache-2.0 移植；协议细节见 NOTICE.md。
 *
 * 为什么不用 HttpURLConnection，也不用 okhttp：
 * 1) CCAPI 的曝光/白平衡写入是 PATCH，HttpURLConnection.setRequestMethod 会直接抛
 *    ProtocolException；
 * 2) Android 9 起默认拦明文 http，走 HttpURLConnection 需要额外开 usesCleartextTraffic；
 * 3) 本仓依赖只有 AndroidX，1.2.0 的发布说明已把「无第三方网络 SDK」写成对外口径。
 * 所以这里用 Socket 手写一个短连接客户端：一次请求一条连接，读完整段就关。
 */
package com.spektralab.android.data.tether.canon

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets

/** 无线链路上的错误统一带 HTTP 状态码，方便日志里一眼看出是机身拒绝还是网络不通。 */
class CanonHttpException(
    val status: Int,
    message: String,
) : Exception(message)

class CanonHttpResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    val contentType: String get() = headers["content-type"].orEmpty()

    val isSuccessful: Boolean get() = status in 200..299

    fun text(): String = String(body, StandardCharsets.UTF_8)

    /** 机身偶尔回 200 + 空体或非 JSON，解析失败一律归成 CanonHttpException，不让 JSONException 冒到界面。 */
    fun json(): JSONObject {
        if (!isSuccessful) throw CanonHttpException(status, "HTTP $status：${brief(text())}")
        val raw = text().trim()
        if (raw.isEmpty()) throw CanonHttpException(status, "HTTP $status：响应体为空")
        if (!raw.startsWith("{") && !raw.startsWith("[")) {
            throw CanonHttpException(status, "HTTP $status：响应不是 JSON（${brief(raw)}）")
        }
        return try {
            JSONObject(raw)
        } catch (e: Exception) {
            throw CanonHttpException(status, "HTTP $status：JSON 解析失败（${e.message}）")
        }
    }

    companion object {
        private fun brief(value: String): String {
            val flat = value.replace('\r', ' ').replace('\n', ' ').trim()
            return if (flat.length <= 120) flat else flat.substring(0, 120) + "…"
        }
    }
}

/**
 * 短连接 HTTP/1.1：够 CCAPI 用，也够后面要读的机身 JPEG 资源。
 * 只支持 Content-Length 与 chunked 两种响应体，其余按读到关连接为止。
 */
class CanonHttpChannel(
    private val host: String,
    private val port: Int,
    private val timeoutMillis: Int = 8000,
) {

    fun request(
        method: String,
        path: String,
        body: ByteArray? = null,
        contentType: String? = null,
        accept: String? = null,
    ): CanonHttpResponse {
        val safePath = canonicalPath(path)
        val socket = open()
        try {
            val out = socket.getOutputStream()
            out.write(requestHead(method, safePath, body, contentType, accept))
            if (body != null && body.isNotEmpty()) out.write(body)
            out.flush()
            val input = socket.getInputStream()
            val statusLine = readLine(input)
                ?: throw CanonHttpException(0, "$method $safePath：连接被机身提前关闭")
            val code = statusLine.substringAfter(' ').substringBefore(' ').toIntOrNull()
                ?: throw CanonHttpException(0, "$method $safePath：状态行异常（${statusLine.take(60)}）")
            val headers = readHeaders(input)
            val payload = readBody(input, headers)
            return CanonHttpResponse(code, headers, payload)
        } finally {
            runCatching { socket.close() }
        }
    }

    /**
     * 打开一条长连接读流（multipart 取景用）。调用方负责 close()，
     * 所以返回体里直接给到 socket，避免只关流忘关连接把机身侧的会话挂着。
     */
    fun openStream(
        method: String,
        path: String,
        accept: String? = null,
    ): CanonHttpStream {
        val safePath = canonicalPath(path)
        val socket = open()
        try {
            val out = socket.getOutputStream()
            out.write(requestHead(method, safePath, null, null, accept))
            out.flush()
            val input = socket.getInputStream()
            val statusLine = readLine(input)
                ?: throw CanonHttpException(0, "$method $safePath：流连接被提前关闭")
            val code = statusLine.substringAfter(' ').substringBefore(' ').toIntOrNull()
                ?: throw CanonHttpException(0, "$method $safePath：状态行异常")
            val headers = readHeaders(input)
            if (code !in 200..299) {
                val detail = runCatching { readBody(input, headers).toString(StandardCharsets.UTF_8) }.getOrNull()
                runCatching { socket.close() }
                throw CanonHttpException(code, "$method $safePath：HTTP $code ${detail?.take(80).orEmpty()}")
            }
            return CanonHttpStream(socket, input, headers)
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
    }

    /** 短连接模型下没有常驻资源，保留接口以便将来换 keep-alive。 */
    fun close() = Unit

    private fun open(): Socket {
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(host, port), timeoutMillis)
            socket.soTimeout = timeoutMillis
            socket.tcpNoDelay = true
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw CanonHttpException(0, "连不上 $host:$port（${e.message ?: e.javaClass.simpleName}）")
        }
        return socket
    }

    private fun requestHead(
        method: String,
        path: String,
        body: ByteArray?,
        contentType: String?,
        accept: String?,
    ): ByteArray {
        val head = buildString {
            append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
            append("Host: ").append(host).append(':').append(port).append("\r\n")
            append("Connection: close\r\n")
            append("Accept: ").append(accept ?: "application/json, */*").append("\r\n")
            append("User-Agent: SpekLabCam/1.3\r\n")
            if (body != null) {
                append("Content-Type: ").append(contentType ?: "application/json").append("\r\n")
                append("Content-Length: ").append(body.size).append("\r\n")
            }
            append("\r\n")
        }
        return head.toByteArray(StandardCharsets.ISO_8859_1)
    }

    companion object {
        private const val MAX_HEADER_BYTES = 64 * 1024
        private const val MAX_BODY_BYTES = 64L * 1024 * 1024

        /** 只允许绝对路径，挡掉 ../ 与 CRLF 注入（机身给的 path 也可能被日志里拼过）。 */
        fun canonicalPath(raw: String): String {
            val path = if (raw.startsWith("/")) raw else "/$raw"
            require('\r' !in path && '\n' !in path) { "请求路径含换行" }
            require(!path.hasTraversal()) { "请求路径含 .." }
            return path
        }

        private fun String.hasTraversal(): Boolean = split('/').any { it == ".." }

        fun readLine(input: InputStream): String? {
            val bytes = ByteArrayOutputStream(96)
            var count = 0
            while (true) {
                val value = input.read()
                if (value < 0) return if (bytes.size() == 0) null else bytes.toString("ISO-8859-1")
                if (value == '\n'.code) break
                if (++count > MAX_HEADER_BYTES) throw CanonHttpException(0, "响应头超过上限")
                if (value != '\r'.code) bytes.write(value)
            }
            return bytes.toString("ISO-8859-1")
        }

        fun readHeaders(input: InputStream): Map<String, String> {
            val headers = LinkedHashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val split = line.indexOf(':')
                if (split <= 0) continue
                val name = line.substring(0, split).trim().lowercase()
                val value = line.substring(split + 1).trim()
                if (name == "content-length" && headers.containsKey(name)) {
                    // 重复头一律拒绝，避免长度歧义把后续字节读歪。
                    throw CanonHttpException(0, "响应含重复的 Content-Length")
                }
                headers[name] = value
            }
            return headers
        }

        fun readBody(input: InputStream, headers: Map<String, String>): ByteArray {
            val transfer = headers["transfer-encoding"].orEmpty().lowercase()
            if ("chunked" in transfer) return readChunked(input)
            val length = headers["content-length"]?.trim()?.toLongOrNull()
            if (length != null) {
                if (length > MAX_BODY_BYTES) throw CanonHttpException(0, "响应体超过上限")
                return readExactly(input, length.toInt())
            }
            val all = ByteArrayOutputStream(4096)
            val buffer = ByteArray(8192)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > MAX_BODY_BYTES) throw CanonHttpException(0, "响应体超过上限")
                all.write(buffer, 0, count)
            }
            return all.toByteArray()
        }

        private fun readChunked(input: InputStream): ByteArray {
            val out = ByteArrayOutputStream(4096)
            var total = 0L
            while (true) {
                val sizeLine = readLine(input)?.trim().orEmpty()
                if (sizeLine.isEmpty()) continue
                val size = sizeLine.substringBefore(';').toIntOrNull(16)
                    ?: throw CanonHttpException(0, "chunked 长度字段异常")
                if (size <= 0) {
                    // 读到结束块，顺手把 trailer 吃掉。
                    while (true) {
                        val trailer = readLine(input) ?: break
                        if (trailer.isEmpty()) break
                    }
                    break
                }
                total += size
                if (total > MAX_BODY_BYTES) throw CanonHttpException(0, "响应体超过上限")
                val chunk = readExactly(input, size)
                out.write(chunk)
                readLine(input) // 块尾的 CRLF
            }
            return out.toByteArray()
        }

        private fun readExactly(input: InputStream, length: Int): ByteArray {
            val data = ByteArray(length)
            var offset = 0
            while (offset < length) {
                val count = input.read(data, offset, length - offset)
                if (count < 0) throw CanonHttpException(0, "响应体比 Content-Length 短")
                offset += count
            }
            return data
        }
    }
}

/** 取景这类持续流：socket 与头都在这里交出，由调用方决定何时断。 */
class CanonHttpStream(
    private val socket: Socket,
    val input: InputStream,
    val headers: Map<String, String>,
) {
    val contentType: String get() = headers["content-type"].orEmpty()

    fun close() {
        runCatching { input.close() }
        runCatching { socket.close() }
    }
}
