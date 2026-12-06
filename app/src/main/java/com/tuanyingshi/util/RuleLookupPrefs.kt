package com.tuanyingshi.util

import com.tuanyingshi.TuanyingApp
import com.tuanyingshi.util.source_rule.SourceCandidateProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * v1.0.2：控制「使用 API 资源时，是否允许自动查找 XPATH/CSS 规则源」。
 *
 * 默认关闭 —— 用户选中 API 资源且没有主动点击「换源」按钮时，
 * 播放失败 / 自动换源 / 进播放页定位初始集这些「自动触发」的场景，
 * 都不会去并发扫描全部 XPATH/CSS 规则源；用户点「换源」、面板内「重新查询 / 刷新」
 * 属于手动触发，永远放行，不受本开关影响。
 */
object RuleLookupPrefs {
    private const val KEY_ENABLED = "general_api_auto_lookup_rules"

    private val prefs = TuanyingApp.getInstance().preferences
    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun isEnabled(): Boolean = _enabled.value

    fun setEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        _enabled.value = value
        SourceCandidateProvider.invalidateAll()
    }

    /**
     * 自动触发的候选源构建是否允许扫描规则源。
     * 口径与「数据源管理」页一致：API 资源 = 非 Rule 类型 或 弹弹play 聚合虚拟源。
     */
    fun allowAutoRuleLookup(): Boolean {
        if (_enabled.value) return true
        val current = SourceHolder.getResourceSource(SourceHolder.currentSourceId)
        val isApiSource = current?.let { it.type != SourceMode.Rule || it.aggregateCss }
            ?: (SourceHolder.currentSourceMode != SourceMode.Rule)
        return !isApiSource
    }
}
