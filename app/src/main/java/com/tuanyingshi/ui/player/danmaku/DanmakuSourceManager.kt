package com.tuanyingshi.ui.player.danmaku

import android.content.Context
import android.net.Uri
import android.util.Log
import com.tuanyingshi.TuanyingApp
import com.tuanyingshi.data.remote.dandanplay.DanmakuItem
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

/** 弹幕来源类型。 */
enum class DanmakuSourceKind { LOCAL, NETWORK }

/** 用户导入的自定义弹幕源。 */
data class DanmakuSource(
    val id: String,
    val name: String,
    val kind: DanmakuSourceKind,
    /** 本地源为应用私有文件名；网络源为 URL。 */
    val location: String,
    val itemCount: Int,
)

/**
 * 自定义弹幕源仓库（本地文件 / 网络弹幕链接）。
 *
 * - `activeSourceId == null` 表示使用 ViewModel 的自动匹配弹幕（弹弹play / 后端）；
 * - 导入的本地文件复制到 `files/danmaku/`，避免 SAF 授权过期；
 * - 网络链接通过 App 代理设置下载并解析，缓存到内存，并在源列表里保留以便下次一键重新加载。
 */
object DanmakuSourceManager {
    private const val TAG = "DanmakuSourceManager"
    private const val KEY_SOURCES = "player_danmaku_custom_sources"
    private const val KEY_ACTIVE = "player_danmaku_active_source"
    private const val DIR_NAME = "danmaku"

    private val appContext: Context get() = TuanyingApp.getInstance()
    private val prefs get() = appContext.preferences
    private val danmakuDir: File get() = File(appContext.filesDir, DIR_NAME).also { it.mkdirs() }

    private val _sources = MutableStateFlow(loadSources())
    val sources: StateFlow<List<DanmakuSource>> = _sources.asStateFlow()

    private val _activeSourceId = MutableStateFlow(prefs.getString(KEY_ACTIVE, null))
    val activeSourceId: StateFlow<String?> = _activeSourceId.asStateFlow()

    /** 当前生效的自定义弹幕条目；null 表示回退到自动匹配。 */
    private val _activeItems = MutableStateFlow<List<DanmakuItem>?>(null)
    val activeItems: StateFlow<List<DanmakuItem>?> = _activeItems.asStateFlow()

