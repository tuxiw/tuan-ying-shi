package com.tuanyingshi.ui.player.subtitle

import android.content.Context
import android.net.Uri
import android.util.Log
import com.tuanyingshi.TuanyingApp
import com.tuanyingshi.util.applyProxy
import com.tuanyingshi.util.preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 外部字幕仓库：导入 / 删除 / 切换轨道，并持久化字幕样式与时间偏移。
 *
 * 导入时把文件内容复制到应用私有 `files/subtitles/` 目录并立即解析缓存，
 * 因此 SAF 授权不会过期、换集 / 重启 App 后仍能直接使用，也无需申请存储权限。
 */
object SubtitleManager {
    private const val TAG = "SubtitleManager"
    private const val KEY_SETTINGS = "player_subtitle_settings"
    private const val KEY_TRACKS = "player_subtitle_tracks"
    private const val DIR_NAME = "subtitles"

    private val appContext: Context get() = TuanyingApp.getInstance()
    private val prefs get() = appContext.preferences
    private val subtitleDir: File get() = File(appContext.filesDir, DIR_NAME).also { it.mkdirs() }

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<SubtitleSettings> = _settings.asStateFlow()

    private val _tracks = MutableStateFlow(loadTracks())
    val tracks: StateFlow<List<ExternalSubtitleTrack>> = _tracks.asStateFlow()

    /** 已解析的字幕内容缓存：trackId → cues。 */
    private val cueCache = mutableMapOf<String, List<SubtitleCue>>()

    /** 内嵌字幕轨道列表（由内核上报）。 */
    private val _embeddedTracks = MutableStateFlow<List<String>>(emptyList())
    val embeddedTracks: StateFlow<List<String>> = _embeddedTracks.asStateFlow()

    /** 内嵌字幕文本（由 Media3 TextRenderer 上报，宿主写入）。 */
    private val _embeddedCues = MutableStateFlow<List<String>>(emptyList())
    val embeddedCues: StateFlow<List<String>> = _embeddedCues.asStateFlow()

    fun setEmbeddedTracks(labels: List<String>) {
        _embeddedTracks.value = labels
    }

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .applyProxy()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    init {
        // 启动时预热当前激活轨道的字幕，避免首帧后才读盘
        _settings.value.activeTrackId?.let { id ->
            val track = _tracks.value.firstOrNull { it.id == id }
            if (track != null) {
                runCatching { cueCache[id] = SubtitleParser.parse(track.fileName, File(subtitleDir, track.fileName).readText(Charsets.UTF_8)) }
            }
        }
    }

