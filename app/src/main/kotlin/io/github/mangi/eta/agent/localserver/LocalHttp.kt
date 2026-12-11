package io.github.mangi.eta.agent.localserver

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale

/** 一次 HTTP/1.1 请求。只支持本服务需要的最小子集：请求行、头部、Content-Length 正文。 */
internal data class LocalHttpRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val body: String,
) {
    fun header(name: String): String? = headers[name.lowercase(Locale.US)]

    /** `Authorization: Bearer <token>` 里的令牌。 */
    val bearerToken: String?
        get() = header("authorization")
            ?.trim()
            ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
            ?.substring(7)
            ?.trim()
}

internal class LocalHttpException(val status: Int, message: String) : Exception(message)

internal object LocalHttpParser {
    const val MAX_HEADER_BYTES = 32 * 1024
    const val MAX_BODY_BYTES = 8 * 1024 * 1024

    fun read(input: InputStream): LocalHttpRequest? {
        val stream = if (input is BufferedInputStream) input else BufferedInputStream(input)
        val requestLine = readLine(stream) ?: return null
        if (requestLine.isBlank()) return null
        val parts = requestLine.split(' ')
        if (parts.size < 3) throw LocalHttpException(400, "bad request line")
        val headers = LinkedHashMap<String, String>()
        var headerBytes = 0
        while (true) {
            val line = readLine(stream) ?: throw LocalHttpException(400, "unexpected end of headers")
            if (line.isEmpty()) break
            headerBytes += line.length
            if (headerBytes > MAX_HEADER_BYTES) throw LocalHttpException(431, "headers too large")
            val separator = line.indexOf(':')
            if (separator <= 0) continue
            headers[line.substring(0, separator).trim().lowercase(Locale.US)] = line.substring(separator + 1).trim()
        }
        if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
            throw LocalHttpException(411, "chunked request bodies are not supported; send Content-Length")
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length < 0 || length > MAX_BODY_BYTES) throw LocalHttpException(413, "body too large")
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val count = stream.read(body, read, length - read)
            if (count < 0) throw LocalHttpException(400, "unexpected end of body")
            read += count
        }
        val path = parts[1].substringBefore('?')
        return LocalHttpRequest(parts[0].uppercase(Locale.US), path, headers, body.toString(Charsets.UTF_8))
    }

    private fun readLine(stream: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val byte = stream.read()
            if (byte < 0) return if (buffer.size() == 0) null else buffer.toString(Charsets.UTF_8.name())
            if (byte == '\n'.code) break
            if (byte != '\r'.code) buffer.write(byte)
            if (buffer.size() > MAX_HEADER_BYTES) throw LocalHttpException(431, "line too long")
        }
        return buffer.toString(Charsets.UTF_8.name())
    }

    fun statusText(status: Int): String = when (status) {
        200 -> "OK"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        411 -> "Length Required"
        413 -> "Payload Too Large"
        431 -> "Request Header Fields Too Large"
        502 -> "Bad Gateway"
        503 -> "Service Unavailable"
        else -> "Error"
    }
}
