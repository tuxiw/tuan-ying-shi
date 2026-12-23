package com.tuanyingshi.util.netstorage

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.min

/**
 * 本机 HTTP 流代理：把 WebDAV / SMB / FTP 上的远端视频映射成
 * `http://127.0.0.1:<port>/stream/<token>` 供 ExoPlayer 播放。
 *
 * 之所以需要代理：ExoPlayer 只认 http(s)/file/content，不认 smb:// / ftp://；
 * WebDAV 虽是 http，但 Basic 认证头无法透传给播放器，且进度拖动需要 Range。
 * 代理统一处理认证与 Range（206 Partial Content），对播放器就是普通 http 源。
 *
 * 代理只监听 127.0.0.1，不对外暴露；所有远端访问用 [RemoteStorage]，
 * 凭据留在 App 内，不进入播放器/投屏链路。
 */
object NetworkStreamProxy {
    private const val TAG = "NetStreamProxy"
    private const val CHUNK = 64 * 1024

    private data class Session(val conn: StorageConnection, val path: String, val name: String)

    private val sessions = ConcurrentHashMap<String, Session>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "net-proxy-${UUID.randomUUID().toString().take(6)}").apply { isDaemon = true }
    }

    @Volatile
    private var server: ServerSocket? = null

    @Volatile
    private var port: Int = 0

    /** 惰性启动本机代理，返回监听端口。 */
    fun ensureStarted(): Int {
        server?.let { return port }
        synchronized(this) {
            server?.let { return port }
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress("127.0.0.1", 0))
            server = ss
            port = ss.localPort
            scope.launch { acceptLoop(ss) }
            Log.d(TAG, "proxy listening on 127.0.0.1:$port")
        }
        return port
    }

    /**
     * 注册一个可播放会话，返回本机播放 URL。
     * token 由连接 id + 路径确定性生成：同一文件的 URL 稳定，播放器的续播进度才能命中。
     */
    fun register(conn: StorageConnection, path: String, name: String): String {
        val p = ensureStarted()
        val seed = "${conn.id}|${path}|${conn.host}|${conn.port}"
        val token = java.lang.Integer.toHexString(seed.hashCode()) +
            java.lang.Integer.toHexString(seed.reversed().hashCode())
        sessions[token] = Session(conn, path, name)
        return "http://127.0.0.1:$p/stream/$token"
    }

    /** 播放结束/退出时清理会话（释放内存中的连接引用）。 */
    fun unregister(url: String) {
        val token = url.substringAfterLast('/', "")
        sessions.remove(token)
    }

    private fun acceptLoop(ss: ServerSocket) {
        try {
            while (!ss.isClosed) {
                val client = try { ss.accept() } catch (e: Exception) { break }
                pool.execute { handle(client) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "accept loop ended: ${e.message}")
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.soTimeout = 30_000
            val out = BufferedOutputStream(socket.getOutputStream())
            val requestLine = readLine(socket.getInputStream()) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) { sendError(out, 400, "Bad Request"); return }
            val method = parts[0]
            val target = parts[1]

            // 读取请求头（关心 Range）
            var rangeHeader: String? = null
            while (true) {
                val line = readLine(socket.getInputStream()) ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(':').trim()
                }
            }

            if (!target.startsWith("/stream/")) { sendError(out, 404, "Not Found"); return }
            val token = target.substringAfter("/stream/").substringBefore('?')
            val session = sessions[token]
            if (session == null) { sendError(out, 404, "Session expired"); return }

            val size = runCatching { RemoteStorage.size(session.conn, session.path) }.getOrDefault(-1L)
            val mime = guessMime(session.name)
            val range = parseRange(rangeHeader, size)

            if (method.equals("HEAD", ignoreCase = true)) {
                sendHeaders(out, if (range != null) 206 else 200, mime,
                    if (range != null) range.second - range.first + 1 else size,
                    if (range != null) range else null, size)
                out.flush()
                return
            }

            if (method != "GET") { sendError(out, 405, "Method Not Allowed"); return }

            if (range != null && size > 0 && range.first >= size) {
                sendError(out, 416, "Range Not Satisfiable")
                return
            }

            val offset = range?.first ?: 0L
            val length = if (range != null) range.second - range.first + 1 else (if (size > 0) size - offset else -1L)
            sendHeaders(out, if (range != null) 206 else 200, mime, length, range, size)
            out.flush()

            val input: InputStream = RemoteStorage.openStream(session.conn, session.path, offset)
            input.use { streamPipeline(it, out, length) }
            out.flush()
        } catch (e: Exception) {
            Log.w(TAG, "handle error: ${e.message}")
        } finally {
            runCatching { socket.close() }
        }
    }

    /** 把远端流按 length 写入响应；length<0 表示读到 EOF。 */
    private fun streamPipeline(input: InputStream, out: OutputStream, length: Long) {
        val buf = ByteArray(CHUNK)
        var remaining = length
        while (true) {
            val want = if (remaining < 0) buf.size else min(remaining, buf.size.toLong()).toInt()
            if (want <= 0) break
            val n = input.read(buf, 0, want)
            if (n <= 0) break
            out.write(buf, 0, n)
            if (remaining >= 0) remaining -= n
        }
    }

    /** 解析 `bytes=start-end` / `bytes=start-` / `bytes=-suffix`，返回 (start, end)。 */
    private fun parseRange(header: String?, size: Long): Pair<Long, Long>? {
        if (header.isNullOrBlank() || !header.lowercase(Locale.ROOT).startsWith("bytes=")) return null
        val spec = header.substringAfter('=').trim()
        if (size <= 0) return null
        return try {
            when {
                spec.startsWith('-') -> {
                    val suffix = spec.substring(1).toLong()
                    val start = maxOf(0, size - suffix)
                    start to size - 1
                }
                spec.contains('-') -> {
                    val start = spec.substringBefore('-').toLong()
                    val endRaw = spec.substringAfter('-')
                    val end = if (endRaw.isBlank()) size - 1 else minOf(endRaw.toLong(), size - 1)
                    start to end
                }
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun sendHeaders(
        out: OutputStream,
        code: Int,
        mime: String,
        length: Long,
        range: Pair<Long, Long>?,
        total: Long,
    ) {
        val reason = when (code) { 200 -> "OK"; 206 -> "Partial Content"; else -> "Error" }
        val sb = StringBuilder()
        sb.append("HTTP/1.1 $code $reason\r\n")
        sb.append("Content-Type: $mime\r\n")
        if (length >= 0) sb.append("Content-Length: $length\r\n")
        sb.append("Accept-Ranges: bytes\r\n")
        sb.append("Cache-Control: no-store\r\n")
        sb.append("Connection: close\r\n")
        if (range != null && total > 0) {
            sb.append("Content-Range: bytes ${range.first}-${range.second}/$total\r\n")
        }
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(StandardCharsets.US_ASCII))
    }

    private fun sendError(out: OutputStream, code: Int, msg: String) {
        val body = msg.toByteArray(StandardCharsets.UTF_8)
        val reason = when (code) { 400 -> "Bad Request"; 404 -> "Not Found"; 405 -> "Method Not Allowed"; 416 -> "Range Not Satisfiable"; else -> "Error" }
        val sb = StringBuilder()
        sb.append("HTTP/1.1 $code $reason\r\n")
        sb.append("Content-Type: text/plain; charset=utf-8\r\n")
        sb.append("Content-Length: ${body.size}\r\n")
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(StandardCharsets.US_ASCII))
        out.write(body)
    }

    /** 从流读一行（直到 \r\n 或 \n），用于解析 HTTP 请求头。 */
    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) {
                if (prev == '\r'.code && sb.isNotEmpty()) sb.deleteCharAt(sb.length - 1)
                return sb.toString()
            }
            sb.append(b.toChar())
            prev = b
        }
    }
}
