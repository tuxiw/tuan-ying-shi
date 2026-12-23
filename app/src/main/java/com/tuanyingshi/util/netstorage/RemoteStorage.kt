package com.tuanyingshi.util.netstorage

import android.content.Context
import android.content.SharedPreferences
import android.util.Xml
import com.tuanyingshi.util.preferences
import com.tuanyingshi.util.applyProxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.TimeUnit

/** 网络存储支持的协议。 */
enum class StorageProtocol(val label: String, val defaultPort: Int) {
    WEBDAV("WebDAV", 80),
    SMB("SMB / Samba", 445),
    FTP("FTP", 21),
}

/** 一条已保存的网络存储连接。密码以明文存于本机 preferences（与 WebDAV 同步凭据同策略）。 */
data class StorageConnection(
    val id: String,
    val name: String,
    val protocol: StorageProtocol,
    val host: String,
    val port: Int,
    val user: String,
    val password: String,
    /** SMB 专用：域名 / 工作组，可空。 */
    val domain: String = "",
    /** SMB 专用：共享名（如 share / media）。 */
    val share: String = "",
    /** WebDAV / FTP 的起始目录，可空。 */
    val basePath: String = "",
    /** WebDAV 是否使用 HTTPS。 */
    val https: Boolean = true,
) {
    val scheme: String get() = if (https) "https" else "http"
}

/** 远端目录项。 */
data class RemoteItem(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
)

/** 支持的文件扩展名（视频），用于过滤与 MIME 推断。 */
private val VIDEO_EXT = setOf(
    "mp4", "mkv", "avi", "mov", "ts", "m2ts", "flv", "wmv", "webm",
    "m4v", "mpg", "mpeg", "3gp", "rmvb", "rm", "vob", "m3u8",
)

fun isVideoFile(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase(Locale.ROOT) in VIDEO_EXT

fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
    "mp4", "m4v" -> "video/mp4"
    "mkv" -> "video/x-matroska"
    "avi" -> "video/x-msvideo"
    "mov" -> "video/quicktime"
    "ts", "m2ts" -> "video/mp2t"
    "webm" -> "video/webm"
    "flv" -> "video/x-flv"
    "m3u8" -> "application/vnd.apple.mpegurl"
    else -> "application/octet-stream"
}

/** 连接配置的本机持久化（Gson 存 JSON 数组，复用项目 preferences）。 */
object StorageConnections {
    private const val KEY = "netstorage_connections"
    private val prefs: SharedPreferences get() = com.tuanyingshi.TuanyingApp.getInstance().preferences
    private val gson = com.google.gson.Gson()

    fun all(): List<StorageConnection> = runCatching {
        val json = prefs.getString(KEY, null) ?: return emptyList()
        val arr = gson.fromJson(json, Array<StorageConnection>::class.java) ?: return emptyList()
        // 兜底去重：历史/损坏数据里若出现重复 id，列表页 key 会冲突直接崩溃
        arr.toList().filter { it.id.isNotBlank() }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    fun save(list: List<StorageConnection>) {
        prefs.edit().putString(KEY, gson.toJson(list)).apply()
    }

    fun upsert(conn: StorageConnection) {
        val list = all().filterNot { it.id == conn.id }.toMutableList()
        list.add(conn)
        save(list)
    }

    fun delete(id: String) = save(all().filterNot { it.id == id })

    fun get(id: String): StorageConnection? = all().firstOrNull { it.id == id }

    fun newId(): String = "ns_" + System.currentTimeMillis().toString(36) +
        (1000..9999).random().toString().take(4)
}

/**
 * 远端存储统一访问层。所有方法都是阻塞 IO，调用方需切到 Dispatchers.IO。
 * 探测失败一律抛异常，由 UI 捕获展示，不吞掉以便定位问题。
 */
object RemoteStorage {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .applyProxy()
        .build()

    // ===== 目录列表 =====

