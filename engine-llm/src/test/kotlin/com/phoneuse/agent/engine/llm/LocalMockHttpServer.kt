package com.phoneuse.agent.engine.llm

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 单元测试专用的纯离线回环 HTTP / SSE 服务器（基于标准 java.net.ServerSocket）。
 * 绑定 127.0.0.1 随机空闲端口，使用后必须在 @After 中关闭以释放端口。
 */
internal class LocalMockHttpServer : Closeable {

    data class RecordedRequest(
        val method: String,
        val path: String,
        val headers: Map<String, List<String>>,
        val body: String
    )

    private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val executor = Executors.newCachedThreadPool()
    private val handlers = CopyOnWriteArrayList<(Socket, RecordedRequest) -> Unit>()
    private val closed = AtomicBoolean(false)
    val recordedRequests = CopyOnWriteArrayList<RecordedRequest>()

    val port: Int
        get() = serverSocket.localPort

    fun url(path: String = ""): String {
        val cleanPath = if (path.isEmpty() || path.startsWith("/")) path else "/$path"
        return "http://127.0.0.1:$port$cleanPath"
    }

    init {
        executor.execute {
            while (!closed.get() && !serverSocket.isClosed) {
                val socket = runCatching { serverSocket.accept() }.getOrNull() ?: break
                executor.execute { handleConnection(socket) }
            }
        }
    }

    private fun handleConnection(socket: Socket) {
        socket.use { sock ->
            val input = BufferedInputStream(sock.getInputStream())
            val requestLine = readLineCrLf(input) ?: return
            val parts = requestLine.split(" ")
            val method = parts.getOrElse(0) { "GET" }
            val rawTarget = parts.getOrElse(1) { "/" }
            val path = rawTarget.substringBefore("?")

            val headers = linkedMapOf<String, MutableList<String>>()
            var contentLength = 0
            while (true) {
                val line = readLineCrLf(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val name = line.substring(0, colon).trim()
                    val value = line.substring(colon + 1).trim()
                    headers.getOrPut(name) { mutableListOf() }.add(value)
                    if (name.equals("Content-Length", ignoreCase = true)) {
                        contentLength = value.toIntOrNull() ?: 0
                    }
                }
            }

            val bodyBytes = if (contentLength > 0) {
                val buf = ByteArray(contentLength)
                var readTotal = 0
                while (readTotal < contentLength) {
                    val n = input.read(buf, readTotal, contentLength - readTotal)
                    if (n < 0) break
                    readTotal += n
                }
                buf.copyOf(readTotal)
            } else {
                ByteArray(0)
            }

            val recorded = RecordedRequest(
                method = method,
                path = path,
                headers = headers.mapValues { it.value.toList() },
                body = String(bodyBytes, StandardCharsets.UTF_8)
            )
            recordedRequests.add(recorded)

            val handler = if (handlers.isNotEmpty()) {
                handlers.removeAt(0)
            } else {
                { s, _ -> writeJsonResponse(s.getOutputStream(), 500, """{"error":{"message":"No mock handler queued"}}""") }
            }
            handler(sock, recorded)
        }
    }

    fun enqueueJson(
        statusCode: Int = 200,
        body: String,
        delayMs: Long = 0L,
        headers: Map<String, String> = emptyMap()
    ) {
        handlers.add { socket, _ ->
            if (delayMs > 0L) {
                Thread.sleep(delayMs)
            }
            writeJsonResponse(socket.getOutputStream(), statusCode, body, headers)
        }
    }

    fun enqueueSseChunks(
        chunks: List<String>,
        chunkDelayMs: Long = 0L,
        statusCode: Int = 200,
        onClientDisconnected: (() -> Unit)? = null,
        beforeChunkLatch: CountDownLatch? = null
    ) {
        handlers.add { socket, _ ->
            val out = socket.getOutputStream()
            val headerText = buildString {
                append("HTTP/1.1 $statusCode ${statusReason(statusCode)}\r\n")
                append("Content-Type: text/event-stream; charset=utf-8\r\n")
                append("Cache-Control: no-cache\r\n")
                append("Transfer-Encoding: chunked\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }
            out.write(headerText.toByteArray(StandardCharsets.US_ASCII))
            out.flush()

            val notified = AtomicBoolean(false)
            val streamFinished = AtomicBoolean(false)
            fun notifyDisconnect() {
                if (!streamFinished.get() && notified.compareAndSet(false, true)) {
                    onClientDisconnected?.invoke()
                }
            }

            // 监听对端关闭/RST（TCP FIN 会使 input.read() 立刻返回 -1 或抛异常）
            if (onClientDisconnected != null) {
                executor.execute {
                    runCatching {
                        val b = socket.getInputStream().read()
                        if (b == -1) {
                            notifyDisconnect()
                        }
                    }.onFailure {
                        notifyDisconnect()
                    }
                }
            }

            try {
                chunks.forEachIndexed { index, chunk ->
                    if (index > 0 && beforeChunkLatch != null) {
                        beforeChunkLatch.await()
                    }
                    if (chunkDelayMs > 0L) {
                        Thread.sleep(chunkDelayMs)
                    }
                    writeHttpChunk(out, chunk.toByteArray(StandardCharsets.UTF_8))
                }
                streamFinished.set(true)
                out.write("0\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                out.flush()
            } catch (_: Throwable) {
                notifyDisconnect()
            }
        }
    }

    private fun writeJsonResponse(
        out: OutputStream,
        statusCode: Int,
        body: String,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val bodyBytes = body.toByteArray(StandardCharsets.UTF_8)
        val headerText = buildString {
            append("HTTP/1.1 $statusCode ${statusReason(statusCode)}\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            extraHeaders.forEach { (k, v) -> append("$k: $v\r\n") }
            append("Connection: close\r\n")
            append("\r\n")
        }
        out.write(headerText.toByteArray(StandardCharsets.US_ASCII))
        out.write(bodyBytes)
        out.flush()
    }

    private fun writeHttpChunk(out: OutputStream, data: ByteArray) {
        if (data.isEmpty()) return
        val sizeLine = "${data.size.toString(16)}\r\n".toByteArray(StandardCharsets.US_ASCII)
        out.write(sizeLine)
        out.write(data)
        out.write("\r\n".toByteArray(StandardCharsets.US_ASCII))
        out.flush()
    }

    private fun readLineCrLf(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val cur = input.read()
            if (cur == -1) {
                return if (baos.size() == 0) null else String(baos.toByteArray(), StandardCharsets.UTF_8)
            }
            if (cur == '\n'.code) {
                val bytes = baos.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, StandardCharsets.UTF_8)
            }
            baos.write(cur)
            prev = cur
        }
    }

    private fun statusReason(code: Int): String = when (code) {
        200 -> "OK"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        429 -> "Too Many Requests"
        500 -> "Internal Server Error"
        502 -> "Bad Gateway"
        503 -> "Service Unavailable"
        else -> "Status $code"
    }

    override fun close() {
        closed.set(true)
        runCatching { serverSocket.close() }
        executor.shutdownNow()
    }
}
