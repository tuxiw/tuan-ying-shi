package com.tuanyingshi.util

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * 扫描结果中的单个本地番剧视频。
 * 典型文件名：`花织即使是转生也想打架 - 第01集.ts` → 番名 + 第01集。
 */
data class ScannedLocalVideo(
    val file: File,
    val animeTitle: String,
    val episodeName: String,
    val episodeNumber: Int?,
    val size: Long,
) {
    val absolutePath: String get() = file.absolutePath
    val parentDir: String get() = file.parent ?: file.absolutePath
    val fileName: String get() = file.name
}

/**
 * 下载位置本地视频扫描结果。
 *
 * @param videos 未纳入应用下载记录、且文件名符合番剧分集格式的视频；
 * @param needsPermission 目录位于共享存储但缺少文件访问权限（此时无法可靠列举文件）；
 * @param rootDir 当前下载位置根目录（用于提示文案）。
 */
data class LocalVideoScanResult(
    val videos: List<ScannedLocalVideo> = emptyList(),
    val needsPermission: Boolean = false,
    val rootDir: File? = null,
) {
    val isEmpty: Boolean get() = videos.isEmpty()
    val groupCount: Int get() = videos.map { it.animeTitle }.distinct().size
    val firstTitle: String get() = videos.firstOrNull()?.animeTitle.orEmpty()

    /** 文件集合指纹：用于「忽略」提示，只有新增/删除/变化文件时才再次提示。 */
    val fingerprint: String get() = LocalVideoScanner.computeFingerprint(videos)
}

/**
 * 本地番剧视频扫描器：扫描用户下载位置（含子目录，如 Download/MP4）中的
 * `<番名> - 第NN集.ts/mp4/...` 文件，找出尚未被「我的下载」记录的文件。
 *
 * 只读扫描，不移动、不修改、不删除用户文件。
 */
object LocalVideoScanner {
    private val VIDEO_EXTENSIONS = setOf("ts", "mp4", "mkv", "avi", "mov", "webm", "flv", "m4v")
    private const val MAX_DEPTH = 3
    private const val MAX_FILES = 3000
    private const val MAX_DIRS = 200
    private const val MIN_FILE_SIZE = 1024L

    /** 分隔符：中英文连字符 / 下划线，两侧空白可选（如 ` - `、`-`、`_`）。 */
    private val SEPARATOR = Regex("""\s*[-—–－_]\s*""")

    /** 集数标记：只有分隔符右侧包含这类标记，才认定为番剧分集视频。 */
    private val EPISODE_TOKEN = Regex(
        """(?i)(第\s*\d{1,4}\s*[集话話期]|EP\s*\d{1,4}|E\d{1,4}|\d{1,4}\s*[集话話期]|OVA|OAD|SP\s*\d*|特典|预告|PV|CM|NC?OP|NC?ED)""",
    )

    /** 扫描当前下载位置；[knownPaths] 为已在下载记录中的文件绝对路径集合。 */
    fun scanDownloadDir(context: Context, knownPaths: Set<String>): LocalVideoScanResult {
        val root = resolveDownloadDir(context)
        val needsPermission = !hasStorageAccess(context) && !isInAppPrivateDir(context, root)
        if (needsPermission) {
            return LocalVideoScanResult(needsPermission = true, rootDir = root)
        }
        val known = knownPaths.mapNotNull { canonicalPath(it) }.toSet()
        return LocalVideoScanResult(videos = scanDir(root, known), rootDir = root)
    }