    private val httpClient by lazy {
        OkHttpClient.Builder().applyProxy()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    init {
        // 启动时恢复上次选中的自定义弹幕源
        val id = _activeSourceId.value
        if (id != null) {
            val source = _sources.value.firstOrNull { it.id == id }
            if (source != null) {
                runCatching { loadItems(source) }
                    .onSuccess { _activeItems.value = it }
                    .onFailure { Log.w(TAG, "restore active danmaku source failed", it) }
            } else {
                _activeSourceId.value = null
            }
        }
    }

    private fun loadSources(): List<DanmakuSource> {
        val raw = prefs.getString(KEY_SOURCES, null) ?: return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val kind = runCatching { DanmakuSourceKind.valueOf(o.optString("kind", "LOCAL")) }
                    .getOrDefault(DanmakuSourceKind.LOCAL)
                val location = o.optString("location", "")
                if (location.isBlank()) return@mapNotNull null
                if (kind == DanmakuSourceKind.LOCAL && !File(danmakuDir, location).exists()) return@mapNotNull null
                DanmakuSource(
                    id = o.optString("id", location),
                    name = o.optString("name", location),
                    kind = kind,
                    location = location,
                    itemCount = o.optInt("itemCount", 0),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun persistSources() {
        val arr = org.json.JSONArray()
        _sources.value.forEach { s ->
            arr.put(
                org.json.JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("kind", s.kind.name)
                    put("location", s.location)
                    put("itemCount", s.itemCount)
                },
            )
        }
        prefs.edit().putString(KEY_SOURCES, arr.toString()).apply()
    }

    private fun setActiveId(id: String?) {
        _activeSourceId.value = id
        prefs.edit().putString(KEY_ACTIVE, id).apply()
    }

    /** 合并自定义弹幕与 ViewModel 自动匹配的弹幕；有自定义源时优先使用自定义源。 */
    fun effectiveItems(autoItems: List<DanmakuItem>): List<DanmakuItem> =
        _activeItems.value ?: autoItems

    /** 从本地文件导入弹幕（XML / ASS / SRT / JSON）。 */
    suspend fun importLocal(context: Context, uri: Uri, displayName: String? = null): Result<DanmakuSource> =
        withContext(Dispatchers.IO) {
            runCatching {
                val name = displayName ?: queryDisplayName(context, uri) ?: "danmaku.xml"
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("无法读取弹幕文件")
                val items = DanmakuParser.parse(name, decodeText(bytes))
                require(items.isNotEmpty()) { "未解析到有效弹幕（支持 XML / ASS / SRT / JSON）" }
                val id = "dm_${System.currentTimeMillis()}_${(Math.random() * 10000).toInt()}"
                val storedName = "${id}_${name.replace(Regex("[^\\w.\\-\u4e00-\u9fa5]"), "_").take(80)}"
                File(danmakuDir, storedName).writeBytes(bytes)
                val source = DanmakuSource(
                    id = id,
                    name = name.substringBeforeLast('.'),
                    kind = DanmakuSourceKind.LOCAL,
                    location = storedName,
                    itemCount = items.size,
                )
                addAndActivate(source, items)
            }.onFailure { Log.w(TAG, "importLocal failed", it) }
        }

    /** 从网络链接导入弹幕（遵循 App 代理设置）。 */
    suspend fun importUrl(url: String, nameHint: String? = null): Result<DanmakuSource> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(url.startsWith("http://", true) || url.startsWith("https://", true)) {
                    "仅支持 http/https 弹幕链接"
                }
                val request = Request.Builder().url(url).build()
                httpClient.newCall(request).execute().use { resp ->
                    require(resp.isSuccessful) { "下载弹幕失败：HTTP ${resp.code}" }
                    val name = nameHint?.takeIf { it.isNotBlank() }
                        ?: resp.header("Content-Disposition")
                            ?.let { Regex("filename\\*?=(?:\"([^\"]+)\"|[^\";]+)").find(it)?.groupValues?.getOrNull(1) }
                        ?: url.substringBefore('?').substringAfterLast('/').ifEmpty { "danmaku.xml" }
                    val bytes = resp.body?.bytes() ?: error("弹幕内容为空")
                    val items = DanmakuParser.parse(name, decodeText(bytes))
                    require(items.isNotEmpty()) { "未解析到有效弹幕（支持 XML / ASS / SRT / JSON）" }
                    val id = "net_${System.currentTimeMillis()}_${(Math.random() * 10000).toInt()}"
                    val source = DanmakuSource(
                        id = id,
                        name = name.substringBeforeLast('.'),
                        kind = DanmakuSourceKind.NETWORK,
                        location = url,
                        itemCount = items.size,
                    )
                    addAndActivate(source, items)
                }
            }.onFailure { Log.w(TAG, "importUrl failed", it) }
        }

    /** 重新激活已保存的自定义源（网络源会重新拉取最新内容）。 */
    suspend fun activate(sourceId: String?): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (sourceId == null) {
                setActiveId(null)
                _activeItems.value = null
                return@runCatching
            }
            val source = _sources.value.firstOrNull { it.id == sourceId }
                ?: error("弹幕源不存在")
            val items = loadItems(source)
            _activeItems.value = items
            setActiveId(sourceId)
        }.onFailure { Log.w(TAG, "activate failed", it) }
    }

    fun remove(sourceId: String) {
        val source = _sources.value.firstOrNull { it.id == sourceId } ?: return
        if (source.kind == DanmakuSourceKind.LOCAL) {
            runCatching { File(danmakuDir, source.location).delete() }
        }
        _sources.value = _sources.value.filterNot { it.id == sourceId }
        persistSources()
        if (_activeSourceId.value == sourceId) {
            setActiveId(null)
            _activeItems.value = null
        }
    }

    private fun addAndActivate(source: DanmakuSource, items: List<DanmakuItem>): DanmakuSource {
        _sources.value = listOf(source) + _sources.value
        persistSources()
        _activeItems.value = items
        setActiveId(source.id)
        return source
    }

    private fun loadItems(source: DanmakuSource): List<DanmakuItem> {
        val bytes = if (source.kind == DanmakuSourceKind.LOCAL) {
            File(danmakuDir, source.location).readBytes()
        } else {
            httpClient.newCall(Request.Builder().url(source.location).build()).execute().use { resp ->
                require(resp.isSuccessful) { "下载弹幕失败：HTTP ${resp.code}" }
                resp.body?.bytes() ?: error("弹幕内容为空")
            }
        }
        val items = DanmakuParser.parse(source.location, decodeText(bytes))
        require(items.isNotEmpty()) { "弹幕源无有效弹幕" }
        return items
    }

    private fun decodeText(bytes: ByteArray): String {
        val utf8 = String(bytes, Charsets.UTF_8)
        return if (utf8.contains('\uFFFD')) String(bytes, charset("GBK")) else utf8
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }.getOrNull()
}
