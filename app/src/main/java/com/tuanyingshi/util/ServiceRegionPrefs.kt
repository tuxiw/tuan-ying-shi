package com.tuanyingshi.util

import com.tuanyingshi.TuanyingApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 服务区域偏好。
 *
 * 当前仅作为设置项保存用户选择（自动 / 中国大陆 / 海外地区 / 全球加速），
 * 暂不接入网络行为；后续区域线路策略可读取 [region] 或 [regionFlow] 实现。
 *
 * 与 [ProxyHolder] / [AppHostsPrefs] 同址持久化于 `tuanying_prefs`，
 * key 使用 `service_region` 前缀，归入配置备份的「网络代理」分类。
 */
enum class ServiceRegion(val label: String, val description: String) {
    AUTO("自动", "由应用根据网络环境自动选择"),
    MAINLAND("中国大陆", "优先使用中国大陆线路"),
    OVERSEAS("海外地区", "优先使用海外线路"),
    GLOBAL_ACCELERATE("全球加速", "使用全球加速线路"),
}

object ServiceRegionPrefs {

    private const val KEY_REGION = "service_region"

    private val prefs = TuanyingApp.getInstance().preferences

    /** 当前选择的服务区域，默认自动。 */
    var region: ServiceRegion = load()
        private set

    private fun load(): ServiceRegion {
        val name = prefs.getString(KEY_REGION, ServiceRegion.AUTO.name) ?: ServiceRegion.AUTO.name
        return runCatching { ServiceRegion.valueOf(name) }.getOrDefault(ServiceRegion.AUTO)
    }

    fun setRegion(value: ServiceRegion) {
        prefs.edit().putString(KEY_REGION, value.name).apply()
        region = value
        _regionFlow.value = value
    }

    // ── 暴露给 Compose 的可观察流 ──

    private val _regionFlow = MutableStateFlow(region)
    val regionFlow = _regionFlow.asStateFlow()
}