    private fun loadSettings(): SubtitleSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return SubtitleSettings()
        return runCatching {
            val o = org.json.JSONObject(raw)
            SubtitleSettings(
                enabled = o.optBoolean("enabled", true),
                offsetMs = o.optLong("offsetMs", 0L),
                fontSizeSp = o.optDouble("fontSizeSp", 20.0).toFloat().coerceIn(10f, 40f),
                textColorArgb = o.optLong("textColorArgb", 0xFFFFFFFFL),
                outlineColorArgb = o.optLong("outlineColorArgb", 0xFF000000L),
                outlineWidthDp = o.optDouble("outlineWidthDp", 2.0).toFloat().coerceIn(0f, 6f),
                backgroundAlpha = o.optDouble("backgroundAlpha", 0.45).toFloat().coerceIn(0f, 1f),
                bottomMarginDp = o.optDouble("bottomMarginDp", 48.0).toFloat().coerceIn(0f, 240f),
                activeTrackId = o.optString("activeTrackId", "").ifEmpty { null },
                useEmbedded = o.optBoolean("useEmbedded", false),
            )
        }.getOrDefault(SubtitleSettings())
    }

    private fun loadTracks(): List<ExternalSubtitleTrack> {
        val raw = prefs.getString(KEY_TRACKS, null) ?: return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val file = o.optString("fileName", "")
                if (file.isBlank() || !File(subtitleDir, file).exists()) return@mapNotNull null
                ExternalSubtitleTrack(
                    id = o.optString("id", file),
                    name = o.optString("name", file),
                    fileName = file,
                    sourceUrl = o.optString("sourceUrl", "").ifEmpty { null },
                    cueCount = o.optInt("cueCount", 0),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun persistSettings() {
        val s = _settings.value
        val o = org.json.JSONObject().apply {
            put("enabled", s.enabled)
            put("offsetMs", s.offsetMs)
            put("fontSizeSp", s.fontSizeSp.toDouble())
            put("textColorArgb", s.textColorArgb)
            put("outlineColorArgb", s.outlineColorArgb)
            put("outlineWidthDp", s.outlineWidthDp.toDouble())
            put("backgroundAlpha", s.backgroundAlpha.toDouble())
            put("bottomMarginDp", s.bottomMarginDp.toDouble())
            put("activeTrackId", s.activeTrackId ?: "")
            put("useEmbedded", s.useEmbedded)
        }
        prefs.edit().putString(KEY_SETTINGS, o.toString()).apply()
        _settings.value = s
    }

    private fun persistTracks() {
        val arr = org.json.JSONArray()
        _tracks.value.forEach { t ->
            arr.put(
                org.json.JSONObject().apply {
                    put("id", t.id)
                    put("name", t.name)
                    put("fileName", t.fileName)
                    put("sourceUrl", t.sourceUrl ?: "")
                    put("cueCount", t.cueCount)
                },
            )
        }
        prefs.edit().putString(KEY_TRACKS, arr.toString()).apply()
    }

    fun update(transform: (SubtitleSettings) -> SubtitleSettings) {
        transform(_settings.value).let { next ->
            _settings.value = next
            persistSettings()
        }
    }

    fun setEmbeddedCues(cues: List<String>) {
        _embeddedCues.value = cues
    }

    fun clearEmbeddedCues() = setEmbeddedCues(emptyList())

    /** 从本地内容 URI 导入字幕文件。 */
    suspend fun importLocal(context: Context, uri: Uri, displayName: String? = null): Result<ExternalSubtitleTrack> =
        withContext(Dispatchers.IO) {
            runCatching {
                val name = displayName ?: queryDisplayName(context, uri) ?: "subtitle.srt"
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("无法读取字幕文件")
                saveAndParse(name, bytes, sourceUrl = null)
            }.onFailure { Log.w(TAG, "importLocal failed", it) }
        }

    /** 从网络链接导入字幕（遵循 App 代理设置）。 */
    suspend fun importUrl(url: String): Result<ExternalSubtitleTrack> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(url.startsWith("http://", true) || url.startsWith("https://", true)) {
                    "仅支持 http/https 字幕链接"
                }
                val request = Request.Builder().url(url).build()
                httpClient.newCall(request).execute().use { resp ->
                    require(resp.isSuccessful) { "下载字幕失败：HTTP ${resp.code}" }
                    val name = resp.header("Content-Disposition")
                        ?.let { Regex("filename\\*?=(?:\"([^\"]+)\"|[^\";]+)").find(it)?.groupValues?.getOrNull(1) }
                        ?: url.substringBefore('?').substringAfterLast('/').ifEmpty { "network.srt" }
                    val bytes = resp.body?.bytes() ?: error("字幕内容为空")
                    saveAndParse(name, bytes, sourceUrl = url)
                }
            }.onFailure { Log.w(TAG, "importUrl failed", it) }
        }

    private fun saveAndParse(rawName: String, bytes: ByteArray, sourceUrl: String?): ExternalSubtitleTrack {
        val text = decodeText(bytes)
        require(text.isNotBlank()) { "字幕文件为空" }
        val cues = SubtitleParser.parse(rawName, text)
        require(cues.isNotEmpty()) { "未解析到有效字幕（支持 SRT / VTT / ASS）" }
        val id = "sub_${System.currentTimeMillis()}_${(Math.random() * 10000).toInt()}"
        val safeName = rawName.replace(Regex("[^\\w.\\-\u4e00-\u9fa5]"), "_").take(80)
        val storedName = "${id}_$safeName"
        File(subtitleDir, storedName).writeBytes(bytes)
        val track = ExternalSubtitleTrack(
            id = id,
            name = rawName.substringBeforeLast('.'),
            fileName = storedName,
            sourceUrl = sourceUrl,
            cueCount = cues.size,
        )
        cueCache[id] = cues
        _tracks.value = listOf(track) + _tracks.value
        persistTracks()
        update { it.copy(enabled = true, useEmbedded = false, activeTrackId = id) }
        return track
    }

    /** 自动检测 UTF-8 / UTF-16 / GBK 编码，兼容常见的中文 ASS/SRT 字幕。 */
    private fun decodeText(bytes: ByteArray): String {
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, Charsets.UTF_16BE)
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        // UTF-8 解码出现替换字符时回退到 GBK
        return if (utf8.contains('\uFFFD')) String(bytes, charset("GBK")) else utf8
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }.getOrNull()

    fun selectTrack(trackId: String?) {
        update {
            if (trackId == null) it.copy(activeTrackId = null)
            else it.copy(activeTrackId = trackId, enabled = true, useEmbedded = false)
        }
    }

    fun selectEmbedded() = update { it.copy(useEmbedded = true, activeTrackId = null, enabled = true) }

    fun removeTrack(trackId: String) {
        val track = _tracks.value.firstOrNull { it.id == trackId } ?: return
        runCatching { File(subtitleDir, track.fileName).delete() }
        cueCache.remove(trackId)
        _tracks.value = _tracks.value.filterNot { it.id == trackId }
        persistTracks()
        if (_settings.value.activeTrackId == trackId) {
            update { it.copy(activeTrackId = null) }
        }
    }

    fun cuesOf(trackId: String): List<SubtitleCue> {
        cueCache[trackId]?.let { return it }
        val track = _tracks.value.firstOrNull { it.id == trackId } ?: return emptyList()
        val cues = runCatching {
            SubtitleParser.parse(track.fileName, File(subtitleDir, track.fileName).readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
        cueCache[trackId] = cues
        return cues
    }

    /**
     * 返回当前播放位置应显示的字幕文本（含时间偏移）。
     * 同一时刻的多条字幕（如 ASS 双行对白）按时间顺序换行合并。
     */
    fun currentTextAt(positionMs: Long): String? {
        val s = _settings.value
        if (!s.enabled) return null
        if (s.useEmbedded) return _embeddedCues.value.joinToString("\n").ifEmpty { null }
        val id = s.activeTrackId ?: return null
        val shifted = positionMs - s.offsetMs
        val hits = cuesOf(id).filter { shifted in it.startMs..it.endMs }
        return hits.joinToString("\n") { it.text }.ifEmpty { null }
    }
}
