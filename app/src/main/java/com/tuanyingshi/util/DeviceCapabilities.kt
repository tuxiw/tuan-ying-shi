package com.tuanyingshi.util

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaDrm
import android.media.MediaFormat
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.view.Display
import com.tuanyingshi.BuildConfig
import java.util.UUID
import kotlin.math.roundToInt

/**
 * 设备能力探测：给「设置 → 设备信息」页展示本机硬件/解码支持情况。
 *
 * 探测全部在本机同步完成，不联网、不上传。所有能力都做异常兜底：
 * 不同 ROM 的 MediaCodecList / Display.hdrCapabilities 可能故意隐藏或抛异常，
 * 探测失败一律返回「不支持 / 未知」，保证页面不会因为某台设备的怪异实现而崩溃。
 */
object DeviceCapabilities {

    /** 一行「名称 → 值」的基础信息。 */
    data class InfoRow(val label: String, val value: String)

    /** 一项能力支持情况。 */
    data class Capability(
        val name: String,
        val supported: Boolean,
        /** 补充信息，如具体支持的 profile / 解码器数量。 */
        val detail: String = "",
        /** 格式科普说明（HDR 卡片用），为空则不显示。 */
        val description: String = "",
    )

    data class Report(
        val basics: List<InfoRow>,
        val display: List<InfoRow>,
        val hdr: List<Capability>,
        val videoCodecs: List<Capability>,
        val audioCodecs: List<Capability>,
        val drm: List<InfoRow>,
    )

    /** 探测目标 mime：名称友好展示 + 可能的多个 mime 别名。 */
    private data class CodecTarget(val name: String, val mimes: List<String>)

    private val VIDEO_TARGETS = listOf(
        CodecTarget("H.264 / AVC", listOf(MediaFormat.MIMETYPE_VIDEO_AVC)),
        CodecTarget("H.265 / HEVC", listOf(MediaFormat.MIMETYPE_VIDEO_HEVC)),
        CodecTarget("VP9", listOf(MediaFormat.MIMETYPE_VIDEO_VP9)),
        CodecTarget("AV1", listOf("video/av01")),
        CodecTarget("杜比视界 Dolby Vision", listOf("video/dolby-vision")),
        CodecTarget("MPEG-4 Visual", listOf(MediaFormat.MIMETYPE_VIDEO_MPEG4)),
    )

    private val AUDIO_TARGETS = listOf(
        CodecTarget("AAC", listOf(MediaFormat.MIMETYPE_AUDIO_AAC)),
        CodecTarget("FLAC 无损", listOf(MediaFormat.MIMETYPE_AUDIO_FLAC, "audio/x-flac")),
        CodecTarget("MP3", listOf(MediaFormat.MIMETYPE_AUDIO_MPEG)),
        CodecTarget("Opus", listOf(MediaFormat.MIMETYPE_AUDIO_OPUS)),
        CodecTarget("Vorbis", listOf(MediaFormat.MIMETYPE_AUDIO_VORBIS)),
        CodecTarget("杜比 AC-3", listOf("audio/ac3")),
        CodecTarget("杜比 E-AC-3 / Atmos", listOf("audio/eac3", "audio/eac3-joc")),
        CodecTarget("DTS", listOf("audio/dts", "audio/x-ima")),
    )

    /** 一次性采集全部信息，供页面进入时调用（IO 很轻，几毫秒级）。 */
    fun collect(context: Context): Report {
        val decoders = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { !it.isEncoder }
        }.getOrDefault(emptyList())

        val hdrTypes = displayHdrTypes(context)

