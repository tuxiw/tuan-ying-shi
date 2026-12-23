/*
 * Anime4K v3.2 线条处理滤镜（去模糊 / 线条加深 / 线条细化）的 Media3 单 pass 适配。
 *
 * mpv 版使用 //!SAVE + //!COMPONENTS 1 的多 pass 灰度中间纹理；Media3 的 GL 帧管线
 * 仅提供 RGBA 纹理池，因此这里以等价的 DoG / 亮度差 / 邻域梯度算法收敛为单 pass，
 * 与参考播放器的三个开关一一对应、叠加在超分放大链之后。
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

/** 去模糊：DoG 高斯差分锐化，让模糊画面更清晰。 */
internal object Anime4kDeblurEffect : Anime4kLineEffect(DEBLUR_BODY)

/** 线条加深：压暗低于邻域亮度的暗线，让线条更黑、更明显。 */
internal object Anime4kDarkenEffect : Anime4kLineEffect(DARKEN_BODY)

/** 线条细化：按局部亮度梯度提亮暗线边缘，让线条看起来更细。 */
internal object Anime4kThinEffect : Anime4kLineEffect(THIN_BODY)

private const val VERTEX_SHADER = """
#version 100
precision highp float;
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() {
  vTexSamplingCoord = aFramePosition.xy * 0.5 + 0.5;
  gl_Position = aFramePosition;
}
"""

private const val FRAGMENT_HEADER = """
#version 100
precision highp float;
varying vec2 vTexSamplingCoord;
uniform sampler2D uTexSampler;
uniform vec2 uTexelSize;
#define SAMPLE(offset) texture2D(uTexSampler, vTexSamplingCoord + (offset) * uTexelSize)
float anime4kLuma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }
"""

private const val DEBLUR_BODY = """
vec4 c = SAMPLE(vec2(0.0));
vec3 blur = (
  SAMPLE(vec2(-1.0, -1.0)).rgb + SAMPLE(vec2(0.0, -1.0)).rgb * 2.0 + SAMPLE(vec2(1.0, -1.0)).rgb +
  SAMPLE(vec2(-1.0, 0.0)).rgb * 2.0 + c.rgb * 4.0 + SAMPLE(vec2(1.0, 0.0)).rgb * 2.0 +
  SAMPLE(vec2(-1.0, 1.0)).rgb + SAMPLE(vec2(0.0, 1.0)).rgb * 2.0 + SAMPLE(vec2(1.0, 1.0)).rgb
) / 16.0;
vec3 sharpened = clamp(c.rgb + (c.rgb - blur) * 0.75, 0.0, 1.0);
void main() { gl_FragColor = vec4(sharpened, c.a); }
"""

private const val DARKEN_BODY = """
vec4 c = SAMPLE(vec2(0.0));
float y = anime4kLuma(c.rgb);
float mean = (
  anime4kLuma(SAMPLE(vec2(-1.0, 0.0)).rgb) + anime4kLuma(SAMPLE(vec2(1.0, 0.0)).rgb) +
  anime4kLuma(SAMPLE(vec2(0.0, -1.0)).rgb) + anime4kLuma(SAMPLE(vec2(0.0, 1.0)).rgb)
) * 0.25;
float amount = clamp((mean - y) * 1.8, 0.0, 0.4);
void main() { gl_FragColor = vec4(max(c.rgb - vec3(amount), 0.0), c.a); }
"""

private const val THIN_BODY = """
vec4 c = SAMPLE(vec2(0.0));
float y = anime4kLuma(c.rgb);
float neighborMax = max(
  max(anime4kLuma(SAMPLE(vec2(-1.0, 0.0)).rgb), anime4kLuma(SAMPLE(vec2(1.0, 0.0)).rgb)),
  max(anime4kLuma(SAMPLE(vec2(0.0, -1.0)).rgb), anime4kLuma(SAMPLE(vec2(0.0, 1.0)).rgb))
);
float lift = clamp((neighborMax - y) * 0.35, 0.0, 0.18);
void main() { gl_FragColor = vec4(min(c.rgb + vec3(lift), 1.0), c.a); }
"""

internal open class Anime4kLineEffect(private val body: String) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        LineShaderProgram(FRAGMENT_HEADER + body)
}

private class LineShaderProgram(fragmentShader: String) : BaseGlShaderProgram(
    /* useHighPrecisionColorComponents = */ true,
    /* texturePoolCapacity = */ 1,
) {
    private val program = try {
        GlProgram(VERTEX_SHADER, fragmentShader).also {
            it.setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
            )
        }
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException("Could not compile Anime4K line filter", e)
    }

    private var width = 0
    private var height = 0

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        if (width != inputWidth || height != inputHeight) {
            width = inputWidth
            height = inputHeight
            program.setFloatsUniform("uTexelSize", floatArrayOf(1f / inputWidth, 1f / inputHeight))
        }
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, /* texUnitIndex = */ 0)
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
            throw VideoFrameProcessingException("Could not release Anime4K line filter", e)
        }
        super.release()
    }
}
