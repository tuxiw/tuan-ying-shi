/*
 * 通用 Anime4K CNN 特效引擎（Media3 GL 管线）。
 *
 * 直接读取官方 Anime4K v3.2 / v4.0 的 mpv glsl 着色器，按 //!DESC 拆 pass，
 * 按 //!BIND / //!SAVE 指令动态分配中间纹理与采样宏，因此可统一支持
 * Restore / Restore Soft / Upscale / Upscale Denoise 的 S / M / L 全部变体
 * （L 档为双分支 *_tf + *_tf1 结构，固定的 7-pass 模板无法覆盖）。
 *
 * 所有卷积 pass 输出保持输入尺寸，仅最后一个 depth-to-space pass 输出 2x；
 * 与 animeko 的 exo-effects 模板方案相比无需为每种变体维护独立模板。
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

/** 按着色器文件名与是否 2x 放大创建对应的 [GlEffect]。 */
internal fun anime4kCnnEffect(
    asset: String,
    upscale: Boolean,
): GlEffect = object : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        Anime4kCnnShaderProgram(context, asset, upscale)
}

private data class Anime4kPass(
    val binds: List<String>,
    val save: String,
    val body: String,
)

private class Anime4kCnnShaderProgram(
    context: Context,
    private val asset: String,
    private val upscale: Boolean,
) : BaseGlShaderProgram(
    /* useHighPrecisionColorComponents = */ true,
    /* texturePoolCapacity = */ 1,
) {
    private val profileName = asset.removeSuffix(".glsl")
    private val passes = parseAnime4kPasses(context, asset)
    // 所有 //!SAVE 纹理按名字分配，L 档的双分支 *_tf1 也自然覆盖。
    private val savedNames: List<String> = passes.map { it.save }.distinct()
    private val savedIndex: Map<String, Int> = savedNames.mapIndexed { index, name -> name to index }.toMap()
    private val programs: List<GlProgram> = passes.mapIndexed { index, pass ->
        createAnime4kProgram(renderPassFragmentShader(pass), "$profileName pass ${index + 1}")
    }
    private val intermediateTextures = IntArray(savedNames.size)
    private val intermediateFramebuffers = IntArray(savedNames.size)
    private var width = 0
    private var height = 0

    init {
        require(passes.isNotEmpty()) { "$profileName contains no //!DESC passes" }
        require(savedNames.isNotEmpty()) { "$profileName contains no //!SAVE textures" }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        if (width != inputWidth || height != inputHeight || intermediateTextures[0] == 0) {
            try {
                deleteIntermediateBuffers()
                width = inputWidth
                height = inputHeight
                for (index in intermediateTextures.indices) {
                    intermediateTextures[index] = GlUtil.createTexture(
                        inputWidth,
                        inputHeight,
                        /* useHighPrecisionColorComponents = */ true,
                    )
                    intermediateFramebuffers[index] = GlUtil.createFboForTexture(intermediateTextures[index])
                }
                val texelSize = floatArrayOf(1f / inputWidth, 1f / inputHeight)
                val inputSize = floatArrayOf(inputWidth.toFloat(), inputHeight.toFloat())
                programs.forEach { program ->
                    program.setFloatsUniform("uTexelSize", texelSize)
                    program.setFloatsUniform("uInputSize", inputSize)
                }
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException("Could not configure $profileName", e)
            }
        }
        return if (upscale) Size(inputWidth * 2, inputHeight * 2) else Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val outputFramebuffer = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, outputFramebuffer, 0)
        try {
            passes.forEachIndexed { passIndex, pass ->
                val isFinalPass = passIndex == passes.lastIndex
                val framebuffer = if (isFinalPass) {
                    outputFramebuffer[0]
                } else {
                    intermediateFramebuffers[savedIndex.getValue(pass.save)]
                }
                val outputWidth = if (isFinalPass && upscale) width * 2 else width
                val outputHeight = if (isFinalPass && upscale) height * 2 else height
                GlUtil.focusFramebufferUsingCurrentContext(framebuffer, outputWidth, outputHeight)

                val program = programs[passIndex]
                program.use()
                pass.binds.forEachIndexed { unitIndex, name ->
                    val texture = if (name == "MAIN") inputTexId else intermediateTextures[savedIndex.getValue(name)]
                    program.setSamplerTexIdUniform("uTex$unitIndex", texture, unitIndex)
                }
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, /* first = */ 0, /* count = */ 4)
                GlUtil.checkGlError()
            }
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        try {
            deleteIntermediateBuffers()
            programs.forEach(GlProgram::delete)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException("Could not release $profileName", e)
        }
        super.release()
    }

    private fun deleteIntermediateBuffers() {
        for (index in intermediateTextures.indices) {
            if (intermediateFramebuffers[index] != 0) {
                GlUtil.deleteFbo(intermediateFramebuffers[index])
                intermediateFramebuffers[index] = 0
            }
            if (intermediateTextures[index] != 0) {
                GlUtil.deleteTexture(intermediateTextures[index])
                intermediateTextures[index] = 0
            }
        }
    }
}