        return Report(
            basics = basicInfo(context),
            display = displayInfo(context),
            hdr = hdrCapabilities(hdrTypes, decoders),
            videoCodecs = videoCodecs(decoders),
            audioCodecs = audioCodecs(decoders),
            drm = drmInfo(context),
        )
    }

    private fun basicInfo(context: Context): List<InfoRow> = buildList {
        add(InfoRow("设备名称", DeviceInfo.deviceName()))
        add(InfoRow("厂商", Build.MANUFACTURER.ifBlank { "未知" }))
        add(InfoRow("型号", Build.MODEL.ifBlank { "未知" }))
        add(InfoRow("系统版本", DeviceInfo.systemVersion()))
        add(InfoRow("API 等级", Build.VERSION.SDK_INT.toString()))
        add(InfoRow("Android 版本号", Build.VERSION.INCREMENTAL.ifBlank { "未知" }))
        add(InfoRow("CPU 架构", Build.SUPPORTED_ABIS.joinToString("、").ifBlank { "未知" }))
        add(InfoRow("App 版本", DeviceInfo.appVersion()))
        add(InfoRow("安装包签名版本", "${BuildConfig.VERSION_CODE}"))
        add(InfoRow("设备标识", DeviceInfo.deviceId()))
    }

    private fun displayInfo(context: Context): List<InfoRow> = buildList {
        val wm = context.resources.displayMetrics
        val width = (wm.widthPixels / wm.density).roundToInt()
        val height = (wm.heightPixels / wm.density).roundToInt()
        add(InfoRow("屏幕分辨率", "${wm.widthPixels} × ${wm.heightPixels} px"))
        add(InfoRow("屏幕尺寸", "$width × $height dp"))
        add(InfoRow("像素密度", "${wm.densityDpi} dpi (${wm.density}x)"))
        val refresh = runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val rate = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 0f
            if (rate > 0f) String.format("%.1f Hz", rate) else "未知"
        }.getOrDefault("未知")
        add(InfoRow("刷新率", refresh))
        val mem = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            val info = android.app.ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
            "${info.totalMem / (1024L * 1024L)} MB"
        }.getOrDefault("未知")
        add(InfoRow("运行内存", mem))
        val storage = runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            "${stat.blockSizeLong * stat.blockCountLong / (1024L * 1024L * 1024L)} GB"
        }.getOrDefault("未知")
        add(InfoRow("内部存储总量", storage))
    }

    /** 读取屏幕 HDR 能力（API 23+），返回系统定义的 HDR_TYPE_* 常量集合。 */
    private fun displayHdrTypes(context: Context): Set<Int> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return emptySet()
        return runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val caps = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.hdrCapabilities
            caps?.supportedHdrTypes?.toSet() ?: emptySet()
        }.getOrDefault(emptySet())
    }

    /** Display.HdrCapabilities.HDR_TYPE_HDR_VIVID（API 31+）。用字面量避免低版本编译限制。 */
    private const val HDR_TYPE_HDR_VIVID = 8

    /**
     * HDR / 杜比：屏幕 HDR 类型 + 视频解码器支持的 HDR profile 两条线取并集。
     * 屏幕支持但解码器不支持（或反之）都算「部分支持」，detail 里分别说明。
     * description 为该格式的科普说明，展示在「HDR 支持情况」卡片中。
     */
    private fun hdrCapabilities(
        hdrTypes: Set<Int>,
        decoders: List<MediaCodecInfo>,
    ): List<Capability> {
        val decoderProfiles = hevcProfiles(decoders)
        val hevcMain10 = decoderProfiles.any {
            it == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                it == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                it == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus
        }
        val hevcHdr10 = decoderProfiles.any {
            it == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                it == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus
        }
        val hevcHdr10Plus = decoderProfiles.any {
            it == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus
        }
        val hasDvDecoder = decoders.any { supportsMime(it, "video/dolby-vision") }
        val hdrVividOnDisplay = HDR_TYPE_HDR_VIVID in hdrTypes

        fun detail(displaySupported: Boolean, decoderSupported: Boolean): String = when {
            displaySupported && decoderSupported -> "屏幕与解码器均支持"
            displaySupported -> "屏幕支持，解码器未声明对应 profile"
            decoderSupported -> "解码器支持，屏幕未声明 HDR 能力"
            else -> "未检测到支持"
        }

        return listOf(
            Capability(
                name = "SDR",
                supported = true,
                detail = "无需 HDR 硬件",
                description = "传统标准动态范围，8bit 存储，最常见的基础格式。",
            ),
            Capability(
                name = "HDR10",
                supported = Display.HdrCapabilities.HDR_TYPE_HDR10 in hdrTypes || hevcHdr10 || hevcMain10,
                detail = detail(Display.HdrCapabilities.HDR_TYPE_HDR10 in hdrTypes, hevcHdr10 || hevcMain10),
                description = "静态元数据，兼容性最好，几乎所有 HDR 设备都支持。",
            ),
            Capability(
                name = "HDR10+",
                supported = Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS in hdrTypes || hevcHdr10Plus,
                detail = detail(Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS in hdrTypes, hevcHdr10Plus),
                description = "动态元数据，逐场景甚至逐帧调整，三星主导。",
            ),
            Capability(
                name = "杜比视界 Dolby Vision",
                supported = Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION in hdrTypes || hasDvDecoder,
                detail = detail(Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION in hdrTypes, hasDvDecoder),
                description = "动态元数据，支持 12bit 色深，画质上限最高。",
            ),
            Capability(
                name = "HLG",
                supported = Display.HdrCapabilities.HDR_TYPE_HLG in hdrTypes,
                detail = if (Display.HdrCapabilities.HDR_TYPE_HLG in hdrTypes) "屏幕支持" else "未检测到支持",
                description = "无元数据、低延迟，专为广电直播设计。",
            ),
            Capability(
                name = "HDR Vivid",
                supported = hdrVividOnDisplay,
                detail = if (hdrVividOnDisplay) "屏幕支持" else "未检测到支持",
                description = "国产动态标准，适配国内生态。",
            ),
        )
    }

    private fun videoCodecs(decoders: List<MediaCodecInfo>): List<Capability> =
        VIDEO_TARGETS.map { target ->
            val matched = decoders.filter { codec -> target.mimes.any { supportsMime(codec, it) } }
            Capability(
                name = target.name,
                supported = matched.isNotEmpty(),
                detail = if (matched.isEmpty()) {
                    ""
                } else {
                    val profiles = if (target.mimes.contains(MediaFormat.MIMETYPE_VIDEO_HEVC)) {
                        hevcProfileNames(matched)
                    } else {
                        ""
                    }
                    buildList {
                        add("${matched.size} 个解码器")
                        if (profiles.isNotBlank()) add(profiles)
                    }.joinToString(" · ")
                },
            )
        }

    private fun audioCodecs(decoders: List<MediaCodecInfo>): List<Capability> =
        AUDIO_TARGETS.map { target ->
            val matched = decoders.filter { codec -> target.mimes.any { supportsMime(codec, it) } }
            Capability(
                name = target.name,
                supported = matched.isNotEmpty(),
                detail = if (matched.isEmpty()) "" else "${matched.size} 个解码器",
            )
        }

    private fun drmInfo(context: Context): List<InfoRow> = buildList {
        val widevine = UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")
        val supported = runCatching { MediaDrm.isCryptoSchemeSupported(widevine) }.getOrDefault(false)
        if (!supported) {
            add(InfoRow("Widevine", "不支持"))
            return@buildList
        }
        val drm = runCatching { MediaDrm(widevine) }.getOrNull()
        if (drm == null) {
            add(InfoRow("Widevine", "不支持"))
            return@buildList
        }
        try {
            fun prop(key: String): String = runCatching { drm.getPropertyString(key) }
                .getOrDefault("未知")
            // Widevine 的安全等级通过约定键 "securityLevel" 读取（MediaDrm 没有对应常量）
            val level = prop("securityLevel")
            add(InfoRow("Widevine 等级", level.ifBlank { "未知" }))
            add(InfoRow("DRM 厂商", prop(MediaDrm.PROPERTY_VENDOR)))
            add(InfoRow("DRM 版本", prop(MediaDrm.PROPERTY_VERSION)))
            add(
                InfoRow(
                    "安全级别说明",
                    when (level.trim().uppercase()) {
                        "L1" -> "L1：硬件级，可播放最高清晰度受保护内容"
                        "L2" -> "L2：硬件 + 软件混合"
                        "L3" -> "L3：软件级，部分高清内容受限"
                        else -> "未识别的安全级别"
                    },
                ),
            )
        } finally {
            runCatching { drm.release() }
        }
    }

    /** 判断解码器是否声明支持某个 mime（supportsFormat 在个别 ROM 上会抛异常，统一兜底）。 */
    private fun supportsMime(codec: MediaCodecInfo, mime: String): Boolean {
        val codecMimes = runCatching { codec.supportedTypes }.getOrDefault(emptyArray())
        if (codecMimes.none { it.equals(mime, ignoreCase = true) }) return false
        return runCatching {
            val format = if (mime.startsWith("video/")) {
                MediaFormat.createVideoFormat(mime, 1920, 1080)
            } else {
                MediaFormat.createAudioFormat(mime, 44100, 2)
            }
            codec.getCapabilitiesForType(mime).isFormatSupported(format)
        }.getOrDefault(true)
    }

    private fun hevcProfiles(decoders: List<MediaCodecInfo>): List<Int> = buildList {
        decoders.forEach { codec ->
            if (!supportsMime(codec, MediaFormat.MIMETYPE_VIDEO_HEVC)) return@forEach
            runCatching {
                codec.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_HEVC).profileLevels
                    .map { it.profile }
            }.getOrDefault(emptyList()).let { addAll(it) }
        }
    }.distinct()

    private fun hevcProfileNames(decoders: List<MediaCodecInfo>): String {
        val names = hevcProfiles(decoders).mapNotNull { profile ->
            when (profile) {
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain -> "Main"
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 -> "Main10"
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 -> "Main10 HDR10"
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus -> "Main10 HDR10+"
                else -> null
            }
        }.distinct()
        return names.joinToString("、")
    }
}
