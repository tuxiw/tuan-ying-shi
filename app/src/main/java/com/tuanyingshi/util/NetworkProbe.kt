package com.tuanyingshi.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * 网络连通性探测：以 Google 标准探针 `http://www.gstatic.com/generate_204` 判断链路可达性。
 *
 * 该端点成功时返回 **HTTP 204 No Content**（无响应体），是 Android / Chrome 系统默认的
 * 联网检测方式。在国内直连通常不可达、海外可达，因此它同时可用于：
 *  - 代理页「测试连通性」：验证当前代理配置是否真的能出海（httpCode == 204）；
 *  - 服务区域「自动」：探测本地网络环境，204 → 海外地区，失败 → 中国大陆。
 *
 * 判定严格：**只有 HTTP 204 才算连通**。http 明文在部分网络下会被劫持重定向到 200 页面，
 * 因此关闭重定向、并要求状态码精确等于 204，避免误判。
 *
 * 注意：`gstatic` 在中国大陆并非完全不可达（部分 ISP / 移动网络仍可能返回 204），
 * 因此服务区域「自动」的位置判断改用 [REGION_PROBE_URL]（`www.google.com`）——
 * 该域名在大陆被完全屏蔽，拿到 204 才能确认出口在海外。
 *
 * 探测请求刻意走**独立 OkHttpClient 且不使用 applyProxy()**：
 *  - 不挂 AppHosts DNS 覆盖（否则自定义 Hosts 会污染探针域名）；
 *  - 代理按调用方显式传入的配置设置（代理页可测「尚未保存」的填写值）。
 */
object NetworkProbe {

    /** 连通性探针端点（Google 标准 generate_204），用于代理页验证链路是否可出海。 */
    const val PROBE_URL = "http://www.gstatic.com/generate_204"

    /**
     * 网络位置判定探针：`www.google.com` 在中国大陆被完全屏蔽，
     * 直连若能拿到 HTTP 204 才可确认出口在海外，比 gstatic 可靠。
     */
    const val REGION_PROBE_URL = "https://www.google.com/generate_204"

    /** 短超时：避免不可达时长时间卡住。 */
    private const val TIMEOUT_SECONDS = 5L

    /** 一次探测的结果。 */
    data class Result(
        /** 是否连通（严格：HTTP 204）。 */
        val reachable: Boolean,
        /** 实际 HTTP 状态码；网络异常时为 0。 */
        val httpCode: Int,
        /** 探测耗时毫秒；异常时为 -1。 */
        val latencyMs: Long,
        /** 面向用户的中文说明。 */
        val message: String,
    )

    /**
     * 按给定的「代理配置快照」探测连通性。
     *
     * 注意这里接收的是配置值而非直接读 ProxyHolder，这样代理页可以测试**尚未保存**的
     * 填写内容（host/port/协议/鉴权），不必先保存生效。
     *
     * @param mode 代理模式
     * @param type 协议类型（仅 CUSTOM 用）
     * @param host 代理主机（仅 CUSTOM 用）
     * @param port 代理端口（仅 CUSTOM 用）
     * @param username 代理账号（仅 CUSTOM 用）
     * @param password 代理密码（仅 CUSTOM 用）
     */
    suspend fun test(
        mode: ProxyMode,
        type: ProxyType = ProxyType.HTTP,
        host: String = "",
        port: Int = 0,
        username: String = "",
        password: String = "",
        url: String = PROBE_URL,
    ): Result = withContext(Dispatchers.IO) {
        val client = OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(false) // 严格判定：不被劫持的重定向误导为「有响应」
            .apply {
                when (mode) {
                    ProxyMode.NONE -> proxy(Proxy.NO_PROXY) // 强制直连
                    ProxyMode.SYSTEM -> Unit // OkHttp 默认即系统 ProxySelector
                    ProxyMode.CUSTOM -> {
                        if (host.isBlank() || port !in 1..65535) {
                            return@withContext Result(
                                reachable = false,
                                httpCode = 0,
                                latencyMs = -1,
                                message = "代理配置无效：请填写主机与有效端口（1-65535）",
                            )
                        }
                        val proxyType = when (type) {
                            ProxyType.HTTP -> Proxy.Type.HTTP
                            ProxyType.SOCKS -> Proxy.Type.SOCKS
                        }
                        proxy(Proxy(proxyType, InetSocketAddress(host.trim(), port)))
                        if (username.isNotBlank() && password.isNotBlank()) {
                            proxyAuthenticator(basicProxyAuth(username.trim(), password))
                        }
                    }
                }
            }
            .build()

        val start = System.currentTimeMillis()
        try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "TuanyingApp/NetworkProbe")
                .build()
            client.newCall(request).execute().use { response: Response ->
                val code = response.code
                val cost = System.currentTimeMillis() - start
                val ok = code == 204
                Result(
                    reachable = ok,
                    httpCode = code,
                    latencyMs = cost,
                    message = if (ok) {
                        "连接正常（HTTP 204，耗时 ${cost}ms）"
                    } else {
                        "连接异常：HTTP $code（期望 204，耗时 ${cost}ms）"
                    },
                )
            }
        } catch (e: Exception) {
            val cost = System.currentTimeMillis() - start
            Result(
                reachable = false,
                httpCode = 0,
                latencyMs = cost,
                message = "连接失败：${e.message ?: e::class.java.simpleName}（耗时 ${cost}ms）",
            )
        } finally {
            // 独立客户端用完即关，避免线程池/连接池泄漏
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    /** 便捷重载：直接用 ProxyHolder 当前已生效的配置探测。 */
    suspend fun testCurrent(): Result = test(
        mode = ProxyHolder.mode,
        type = ProxyHolder.type,
        host = ProxyHolder.host,
        port = ProxyHolder.port,
        username = ProxyHolder.username,
        password = ProxyHolder.password,
    )

    /**
     * 强制直连探测网络位置：忽略 App 内代理设置（[ProxyHolder] 的 SYSTEM / CUSTOM 都不生效），
     * 用 [REGION_PROBE_URL] 判断当前网络的**物理位置**。
     *
     * 供服务区域「自动」使用：直连能拿到 204 → 海外网络（OVERSEAS），
     * 拿不到 → 中国大陆网络（MAINLAND）。用 www.google.com 而非 gstatic，
     * 因为后者在大陆部分网络下也可达，会造成「人在大陆却显示海外」的误判。
     */
    suspend fun testDirect(): Result = test(mode = ProxyMode.NONE, url = REGION_PROBE_URL)

    /** 代理 407 时附加 HTTP Basic 凭据，仅回应对代理的鉴权挑战。 */
    private fun basicProxyAuth(user: String, pass: String): Authenticator {
        val credential = Credentials.basic(user, pass)
        return Authenticator { _: Route?, response: Response ->
            if (response.code == 407) {
                response.request.newBuilder()
                    .header("Proxy-Authorization", credential)
                    .build()
            } else {
                null
            }
        }
    }
}
