package io.github.touhougo.chogumi.core.netroute

import io.github.touhougo.chogumi.core.model.WebSessionStatus
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkDiagnosisTest {

    private fun allOkResults(): Map<CheckSite, SiteProbeResult> = mapOf(
        CheckSite.WEB to SiteProbeResult.Ok(200, 118),
        CheckSite.API to SiteProbeResult.Ok(200, 142),
        CheckSite.NEXT to SiteProbeResult.Ok(200, 165),
        CheckSite.IMAGES to SiteProbeResult.Ok(200, 76),
    )

    private val authValidFull = AuthCheckResult.LoggedIn(
        token = TokenCheckStatus.Valid(200, 120),
        webSession = WebSessionStatus.READY,
    )

    private val zhLabels = DiagnosticReportLabels(
        header = "Chogumi 连接诊断报告",
        versionLabel = "版本",
        timeLabel = "时间",
        routeLabel = "线路",
        verdictLabel = "诊断结论",
        sitesSectionHeader = "站点探测",
        authSectionHeader = "登录态（仅状态，不含凭据）",
        tokenLabel = "授权令牌",
        webSessionLabel = "网页会话",
        fieldSeparator = "：",
        routeName = { mode ->
            when (mode) {
                RouteMode.SYSTEM -> "系统网络"
                RouteMode.DIRECT -> "直连"
                RouteMode.PROXY -> "代理"
            }
        },
        verdictTitle = { diag ->
            when (diag.verdict) {
                DiagnosisVerdict.ALL_OK -> "服务与当前线路正常"
                DiagnosisVerdict.AUTH_EXPIRED -> "站点与线路正常，但登录凭据已失效"
                DiagnosisVerdict.AUTH_CHECK_FAILED -> "站点与线路正常，但登录态核对失败"
                DiagnosisVerdict.PARTIAL_SERVER_ERROR -> "Bangumi 部分服务异常"
                DiagnosisVerdict.SERVER_OUTAGE -> "Bangumi 服务端异常"
                DiagnosisVerdict.BLOCKED_OR_RATE_LIMITED -> "触发站点防护或限流"
                DiagnosisVerdict.NETWORK_BLOCKED -> "当前线路无法连上 bgm.tv"
            }
        },
        siteName = { site ->
            when (site) {
                CheckSite.WEB -> "网页"
                CheckSite.API -> "接口"
                CheckSite.NEXT -> "新接口"
                CheckSite.IMAGES -> "图片"
            }
        },
        siteOkStatus = "正常",
        siteServerErrorStatus = "服务端异常",
        siteBlockedStatus = "受限/限流",
        siteUntestedStatus = "未测",
        failureReasonName = { reason ->
            when (reason) {
                NetworkFailureReason.DNS_FAILED -> "DNS 失败"
                NetworkFailureReason.TLS_FAILED -> "TLS 握手失败"
                NetworkFailureReason.TIMEOUT -> "连接超时"
                NetworkFailureReason.PROXY_UNAVAILABLE -> "代理不可达"
                NetworkFailureReason.DIRECT_UNAVAILABLE -> "直连未就绪"
                NetworkFailureReason.CONNECTION_FAILED -> "连接失败"
            }
        },
        authTokenSummary = { auth ->
            when (auth) {
                AuthCheckResult.Guest -> "未登录（游客）"
                AuthCheckResult.StorageError -> "本机存储读取失败"
                is AuthCheckResult.LoggedIn -> when (val t = auth.token) {
                    TokenCheckStatus.LocalPresent -> "未核对"
                    is TokenCheckStatus.Valid -> "有效 (HTTP ${t.statusCode})"
                    is TokenCheckStatus.Expired -> "已失效 (HTTP ${t.statusCode})"
                    is TokenCheckStatus.Skipped -> "未核对（跳过）"
                    is TokenCheckStatus.Error -> "核对失败"
                }
            }
        },
        webSessionSummary = { auth ->
            when (auth) {
                AuthCheckResult.Guest -> "无"
                AuthCheckResult.StorageError -> "不可读"
                is AuthCheckResult.LoggedIn -> when (auth.webSession) {
                    WebSessionStatus.READY -> "本机已保存"
                    WebSessionStatus.ABSENT -> "未保存"
                    WebSessionStatus.UNREADABLE -> "密钥失效"
                }
            }
        },
    )

    @Test
    fun `全站正常与有效登录态或游客态均判为 ALL_OK`() {
        for (auth in listOf(
            authValidFull,
            AuthCheckResult.LoggedIn(TokenCheckStatus.Valid(200, 90), WebSessionStatus.ABSENT),
            AuthCheckResult.LoggedIn(TokenCheckStatus.Valid(200, 90), WebSessionStatus.UNREADABLE),
            AuthCheckResult.Guest,
        )) {
            val diag = diagnoseNetwork(allOkResults(), RouteMode.SYSTEM, directSupported = true, auth = auth)
            assertEquals(DiagnosisVerdict.ALL_OK, diag.verdict)
            assertEquals(DiagnosisTone.OK, diag.tone)
            assertNull(diag.primaryAction)
        }
    }

    @Test
    fun `全站正常但 OAuth 401 判为 AUTH_EXPIRED`() {
        val expired = AuthCheckResult.LoggedIn(TokenCheckStatus.Expired(401, 110), WebSessionStatus.ABSENT)
        val diag = diagnoseNetwork(allOkResults(), RouteMode.SYSTEM, directSupported = true, auth = expired)

        assertEquals(DiagnosisVerdict.AUTH_EXPIRED, diag.verdict)
        assertEquals(DiagnosisTone.WARNING, diag.tone)
        assertEquals(listOf(401), diag.statusCodes)
        assertNull(diag.primaryAction)
    }

    @Test
    fun `全站正常但登录态核对异常或存储不可读判为 AUTH_CHECK_FAILED`() {
        val me503 = AuthCheckResult.LoggedIn(TokenCheckStatus.Error(statusCode = 503), WebSessionStatus.READY)
        val diagHttp = diagnoseNetwork(allOkResults(), RouteMode.SYSTEM, directSupported = true, auth = me503)
        assertEquals(DiagnosisVerdict.AUTH_CHECK_FAILED, diagHttp.verdict)
        assertEquals(DiagnosisTone.WARNING, diagHttp.tone)
        assertEquals(listOf(503), diagHttp.statusCodes)

        val diagStorage = diagnoseNetwork(allOkResults(), RouteMode.SYSTEM, directSupported = true, auth = AuthCheckResult.StorageError)
        assertEquals(DiagnosisVerdict.AUTH_CHECK_FAILED, diagStorage.verdict)
        assertEquals(DiagnosisTone.WARNING, diagStorage.tone)
    }

    @Test
    fun `多数站点 5xx_52x 判为 SERVER_OUTAGE 且去重保留站点顺序的状态码`() {
        val results = mapOf(
            CheckSite.WEB to SiteProbeResult.ServerError(502, 214),
            CheckSite.API to SiteProbeResult.ServerError(503, 198),
            CheckSite.NEXT to SiteProbeResult.ServerError(522, 3120),
            CheckSite.IMAGES to SiteProbeResult.Ok(200, 84),
        )
        val diag = diagnoseNetwork(
            results,
            RouteMode.SYSTEM,
            directSupported = true,
            auth = AuthCheckResult.LoggedIn(TokenCheckStatus.Skipped(results.getValue(CheckSite.API)), WebSessionStatus.READY),
        )

        assertEquals(DiagnosisVerdict.SERVER_OUTAGE, diag.verdict)
        assertEquals(DiagnosisTone.ERROR, diag.tone)
        assertEquals(listOf(CheckSite.WEB, CheckSite.API, CheckSite.NEXT), diag.affectedSites)
        assertEquals(listOf(502, 503, 522), diag.statusCodes)
        assertNull("服务端异常不应推荐打开直连", diag.primaryAction)
    }

    @Test
    fun `仅单个站点 5xx 判为 PARTIAL_SERVER_ERROR 并点名受影响站点`() {
        CheckSite.entries.forEach { failedSite ->
            val results = allOkResults() + (failedSite to SiteProbeResult.ServerError(502, 240))
            val diag = diagnoseNetwork(results, RouteMode.SYSTEM, directSupported = true, auth = authValidFull)

            assertEquals(DiagnosisVerdict.PARTIAL_SERVER_ERROR, diag.verdict)
            assertEquals(DiagnosisTone.WARNING, diag.tone)
            assertEquals(listOf(failedSite), diag.affectedSites)
            assertEquals(listOf(502), diag.statusCodes)
            assertNull(diag.primaryAction)
        }
    }

    @Test
    fun `存在 403 或 429 判为 BLOCKED_OR_RATE_LIMITED`() {
        val results = mapOf(
            CheckSite.WEB to SiteProbeResult.Blocked(403, 182),
            CheckSite.API to SiteProbeResult.Blocked(429, 164),
            CheckSite.NEXT to SiteProbeResult.Blocked(403, 195),
            CheckSite.IMAGES to SiteProbeResult.Ok(200, 91),
        )
        val diag = diagnoseNetwork(results, RouteMode.PROXY, directSupported = true, auth = AuthCheckResult.Guest)

        assertEquals(DiagnosisVerdict.BLOCKED_OR_RATE_LIMITED, diag.verdict)
        assertEquals(DiagnosisTone.WARNING, diag.tone)
        assertEquals(listOf(403, 429), diag.statusCodes)
        assertEquals(listOf(CheckSite.WEB, CheckSite.API, CheckSite.NEXT), diag.affectedSites)
        assertNull(diag.primaryAction)
    }

    @Test
    fun `网络受阻仅在系统网络且支持直连时推荐 ENABLE_DIRECT`() {
        val blocked = mapOf(
            CheckSite.WEB to SiteProbeResult.NetworkFailed(NetworkFailureReason.TLS_FAILED),
            CheckSite.API to SiteProbeResult.NetworkFailed(NetworkFailureReason.TLS_FAILED),
            CheckSite.NEXT to SiteProbeResult.NetworkFailed(NetworkFailureReason.TIMEOUT),
            CheckSite.IMAGES to SiteProbeResult.NetworkFailed(NetworkFailureReason.DNS_FAILED),
        )

        val systemSupported = diagnoseNetwork(blocked, RouteMode.SYSTEM, directSupported = true, auth = AuthCheckResult.Guest)
        assertEquals(DiagnosisVerdict.NETWORK_BLOCKED, systemSupported.verdict)
        assertEquals(DiagnosisTone.ERROR, systemSupported.tone)
        assertEquals(DiagnosisAction.ENABLE_DIRECT, systemSupported.primaryAction)
        assertEquals(
            listOf(NetworkFailureReason.TLS_FAILED, NetworkFailureReason.TIMEOUT, NetworkFailureReason.DNS_FAILED),
            systemSupported.failureReasons,
        )

        val systemUnsupported = diagnoseNetwork(blocked, RouteMode.SYSTEM, directSupported = false, auth = AuthCheckResult.Guest)
        assertEquals(DiagnosisVerdict.NETWORK_BLOCKED, systemUnsupported.verdict)
        assertNull("不支持直连的设备不得给打开直连按钮", systemUnsupported.primaryAction)

        val proxyRoute = diagnoseNetwork(blocked, RouteMode.PROXY, directSupported = true, auth = AuthCheckResult.Guest)
        assertEquals(DiagnosisVerdict.NETWORK_BLOCKED, proxyRoute.verdict)
        assertNull("代理模式下不给打开直连快捷按钮", proxyRoute.primaryAction)

        val directRoute = diagnoseNetwork(blocked, RouteMode.DIRECT, directSupported = true, auth = AuthCheckResult.Guest)
        assertEquals(DiagnosisVerdict.NETWORK_BLOCKED, directRoute.verdict)
        assertNull("已在直连模式下不给打开直连快捷按钮", directRoute.primaryAction)
    }

    @Test
    fun `混合失败场景严格按诊断优先级裁决`() {
        // 仅 1 个站点网络失败且其余正常 → NETWORK_BLOCKED
        val singleNetFail = allOkResults() + (CheckSite.IMAGES to SiteProbeResult.NetworkFailed(NetworkFailureReason.DNS_FAILED))
        assertEquals(
            DiagnosisVerdict.NETWORK_BLOCKED,
            diagnoseNetwork(singleNetFail, RouteMode.SYSTEM, directSupported = true, auth = authValidFull).verdict,
        )

        // 2 个网络失败 + 2 个服务端 502 → NETWORK_BLOCKED 优先
        val twoNetTwoServer = mapOf(
            CheckSite.WEB to SiteProbeResult.NetworkFailed(NetworkFailureReason.TIMEOUT),
            CheckSite.API to SiteProbeResult.NetworkFailed(NetworkFailureReason.TLS_FAILED),
            CheckSite.NEXT to SiteProbeResult.ServerError(502, 200),
            CheckSite.IMAGES to SiteProbeResult.ServerError(503, 180),
        )
        assertEquals(
            DiagnosisVerdict.NETWORK_BLOCKED,
            diagnoseNetwork(twoNetTwoServer, RouteMode.SYSTEM, directSupported = true, auth = AuthCheckResult.Guest).verdict,
        )

        // 1 个网络失败 + 2 个服务端 502 → SERVER_OUTAGE 优先
        val oneNetTwoServer = mapOf(
            CheckSite.WEB to SiteProbeResult.ServerError(502, 200),
            CheckSite.API to SiteProbeResult.ServerError(503, 180),
            CheckSite.NEXT to SiteProbeResult.NetworkFailed(NetworkFailureReason.TIMEOUT),
            CheckSite.IMAGES to SiteProbeResult.Ok(200, 70),
        )
        assertEquals(
            DiagnosisVerdict.SERVER_OUTAGE,
            diagnoseNetwork(oneNetTwoServer, RouteMode.SYSTEM, directSupported = true, auth = AuthCheckResult.Guest).verdict,
        )

        // 1 个服务端 502 + 1 个 429 限流 → BLOCKED_OR_RATE_LIMITED 优先于局部 5xx
        val oneServerOneBlocked = mapOf(
            CheckSite.WEB to SiteProbeResult.ServerError(502, 200),
            CheckSite.API to SiteProbeResult.Blocked(429, 150),
            CheckSite.NEXT to SiteProbeResult.Ok(200, 120),
            CheckSite.IMAGES to SiteProbeResult.Ok(200, 80),
        )
        assertEquals(
            DiagnosisVerdict.BLOCKED_OR_RATE_LIMITED,
            diagnoseNetwork(oneServerOneBlocked, RouteMode.SYSTEM, directSupported = true, auth = AuthCheckResult.Guest).verdict,
        )

        // 空结果不误判为正常
        assertEquals(
            DiagnosisVerdict.NETWORK_BLOCKED,
            diagnoseNetwork(emptyMap(), RouteMode.SYSTEM, directSupported = false, auth = AuthCheckResult.Guest).verdict,
        )
    }

    @Test
    fun `诊断报告格式确定且绝不泄露用户名_UID_令牌_Cookie_代理地址或路径`() {
        val secretUser = "secret_username_999"
        val secretUid = "8848123"
        val secretToken = "bgm_oauth_secret_token_xyz"
        val secretCookie = "chii_auth=super_secret_cookie"
        val secretProxyHost = "my-private-proxy.internal.example"
        val secretProxyPort = "17890"
        val secretPath = "/data/user/0/io.github.touhougo.chogumi"

        val results = mapOf(
            CheckSite.WEB to SiteProbeResult.ServerError(502, 214),
            CheckSite.API to SiteProbeResult.Blocked(429, 198),
            CheckSite.NEXT to SiteProbeResult.NetworkFailed(NetworkFailureReason.PROXY_UNAVAILABLE),
            CheckSite.IMAGES to SiteProbeResult.Ok(200, 84),
        )
        val auth = AuthCheckResult.LoggedIn(
            token = TokenCheckStatus.Skipped(results.getValue(CheckSite.API)),
            webSession = WebSessionStatus.READY,
        )
        val diagnosis = diagnoseNetwork(results, RouteMode.PROXY, directSupported = true, auth = auth)
        val fixedMillis = Instant.parse("2026-12-07T00:48:12Z").toEpochMilli()

        val report = formatDiagnosticReport(
            appVersion = "0.3.4 (304)\n",
            checkedAtMillis = fixedMillis,
            zone = ZoneId.of("Asia/Shanghai"),
            results = results,
            auth = auth,
            diagnosis = diagnosis,
            labels = zhLabels,
        )

        val expected = """
            Chogumi 连接诊断报告
            版本：0.3.4 (304)
            时间：2026-12-07 08:48:12
            线路：代理
            诊断结论：触发站点防护或限流

            站点探测：
            - 网页 (bgm.tv)：服务端异常 (HTTP 502, 214 ms)
            - 接口 (api.bgm.tv)：受限/限流 (HTTP 429, 198 ms)
            - 新接口 (next.bgm.tv)：代理不可达 (PROXY_UNAVAILABLE)
            - 图片 (lain.bgm.tv)：正常 (HTTP 200, 84 ms)

            登录态（仅状态，不含凭据）：
            - 授权令牌：未核对（跳过）
            - 网页会话：本机已保存
        """.trimIndent()
        assertEquals(expected, report)

        listOf(secretUser, secretUid, secretToken, secretCookie, secretProxyHost, secretProxyPort, secretPath).forEach { secret ->
            assertFalse("脱敏报告不得包含敏感字段：$secret", report.contains(secret))
        }
        assertFalse("脱敏报告不得包含代理端口形式", Regex("""\b\d{1,3}(?:\.\d{1,3}){3}:\d+\b""").containsMatchIn(report))
        assertTrue("英文标签可独立拼装", formatDiagnosticReport(
            appVersion = "0.3.4 (304)",
            checkedAtMillis = fixedMillis,
            zone = ZoneId.of("UTC"),
            results = allOkResults(),
            auth = AuthCheckResult.Guest,
            diagnosis = diagnoseNetwork(allOkResults(), RouteMode.SYSTEM, directSupported = false, auth = AuthCheckResult.Guest),
            labels = zhLabels.copy(
                header = "Chogumi Connection Diagnostics",
                versionLabel = "Version",
                timeLabel = "Time",
                routeLabel = "Route",
                verdictLabel = "Verdict",
                sitesSectionHeader = "Site probes",
                authSectionHeader = "Account status (status only, no credentials)",
                tokenLabel = "Access token",
                webSessionLabel = "Web session",
                fieldSeparator = ": ",
            ),
        ).contains("Time: 2026-12-07 00:48:12"))
    }
}