private fun parseAnime4kPasses(context: Context, asset: String): List<Anime4kPass> =
    VideoEnhancementShaderProvider.getShaderSource(context, asset)
        .split(Regex("(?m)^//!DESC "))
        .drop(1)
        .map { section ->
            val binds = mutableListOf<String>()
            var save = ""
            val body = StringBuilder()
            section.lineSequence().forEach { line ->
                when {
                    line.startsWith("//!BIND ") -> binds += line.removePrefix("//!BIND ").trim()
                    line.startsWith("//!SAVE ") -> save = line.removePrefix("//!SAVE ").trim()
                    line.startsWith("//!") -> Unit
                    else -> body.append(line).append('\n')
                }
            }
            Anime4kPass(binds = binds, save = save, body = body.toString())
        }

/** 把 depth-to-space 中的动态 vec4 下标访问改写为 GLSL ES 1.00 安全的分支取值。 */
private fun sanitizeDynamicComponentAccess(body: String): String =
    Regex("""(\w+_tex\([^\[\]]+\))\[([^\[\]]+)\]""").replace(body) { match ->
        "anime4kComponentOf(${match.groupValues[1]}, ${match.groupValues[2]})"
    }

private fun renderPassFragmentShader(pass: Anime4kPass): String = buildString {
    append("#version 100\n")
    append("precision highp float;\n")
    append("varying vec2 vTexSamplingCoord;\n")
    append("uniform vec2 uInputSize;\n")
    append("uniform vec2 uTexelSize;\n")
    pass.binds.forEachIndexed { index, _ -> append("uniform sampler2D uTex$index;\n") }
    pass.binds.forEachIndexed { index, name ->
        val sampler = "uTex$index"
        append("#define ${name}_pos vTexSamplingCoord\n")
        append("#define ${name}_size uInputSize\n")
        append("#define ${name}_pt uTexelSize\n")
        append("#define ${name}_tex(position) texture2D($sampler, position)\n")
        append("#define ${name}_texOff(offset) texture2D($sampler, vTexSamplingCoord + (offset) * uTexelSize)\n")
    }
    append("float anime4kComponentOf(vec4 v, int i) {\n")
    append("  if (i == 0) return v.r;\n")
    append("  if (i == 1) return v.g;\n")
    append("  if (i == 2) return v.b;\n")
    append("  return v.a;\n")
    append("}\n")
    append(sanitizeDynamicComponentAccess(pass.body))
    append("\nvoid main() {\n  gl_FragColor = hook();\n}\n")
}

@Throws(GlUtil.GlException::class)
private fun createAnime4kProgram(fragmentShader: String, passName: String): GlProgram = try {
    GlProgram(VERTEX_SHADER, fragmentShader).also { program ->
        program.setBufferAttribute(
            "aFramePosition",
            GlUtil.getNormalizedCoordinateBounds(),
            GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
        )
    }
} catch (e: GlUtil.GlException) {
    throw VideoFrameProcessingException("Could not compile $passName", e)
}

private const val VERTEX_SHADER = """
#version 100
precision highp float;
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() {
  vTexSamplingCoord = (aFramePosition.xy + 1.0) * 0.5;
  gl_Position = aFramePosition;
}
"""
