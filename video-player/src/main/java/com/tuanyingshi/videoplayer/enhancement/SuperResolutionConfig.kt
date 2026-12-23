/*
 * Anime4K 详细超分配置（对齐参考播放器 xiaomiao-player 的 SuperResolutionService）。
 *
 * 模式 A/B/C 面向不同分辨率的动画，A+/B+/C+ 为双段重建链；
 * 质量 流畅(S)/均衡(M)/高清(L) 决定链内 CNN 着色器变体；
 * 线条加深 / 线条细化 / 去模糊为可叠加的后置滤镜。
 */

@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.tuanyingshi.videoplayer.enhancement

import androidx.media3.common.Effect
import com.tuanyingshi.videoplayer.enhancement.Anime4kMode.*
import com.tuanyingshi.videoplayer.enhancement.Anime4kQuality.*

/** Anime4K 超分模式（7 档，含关闭）。 */
enum class Anime4kMode(val id: String, val label: String, val description: String) {
    OFF("off", "关闭", "不启用超分辨率，输出原始画面"),
    A("a", "模式A", "优化 1080p 动画，处理高模糊度与重采样伪影"),
    B("b", "模式B", "优化 720p 动画，处理低模糊度与下采样振铃"),
    C("c", "模式C", "优化 480p 动画，最高 PSNR、低感知质量"),
    A_PLUS("a_plus", "模式A+", "A+A 双段放大，最高感知质量，更强的线条重建（较慢）"),
    B_PLUS("b_plus", "模式B+", "B+B 双段放大，高感知质量，更好的 720p 效果（较慢）"),
    C_PLUS("c_plus", "模式C+", "C+A 双段放大，略高感知质量，改进的 480p 效果（较慢）");

    companion object {
        fun byId(id: String?): Anime4kMode = entries.firstOrNull { it.id == id } ?: OFF
    }
}

/** 超分质量档：决定 CNN 着色器变体 S / M / L。 */
enum class Anime4kQuality(val suffix: String, val label: String, val description: String) {
    FAST("S", "流畅", "低 GPU 占用，速度优先"),
    BALANCED("M", "均衡", "速度与画质平衡，推荐"),
    HIGH("L", "高清", "高 GPU 占用，画质最佳");

    /** 双段链第二段 / 后置放大使用的低一级变体。 */
    fun lower(): Anime4kQuality = when (this) {
        HIGH -> BALANCED
        BALANCED -> FAST
        FAST -> FAST
    }

    companion object {
        fun bySuffix(raw: String?): Anime4kQuality =
            entries.firstOrNull { it.suffix.equals(raw, ignoreCase = true) } ?: BALANCED
    }
}

/**
 * 详细超分配置。线条处理开关为全局后处理，不依赖「记忆超分模式」是否开启。
 */
data class SuperResolutionConfig(
    val mode: Anime4kMode = OFF,
    val quality: Anime4kQuality = BALANCED,
    val darken: Boolean = false,
    val thin: Boolean = false,
    val deblur: Boolean = false,
) {
    val enabled: Boolean get() = mode != OFF

    /** 映射到旧的四档画质增强，供自动降级与既有偏好系统兼容。 */
    fun toEnhancementMode(): VideoEnhancementMode = when {
        mode == OFF -> VideoEnhancementMode.OFF
        mode in setOf(A_PLUS, B_PLUS, C_PLUS) || quality == HIGH -> VideoEnhancementMode.QUALITY
        quality == BALANCED -> VideoEnhancementMode.BALANCED
        else -> VideoEnhancementMode.PERFORMANCE
    }

    /**
     * 按模式 × 质量 × 线条滤镜构建 Media3 特效链。
     *
     * 与 mpv 版 `buildAnime4KChain` 对齐的语义：
     * - A 用 Restore + Upscale，B 用 Restore Soft + Upscale，C 用 Denoise Upscale；
     * - A+/B+/C+ 为双段重建（主档 + 低一档 Restore）后单次 2x 放大。
     *   把第二段重建放在放大前，避免 Media3 在 2x 尺寸上再分配一整套 CNN 中间纹理
     *   （1080p 源会产生 4K 级纹理，低端机易 OOM），同时保留「+」更强重建的观感；
     * - 线条滤镜按 去模糊 → 加深 → 细化 顺序追加在放大链之后。
     */
    fun buildEffects(): List<Effect> = buildList {
        if (!enabled) return@buildList
        val q = quality.suffix
        val lowerQ = quality.lower().suffix

        fun restore(soft: Boolean, suffix: String) = anime4kCnnEffect(
            asset = if (soft) "Anime4K_Restore_CNN_Soft_$suffix.glsl" else "Anime4K_Restore_CNN_$suffix.glsl",
            upscale = false,
        )
        fun upscale(denoise: Boolean, suffix: String) = anime4kCnnEffect(
            asset = if (denoise) "Anime4K_Upscale_Denoise_CNN_x2_$suffix.glsl" else "Anime4K_Upscale_CNN_x2_$suffix.glsl",
            upscale = true,
        )

        when (mode) {
            OFF -> Unit
            A -> {
                add(restore(soft = false, suffix = q))
                add(upscale(denoise = false, suffix = q))
            }
            B -> {
                add(restore(soft = true, suffix = q))
                add(upscale(denoise = false, suffix = q))
            }
            C -> add(upscale(denoise = true, suffix = q))
            A_PLUS -> {
                add(restore(soft = false, suffix = q))
                add(restore(soft = false, suffix = lowerQ))
                add(upscale(denoise = false, suffix = q))
            }
            B_PLUS -> {
                add(restore(soft = true, suffix = q))
                add(restore(soft = true, suffix = lowerQ))
                add(upscale(denoise = false, suffix = q))
            }
            C_PLUS -> {
                add(restore(soft = false, suffix = lowerQ))
                add(upscale(denoise = true, suffix = q))
            }
        }

        // 顺序与参考项目一致：去模糊 → 加深 → 细化
        if (deblur) add(Anime4kDeblurEffect)
        if (darken) add(Anime4kDarkenEffect)
        if (thin) add(Anime4kThinEffect)
    }

    companion object {
        val DEFAULT = SuperResolutionConfig()
    }
}

/** 4K/8K 视频硬性禁用超分（长边 ≥ 3840 或短边 ≥ 2160）。尺寸未知时不拦截。 */
fun isSuperResolutionBlocked(width: Int, height: Int): Boolean {
    if (width <= 0 || height <= 0) return false
    val longSide = maxOf(width, height)
    val shortSide = minOf(width, height)
    return longSide >= 3840 || shortSide >= 2160
}
