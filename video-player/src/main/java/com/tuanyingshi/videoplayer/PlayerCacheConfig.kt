package com.tuanyingshi.videoplayer

import android.content.Context
import java.io.File

/**
 * 播放器侧缓存开关（跨模块桥接）。
 *
 * video-player 是独立模块，不能依赖 app 模块的 CachePrefs，
 * 因此把「HLS 预览帧缓存」的开关与清理能力放在这里，
 * 由 app 侧的 CachePrefs 在初始化 / 用户切换时写入 [hlsPreviewEnabled]。
 */
object PlayerCacheConfig {

    /** HLS 预览缓存目录名（位于 context.cacheDir 下）。 */
    const val HLS_PREVIEW_DIR = "hls_preview"

    /** 是否允许写入 HLS 预览分片。默认开启；app 启动后会用持久化偏好覆盖。 */
    @Volatile
    var hlsPreviewEnabled: Boolean = true

    /** HLS 预览缓存占用字节数。 */
    fun hlsPreviewCacheSize(context: Context): Long =
        dirSize(File(context.cacheDir, HLS_PREVIEW_DIR))

    /** 清理 HLS 预览缓存，返回释放的字节数。 */
    fun clearHlsPreviewCache(context: Context): Long {
        val dir = File(context.cacheDir, HLS_PREVIEW_DIR)
        val size = dirSize(dir)
        runCatching { dir.deleteRecursively() }
        return size
    }

    private fun dirSize(dir: File): Long =
        if (!dir.exists()) 0L else dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
}