    /** 递归列举目录并解析番剧分集文件（限制深度与数量，避免大目录卡顿）。 */
    fun scanDir(
        root: File,
        knownPaths: Set<String>,
        maxDepth: Int = MAX_DEPTH,
    ): List<ScannedLocalVideo> {
        if (!root.exists() || !root.isDirectory) return emptyList()
        val result = mutableListOf<ScannedLocalVideo>()
        val visitedDirs = mutableSetOf<String>()
        canonicalPath(root)?.let { visitedDirs.add(it) }
        var seenFiles = 0

        fun walk(dir: File, depth: Int) {
            if (depth > maxDepth || visitedDirs.size >= MAX_DIRS || seenFiles >= MAX_FILES) return
            val entries = runCatching { dir.listFiles() }.getOrNull() ?: return
            // 子目录优先按名称排序，保证扫描顺序稳定
            for (entry in entries.sortedWith(compareBy({ !it.isDirectory }, { it.name }))) {
                if (seenFiles >= MAX_FILES || visitedDirs.size >= MAX_DIRS) return
                val name = entry.name
                if (name.startsWith(".") || name == "img" || name == "Android") continue
                if (entry.isDirectory) {
                    val canonical = canonicalPath(entry) ?: continue
                    if (visitedDirs.add(canonical)) walk(entry, depth + 1)
                } else if (entry.isFile) {
                    seenFiles++
                    if (entry.length() < MIN_FILE_SIZE) continue
                    if (name.endsWith(".part", true) || name.endsWith(".download", true) ||
                        name.endsWith(".tmp", true)
                    ) continue
                    val ext = name.substringAfterLast('.', "")
                    if (ext.lowercase() !in VIDEO_EXTENSIONS) continue
                    val canonical = canonicalPath(entry) ?: entry.absolutePath
                    if (canonical in knownPaths) continue
                    parseAnimeVideo(entry)?.let { result.add(it) }
                }
            }
        }

        walk(root, 0)
        return result
    }

    /**
     * 从文件名解析番名与集名。
     * 只接受「番名 + 分隔符 + 集数标记」格式（如 `花织即使是转生也想打架 - 第01集.ts`），
     * 避免把下载目录里普通非番剧视频误判为可导入剧集。
     */
    fun parseAnimeVideo(file: File): ScannedLocalVideo? {
        val stem = file.name.substringBeforeLast('.')
        if (stem.isBlank()) return null
        val matches = SEPARATOR.findAll(stem).toList()
        for (m in matches.asReversed()) {
            val left = stem.substring(0, m.range.first).trim()
            val right = stem.substring(m.range.last + 1).trim()
            if (left.isBlank() || right.isBlank() || right.length > 60) continue
            if (!EPISODE_TOKEN.containsMatchIn(right)) continue
            return ScannedLocalVideo(
                file = file,
                animeTitle = left,
                episodeName = right,
                episodeNumber = episodeNumber(right),
                size = file.length(),
            )
        }
        return null
    }

    /**
     * 从集名解析集号：第03话 / EP03 / 第3集 / 3 → 3；解析不到返回 null。
     * 下载模块 [com.tuanyingshi.ui.download.DownloadManager] 也复用此方法，
     * 保证扫描导入与正常下载的分组排序一致。
     */
    fun parseEpisodeNumber(name: String): Int? {
        val patterns = listOf(
            Regex("第\\s*(\\d{1,4})\\s*[集话話期]"),
            Regex("(?i)EP\\s*(\\d{1,4})"),
            Regex("(\\d{1,4})\\s*[集话話期]"),
            Regex("^\\s*(\\d{1,4})\\s*$"),
        )
        for (re in patterns) {
            re.find(name)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun episodeNumber(episodeName: String): Int? = parseEpisodeNumber(episodeName)

    private fun canonicalPath(file: File): String? =
        runCatching { file.canonicalPath }.getOrNull() ?: runCatching { file.absolutePath }.getOrNull()

    private fun canonicalPath(path: String): String? = canonicalPath(File(path))

    /** 计算文件集合的稳定指纹（路径 + 大小），供「忽略提示」持久化使用。 */
    fun computeFingerprint(videos: List<ScannedLocalVideo>): String {
        if (videos.isEmpty()) return ""
        val joined = videos
            .sortedBy { it.absolutePath }
            .joinToString("\n") { "${it.absolutePath}|${it.size}" }
        val bytes = MessageDigest.getInstance("SHA-256").digest(joined.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }.take(32)
    }
}
