package com.tuanyingshi.util

import android.content.Context
import android.os.Build
import coil.Coil
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.imageLoader
import com.tuanyingshi.TuanyingApp
import com.tuanyingshi.videoplayer.PlayerCacheConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import java.io.File

/**
 * 缓存开关偏好。
 *
 * 三类可开关的缓存（均真实生效）：
 * - 图片缓存：`cache_image_enabled`，控制 Coil 内存 + 磁盘缓存；
 * - 视频预览缓存：`cache_hls_preview_enabled`，控制播放器 HLS 进度条预览帧落盘；
 * - 搜索结果缓存：`cache_search_enabled`，控制 [SearchResultCache] 的内存缓存。
 *
 * 与其余偏好同址持久化于 `tuanying_prefs`；key 统一 `cache_` 前缀，
 * 归入配置备份的「网络与数据」分类。
 */
object CachePrefs {

    private const val KEY_IMAGE = "cache_image_enabled"
    private const val KEY_HLS_PREVIEW = "cache_hls_preview_enabled"
    private const val KEY_SEARCH = "cache_search_enabled"

    /** Coil 默认磁盘缓存目录名（位于 cacheDir 下）。 */
    const val IMAGE_CACHE_DIR = "image_cache"

    private val prefs = TuanyingApp.getInstance().preferences

    var imageEnabled: Boolean = prefs.getBoolean(KEY_IMAGE, true)
        private set
    var hlsPreviewEnabled: Boolean = prefs.getBoolean(KEY_HLS_PREVIEW, true)
        private set
    var searchEnabled: Boolean = prefs.getBoolean(KEY_SEARCH, true)
        private set

    private val _imageFlow = MutableStateFlow(imageEnabled)
    val imageFlow = _imageFlow.asStateFlow()
    private val _hlsFlow = MutableStateFlow(hlsPreviewEnabled)
    val hlsFlow = _hlsFlow.asStateFlow()
    private val _searchFlow = MutableStateFlow(searchEnabled)
    val searchFlow = _searchFlow.asStateFlow()

    init {
        // 启动时把持久化值同步到各模块（播放器桥、搜索缓存均为进程内对象）
        applyToModules()
    }

    /** 确保 object 已初始化（在 Application.onCreate 中调用）。 */
    fun ensureInitialized() = Unit

    private fun applyToModules() {
        PlayerCacheConfig.hlsPreviewEnabled = hlsPreviewEnabled
        SearchResultCache.enabled = searchEnabled
    }

    fun setImageEnabled(enabled: Boolean, context: Context) {
        if (imageEnabled == enabled) return
        prefs.edit().putBoolean(KEY_IMAGE, enabled).apply()
        imageEnabled = enabled
        _imageFlow.value = enabled
        // 重建全局 ImageLoader，使内存/磁盘缓存开关立即生效（新发起的图片请求按新配置）
        Coil.setImageLoader(buildAppImageLoader(context.applicationContext))
        if (!enabled) {
            // 关闭时顺手清掉已有图片磁盘缓存，立即释放空间
            runCatching { File(context.cacheDir, IMAGE_CACHE_DIR).deleteRecursively() }
        }
    }

    fun setHlsPreviewEnabled(enabled: Boolean, context: Context) {
        if (hlsPreviewEnabled == enabled) return
        prefs.edit().putBoolean(KEY_HLS_PREVIEW, enabled).apply()
        hlsPreviewEnabled = enabled
        _hlsFlow.value = enabled
        PlayerCacheConfig.hlsPreviewEnabled = enabled
        if (!enabled) {
            runCatching { PlayerCacheConfig.clearHlsPreviewCache(context) }
        }
    }

    fun setSearchEnabled(enabled: Boolean) {
        if (searchEnabled == enabled) return
        prefs.edit().putBoolean(KEY_SEARCH, enabled).apply()
        searchEnabled = enabled
        _searchFlow.value = enabled
        SearchResultCache.enabled = enabled
        if (!enabled) SearchResultCache.clear()
    }

    /** 仅清理图片磁盘 + 内存缓存，不改变开关。 */
    @OptIn(ExperimentalCoilApi::class)
    fun clearImageCache(context: Context) {
        runCatching { File(context.cacheDir, IMAGE_CACHE_DIR).deleteRecursively() }
        runCatching { context.imageLoader.memoryCache?.clear() }
        runCatching { context.imageLoader.diskCache?.clear() }
    }

    /** 清空已产生的缓存数据（不影响开关）。返回释放的字节数。 */
    @OptIn(ExperimentalCoilApi::class)
    fun clearGenerated(context: Context) {
        runCatching { File(context.cacheDir, IMAGE_CACHE_DIR).deleteRecursively() }
        runCatching { context.imageLoader.memoryCache?.clear() }
        runCatching { context.imageLoader.diskCache?.clear() }
        PlayerCacheConfig.clearHlsPreviewCache(context)
        runCatching { File(context.cacheDir, "ext_video").deleteRecursively() }
        SearchResultCache.clear()
        // cacheDir 下其余系统缓存（WebView / OkHttp 等生成）
        val keep = setOf(IMAGE_CACHE_DIR, PlayerCacheConfig.HLS_PREVIEW_DIR, "ext_video")
        runCatching {
            context.cacheDir.listFiles()?.forEach { f ->
                if (f.name !in keep) {
                    if (f.isDirectory) f.deleteRecursively() else f.delete()
                }
            }
        }
    }

    /**
     * 重建图片 ImageLoader（供 App 工厂与开关切换共用同一套配置）。
     * Coil 2.x 全局关闭缓存需给 builder 传 null；不调用这些方法则使用默认缓存。
     */
    @OptIn(ExperimentalCoilApi::class)
    fun buildAppImageLoader(context: Context): ImageLoader {
        val builder = ImageLoader.Builder(context)
            .okHttpClient { OkHttpClient.Builder().applyProxy().build() }
            // 加载动画 GIF：API 28+ 用系统 ImageDecoder（解码更快且省内存），
            // 低版本回退到 coil-gif 的 GifDecoder。两者都注册，Coil 按序自动选择可用者。
            .components {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
        if (!imageEnabled) {
            builder.memoryCache(null).diskCache(null)
        }
        return builder.build()
    }
}