    suspend fun list(conn: StorageConnection, path: String): List<RemoteItem> = withContext(Dispatchers.IO) {
        when (conn.protocol) {
            StorageProtocol.WEBDAV -> webDavList(conn, path)
            StorageProtocol.SMB -> smbList(conn, path)
            StorageProtocol.FTP -> ftpList(conn, path)
        }
            // 统一清洗：过滤 . / .. 与空名；按 path 去重（部分 WebDAV 服务器会重复返回同一 href，
            // FTP 的 GBK 文件名按 UTF-8 解码也可能变成相同的乱码名），否则 LazyColumn 的 key 会冲突崩溃。
            .filter { it.name.isNotBlank() && it.name != "." && it.name != ".." && it.path.isNotBlank() }
            .distinctBy { it.path }
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase(Locale.ROOT) }))
    }

    /** 测试连接：能列出根/起始目录即视为成功。 */
    suspend fun test(conn: StorageConnection): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { list(conn, "") }.map { }
    }

    /** 取文件大小（代理需要 Content-Length）。列表项已带 size 时优先不用此法。 */
    fun size(conn: StorageConnection, path: String): Long = when (conn.protocol) {
        StorageProtocol.WEBDAV -> webDavHeadLength(conn, path)
        StorageProtocol.SMB -> smbSize(conn, path)
        StorageProtocol.FTP -> ftpSize(conn, path)
    }

    /** 打开从 offset 开始的远端流（代理逐段读取）。 */
    fun openStream(conn: StorageConnection, path: String, offset: Long): InputStream =
        when (conn.protocol) {
            StorageProtocol.WEBDAV -> webDavStream(conn, path, offset)
            StorageProtocol.SMB -> smbStream(conn, path, offset)
            StorageProtocol.FTP -> ftpStream(conn, path, offset)
        }

    // ===== WebDAV =====

    private fun davUrl(conn: StorageConnection, path: String): String {
        val base = conn.host.trim().trimEnd('/')
        val root = if (base.contains("://")) base else "${conn.scheme}://$base${portSuffix(conn)}"
        val combined = joinPath(conn.basePath, path)
        return if (combined.isBlank()) root + "/" else "$root/${combined.trimStart('/')}"
    }

    private fun portSuffix(conn: StorageConnection): String =
        if (conn.protocol == StorageProtocol.WEBDAV &&
            ((conn.https && conn.port != 443) || (!conn.https && conn.port != 80))
        ) ":${conn.port}" else ""

    private fun Request.Builder.auth(conn: StorageConnection): Request.Builder {
        if (conn.user.isBlank() && conn.password.isBlank()) return this
        header("Authorization", Credentials.basic(conn.user, conn.password))
        return this
    }

    private fun webDavList(conn: StorageConnection, path: String): List<RemoteItem> {
        val body = "<d:propfind xmlns:d=\"DAV:\"><d:prop>" +
            "<d:resourcetype/><d:getcontentlength/><d:displayname/></d:prop></d:propfind>"
        val req = Request.Builder()
            .url(davUrl(conn, path))
            .method("PROPFIND", okhttp3.RequestBody.create(null, body.toByteArray(Charsets.UTF_8)))
            .header("Depth", "1")
            .header("Content-Type", "application/xml; charset=utf-8")
            .auth(conn)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code !in 200..299) throw IllegalStateException("WebDAV 连接失败：HTTP ${resp.code}")
            val xml = resp.body?.string().orEmpty()
            return parsePropfind(xml, conn, path)
        }
    }

    /**
     * 解析 PROPFIND 的 multistatus XML。href 通常是完整 URL 或绝对路径，
     * 这里统一换算成「相对 basePath 的路径」，与 SMB/FTP 的 path 语义一致，
     * 便于点击子目录后再次传给 [davUrl] 正确拼接。
     */
    private fun parsePropfind(xml: String, conn: StorageConnection, currentPath: String): List<RemoteItem> {
        val result = mutableListOf<RemoteItem>()
        val parser = Xml.newPullParser()
        parser.setInput(xml.byteInputStream(Charsets.UTF_8), null)
        var href = ""
        var isDir = false
        var size = 0L
        var inResponse = false
        val basePrefix = "/" + conn.basePath.replace('\\', '/').trim('/')
        val selfRel = currentPath.replace('\\', '/').trim('/')
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.substringAfter(':')) {
                        "response" -> { inResponse = true; href = ""; isDir = false; size = 0 }
                        "href" -> if (inResponse) href = parser.nextText()
                        "collection" -> if (inResponse) isDir = true
                        "getcontentlength" -> if (inResponse) {
                            size = parser.nextText().trim().toLongOrNull() ?: 0L
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.substringAfter(':') == "response" && inResponse) {
                        inResponse = false
                        val decoded = runCatching { java.net.URLDecoder.decode(href, "UTF-8") }
                            .getOrDefault(href)
                        // 取 URL 的 path 部分（去掉 scheme://host）
                        var urlPath = decoded.substringAfter("://").substringAfter('/').let { "/$it" }
                        if (basePrefix.isNotBlank() && basePrefix != "/" && urlPath.startsWith(basePrefix)) {
                            urlPath = urlPath.removePrefix(basePrefix)
                        }
                        val rel = urlPath.trim('/')
                        val name = rel.substringAfterLast('/')
                        // 跳过集合自身
                        if (name.isNotBlank() && rel != selfRel) {
                            result.add(RemoteItem(name, rel, isDir, size))
                        }
                    }
                }
            }
            event = parser.next()
        }
        return result
    }

    private fun webDavHeadLength(conn: StorageConnection, path: String): Long {
        val req = Request.Builder().url(davUrl(conn, path)).head().auth(conn).build()
        httpClient.newCall(req).execute().use { resp ->
            return resp.header("Content-Length")?.toLongOrNull() ?: -1L
        }
    }

    private fun webDavStream(conn: StorageConnection, path: String, offset: Long): InputStream {
        val req = Request.Builder().url(davUrl(conn, path)).get().auth(conn)
            .header("Range", "bytes=$offset-").build()
        val resp = httpClient.newCall(req).execute()
        if (!resp.isSuccessful && resp.code != 206) {
            resp.close()
            throw IllegalStateException("WebDAV 读取失败：HTTP ${resp.code}")
        }
        // 某些服务器忽略 Range 返回 200，此时手动跳过 offset
        if (resp.code == 200 && offset > 0) {
            var remaining = offset
            val input = resp.body!!.byteStream()
            while (remaining > 0) {
                val skipped = input.skip(remaining)
                if (skipped <= 0L) break
                remaining -= skipped
            }
            return input
        }
        return resp.body!!.byteStream()
    }

    // ===== SMB =====

    private fun <T> withSmbShare(conn: StorageConnection, block: (com.hierynomus.smbj.share.DiskShare) -> T): T {
        val client = com.hierynomus.smbj.SMBClient()
        val connection = client.connect(conn.host, conn.port)
        try {
            val auth = com.hierynomus.smbj.auth.AuthenticationContext(
                conn.user, conn.password.toCharArray(), conn.domain.ifBlank { null },
            )
            val session = connection.authenticate(auth)
            val share = session.connectShare(conn.share) as? com.hierynomus.smbj.share.DiskShare
                ?: throw IllegalStateException("无法访问 SMB 共享：${conn.share}")
            return share.use { block(it) }
        } finally {
            runCatching { connection.close() }
            runCatching { client.close() }
        }
    }

    private fun normalizeSmbPath(path: String): String =
        path.replace('\\', '/').trim('/')

    private val SMB_ATTR_DIRECTORY = com.hierynomus.msfscc.FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value

    private fun smbList(conn: StorageConnection, path: String): List<RemoteItem> =
        withSmbShare(conn) { share ->
            share.list(normalizeSmbPath(path)).map { info ->
                val name = info.fileName
                RemoteItem(
                    name = name,
                    path = joinPath(normalizeSmbPath(path), name),
                    isDirectory = (info.fileAttributes and SMB_ATTR_DIRECTORY) != 0L,
                    size = info.endOfFile,
                )
            }
        }

    private fun smbSize(conn: StorageConnection, path: String): Long =
        withSmbShare(conn) { share ->
            runCatching {
                openSmbFile(share, normalizeSmbPath(path)).use {
                    it.fileInformation.standardInformation.endOfFile
                }
            }.getOrDefault(-1L)
        }

    private fun openSmbFile(
        share: com.hierynomus.smbj.share.DiskShare,
        path: String,
    ): com.hierynomus.smbj.share.File =
        share.openFile(
            path,
            java.util.EnumSet.of(com.hierynomus.msdtyp.AccessMask.GENERIC_READ),
            null,
            java.util.EnumSet.of(com.hierynomus.mssmb2.SMB2ShareAccess.FILE_SHARE_READ),
            com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_OPEN,
            null,
        )

    private fun smbStream(conn: StorageConnection, path: String, offset: Long): InputStream {
        // 在 withSmbShare 回调内打开文件和连接；返回的对象需在流关闭时一起释放
        val client = com.hierynomus.smbj.SMBClient()
        val connection = client.connect(conn.host, conn.port)
        try {
            val auth = com.hierynomus.smbj.auth.AuthenticationContext(
                conn.user, conn.password.toCharArray(), conn.domain.ifBlank { null },
            )
            val session = connection.authenticate(auth)
            val share = session.connectShare(conn.share) as? com.hierynomus.smbj.share.DiskShare
                ?: throw IllegalStateException("无法访问 SMB 共享：${conn.share}")
            val file = openSmbFile(share, normalizeSmbPath(path))
            return object : InputStream() {
                private var pos = offset
                private val one = ByteArray(1)
                override fun read(): Int = if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 0xFF
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (len == 0) return 0
                    val n = file.read(b, pos, off, len)
                    if (n <= 0) return -1
                    pos += n
                    return n
                }
                override fun close() {
                    runCatching { file.close() }
                    runCatching { share.close() }
                    runCatching { connection.close() }
                    runCatching { client.close() }
                }
            }
        } catch (t: Throwable) {
            runCatching { connection.close() }
            runCatching { client.close() }
            throw t
        }
    }

    // ===== FTP =====

    private fun <T> withFtp(
        conn: StorageConnection,
        encoding: String = "UTF-8",
        block: (FTPClient) -> T,
    ): T {
        val ftp = FTPClient()
        // 控制连接编码必须在 connect 之前设置，否则中文文件名/目录名会解码错乱
        ftp.setControlEncoding(encoding)
        ftp.connect(conn.host, conn.port)
        ftp.login(conn.user, conn.password)
        ftp.enterLocalPassiveMode()
        ftp.setFileType(FTP.BINARY_FILE_TYPE)
        try {
            return block(ftp)
        } finally {
            runCatching { if (ftp.isConnected) ftp.logout() }
            runCatching { ftp.disconnect() }
        }
    }

    /** 记录每个 FTP 连接实际可用的控制编码（UTF-8 / GBK），避免列目录与读取文件时编码不一致。 */
    private val ftpEncodings = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun ftpEncoding(conn: StorageConnection): String = ftpEncodings[conn.id] ?: "UTF-8"

    private fun ftpList(conn: StorageConnection, path: String): List<RemoteItem> {
        // 优先 UTF-8；若服务器实际使用 GBK（Windows / Serv-U 等）导致文件名出现替换符，
        // 再用 GBK 重新列一次目录。
        val utf8 = ftpListWith(conn, path, "UTF-8")
        val garbled = utf8.any { item -> item.name.any { it == '\uFFFD' || it == '?' } }
        if (!garbled) {
            ftpEncodings[conn.id] = "UTF-8"
            return utf8
        }
        val gbk = runCatching { ftpListWith(conn, path, "GBK") }.getOrNull()
        if (gbk != null && gbk.none { item -> item.name.any { it == '\uFFFD' || it == '?' } }) {
            ftpEncodings[conn.id] = "GBK"
            return gbk
        }
        return utf8
    }

    private fun ftpListWith(conn: StorageConnection, path: String, encoding: String): List<RemoteItem> =
        withFtp(conn, encoding) { ftp ->
            // path 相对 basePath；dir 为 FTP 服务器上的绝对路径，仅用于切换目录
            val dir = if (path.isBlank()) conn.basePath.ifBlank { "/" } else joinPath(conn.basePath, path)
            ftp.changeWorkingDirectory(dir)
            ftp.listFiles().map { f: FTPFile ->
                RemoteItem(
                    name = f.name,
                    // 统一返回相对 basePath 的路径，与 SMB/WebDAV 一致
                    path = joinPath(path, f.name),
                    isDirectory = f.isDirectory,
                    size = f.size,
                )
            }
        }

    /** 相对 basePath 的 path → FTP 服务器绝对路径。 */
    private fun ftpAbsPath(conn: StorageConnection, path: String): String = joinPath(conn.basePath, path)

    private fun ftpSize(conn: StorageConnection, path: String): Long =
        withFtp(conn, ftpEncoding(conn)) { ftp ->
            val abs = ftpAbsPath(conn, path)
            ftp.listFiles(abs).firstOrNull()?.size ?: runCatching {
                ftp.setRestartOffset(0); ftp.retrieveFileStream(abs)?.use { -1L } ?: -1L
            }.getOrDefault(-1L)
        }

    private fun ftpStream(conn: StorageConnection, path: String, offset: Long): InputStream {
        val ftp = FTPClient()
        ftp.setControlEncoding(ftpEncoding(conn))
        ftp.connect(conn.host, conn.port)
        ftp.login(conn.user, conn.password)
        ftp.enterLocalPassiveMode()
        ftp.setFileType(FTP.BINARY_FILE_TYPE)
        if (offset > 0) ftp.setRestartOffset(offset)
        val abs = ftpAbsPath(conn, path)
        val stream = ftp.retrieveFileStream(abs)
            ?: throw IllegalStateException("FTP 读取失败：$abs")
        return object : InputStream() {
            override fun read() = stream.read()
            override fun read(b: ByteArray, off: Int, len: Int) = stream.read(b, off, len)
            override fun close() {
                runCatching { stream.close() }
                runCatching { ftp.completePendingCommand() }
                runCatching { if (ftp.isConnected) ftp.logout() }
                runCatching { ftp.disconnect() }
            }
        }
    }
}

/** 拼接远端路径，去掉多余斜杠。 */
private fun joinPath(base: String, child: String): String {
    val b = base.replace('\\', '/').trim('/')
    val c = child.replace('\\', '/').trim('/')
    return when {
        b.isBlank() -> c
        c.isBlank() -> b
        else -> "$b/$c"
    }
}
