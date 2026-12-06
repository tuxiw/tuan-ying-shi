/*
 * 移植自 animeko (OpenAni)，原许可证为 GNU AGPLv3。
 * 原文件：app/shared/video-player/src/androidMain/kotlin/videoenhancement/DesktopStyleLanczosSharpEffect.kt
 *
 * 改动：包名调整；着色器目录常量改用本工程的 EXO_EFFECT_SHADER_DIRECTORY。
 */

@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.tuanyingshi.videoplayer.enhancement

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/**
 * A single-pass radial EWA approximation of mpv's `ewa_lanczossharp` presentation chain.
 *
 * It uses mpv's Jinc radius and sharp blur, sigmoid upscaling, and 0.7 anti-ringing while
 * avoiding a second full-size intermediate texture on mobile GPUs.
 *
 * 输出尺寸恒等于输入尺寸：画面缩放到视口交给播放器 View 层的 transform（videoScale / resizeMode）。
 * 早期版本曾在这里按 viewportSize 动态缩放，并在尺寸变化时于 [queueInputFrame] 里 release 纹理池
 * 重建——Media3 的 release 会连同下游仍在使用的纹理一起删除，seek / 切集 / 全屏切尺寸时帧管线
 * 被破坏，表现为「画面卡住但有声音」。改为恒定输出尺寸后无需 release，effect 对尺寸变化完全无副作用。
 */
internal class DesktopStyleLanczosSharpEffect : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        DesktopStyleLanczosSharpShaderProgram(context)
}

private class DesktopStyleLanczosSharpShaderProgram(
    context: Context,
) : BaseGlShaderProgram(
    /* useHighPrecisionColorComponents = */ true,
    /* texturePoolCapacity = */ 1,
) {
    val shaderSources = LanczosSharpShaderSources(context)

    private val program = try {
        GlProgram(shaderSources.vertexShader, shaderSources.fragmentShader).also {
            it.setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
            )
        }
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException("Could not compile desktop-style Lanczos sharp effect", e)
    }

    private var inputWidth = 0
    private var inputHeight = 0

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        this.inputWidth = inputWidth
        this.inputHeight = inputHeight
        // 恒定返回输入尺寸：BaseGlShaderProgram 自身会在输入尺寸变化时重新 configure，
        // 无需我们手动 release 纹理池（那会破坏下游管线）。视口缩放由 View 层 transform 处理。
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, /* texUnitIndex = */ 0)
            program.setFloatsUniform(
                "uInputSize",
                floatArrayOf(inputWidth.toFloat(), inputHeight.toFloat()),
            )
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, /* first = */ 0, /* count = */ 4)
            GlUtil.checkGlError()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        try {
            program.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException("Could not release desktop-style Lanczos sharp effect", e)
        }
        super.release()
    }
}


private class LanczosSharpShaderSources(context: Context) {
    val vertexShader = VideoEnhancementShaderProvider.getShaderSource(
        context,
        "$EXO_EFFECT_SHADER_DIRECTORY/ewa_lanczossharp.vert",
    )
    val fragmentShader = VideoEnhancementShaderProvider.getShaderSource(
        context,
        "$EXO_EFFECT_SHADER_DIRECTORY/ewa_lanczossharp.frag",
    )
}
