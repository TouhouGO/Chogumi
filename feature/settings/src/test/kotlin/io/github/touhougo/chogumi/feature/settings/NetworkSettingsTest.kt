package io.github.touhougo.chogumi.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.model.WebSessionStatus
import io.github.touhougo.chogumi.core.netroute.AuthCheckResult
import io.github.touhougo.chogumi.core.netroute.CheckSite
import io.github.touhougo.chogumi.core.netroute.NetworkFailureReason
import io.github.touhougo.chogumi.core.netroute.ProxyServer
import io.github.touhougo.chogumi.core.netroute.ProxyType
import io.github.touhougo.chogumi.core.netroute.RouteMode
import io.github.touhougo.chogumi.core.netroute.SiteProbeResult
import io.github.touhougo.chogumi.core.netroute.TokenCheckStatus
import io.github.touhougo.chogumi.core.netroute.diagnoseNetwork
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 「网络」页：直连与代理开关交互、连接诊断四行分段结构、各结论态、打开直连入口、复制脱敏报告与窄屏排版。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-w411dp-h900dp")
class NetworkSettingsTest {

    @get:Rule
    val compose = createComposeRule()

    private val server = ProxyServer(ProxyType.SOCKS5, "127.0.0.1", 1080)
    private val draft = ProxyDraft(ProxyType.SOCKS5, "127.0.0.1", "1080")
    private val testZone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val testTimeMillis: Long = Instant.parse("2026-12-07T00:48:00Z").toEpochMilli()
    private val clipboard: ClipboardManager
        get() = ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java)

    private class RecordingActions : NetworkSettingsActions {
        val direct = mutableListOf<Boolean>()
        val proxy = mutableListOf<Boolean>()
        var connects = 0
        var checks = 0
        override fun onDirectChange(value: Boolean) {
            direct += value
        }
        override fun onProxyChange(value: Boolean) {
            proxy += value
        }
        override fun onProxyType(type: ProxyType) = Unit
        override fun onProxyHost(text: String) = Unit
        override fun onProxyPort(text: String) = Unit
        override fun onProxyConnect() {
            connects++
        }
        override fun localNetworkMissing() = false
        override fun onLocalNetworkDenied() = Unit
        override fun onCheck() {
            checks++
        }
    }

    private fun show(
        state: NetworkSettingsUiState,
        actions: NetworkSettingsActions = RecordingActions(),
        failures: FailureNotices = FailureNotices(),
    ) {
        compose.setContent {
            ChogumiTheme {
                NetworkSettingsContent(
                    state = state,
                    actions = actions,
                    failures = failures,
                    appVersion = "0.3.4 (304)",
                    zone = testZone,
                    onBack = {},
                    onConnect = actions::onProxyConnect,
                )
            }
        }
    }

    private fun completedOf(
        sites: Map<CheckSite, SiteProbeResult>,
        auth: AuthCheckResult,
        route: RouteMode = RouteMode.SYSTEM,
        directSupported: Boolean = true,
        roundId: Long = 1L,
        checkedAtMillis: Long = testTimeMillis,
    ): DiagnosticState.Completed = DiagnosticState.Completed(
        roundId = roundId,
        sites = sites,
        auth = auth,
        diagnosis = diagnoseNetwork(sites, route, directSupported, auth),
        checkedAtMillis = checkedAtMillis,
    )

    private fun allOkSites() = mapOf(
        CheckSite.WEB to SiteProbeResult.Ok(200, 118),
        CheckSite.API to SiteProbeResult.Ok(200, 142),
        CheckSite.NEXT to SiteProbeResult.Ok(200, 165),
        CheckSite.IMAGES to SiteProbeResult.Ok(200, 76),
    )

    @Test
    fun `代理关着时只有开关_打开后才有类型地址端口与连接`() {
        var state by mutableStateOf(NetworkSettingsUiState(directSupported = true))
        compose.setContent {
            ChogumiTheme {
                NetworkSettingsContent(
                    state = state,
                    actions = RecordingActions(),
                    failures = FailureNotices(),
                    appVersion = "0.3.4 (304)",
                    zone = testZone,
                    onBack = {},
                    onConnect = {},
                )
            }
        }
        compose.onNodeWithTag(ProxySwitchTag).assertExists()
        compose.onNodeWithText("地址").assertDoesNotExist()

        state = state.copy(mode = RouteMode.PROXY)

        compose.onNodeWithText("类型").assertExists()
        compose.onNodeWithText("地址").assertExists()
        compose.onNodeWithText("端口").assertExists()
        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasText("填好地址和端口后点「连接」"))
    }

    @Test
    fun `设备不支持直连时没有直连那一块_代理照常`() {
        show(NetworkSettingsUiState(directSupported = false))

        compose.onNodeWithTag(DirectSwitchTag).assertDoesNotExist()
        compose.onNodeWithTag(ProxySwitchTag).assertExists()
    }

    @Test
    fun `点代理开关交给 ViewModel 打开`() {
        val actions = RecordingActions()
        show(NetworkSettingsUiState(directSupported = true), actions)

        compose.onNodeWithTag(ProxySwitchTag).performClick()

        assertEquals(listOf(true), actions.proxy)
    }

    @Test
    fun `正在用的那一组不能再点连接_改了输入才能点`() {
        val connected = NetworkSettingsUiState(mode = RouteMode.PROXY, draft = draft, active = server)
        assertFalse(connected.canConnect)
        assertEquals(ProxyStatus.CONNECTED, connected.proxyStatus)

        val changed = connected.copy(draft = draft.copy(port = "7890"))
        assertTrue(changed.canConnect)
        assertEquals(ProxyStatus.CHANGED, changed.proxyStatus)

        assertFalse("在连的时候不能再点", changed.copy(connecting = ProxyConnecting.BUSY).canConnect)
        assertFalse("没填好不能点", connected.copy(draft = draft.copy(port = "")).canConnect)
        assertTrue("连不上之后同一组可以再试", connected.copy(connecting = ProxyConnecting.FAILED).canConnect)
    }

    @Test
    fun `连接按钮跟着能不能点`() {
        val actions = RecordingActions()
        var state by mutableStateOf(NetworkSettingsUiState(mode = RouteMode.PROXY, draft = draft))
        compose.setContent {
            ChogumiTheme {
                NetworkSettingsContent(
                    state = state,
                    actions = actions,
                    failures = FailureNotices(),
                    appVersion = "0.3.4 (304)",
                    zone = testZone,
                    onBack = {},
                    onConnect = actions::onProxyConnect,
                )
            }
        }
        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasText("连接"))
        compose.onNodeWithText("连接").assertIsEnabled().performClick()
        assertEquals(1, actions.connects)

        state = state.copy(active = server)

        compose.onNodeWithText("已连上").assertExists()
        compose.onNodeWithText("连接").assertIsNotEnabled()
    }

    @Test
    fun `没给局域网权限时状态行说缺权限_连接仍能点`() {
        val denied = NetworkSettingsUiState(mode = RouteMode.PROXY, draft = draft, active = server, connecting = ProxyConnecting.NO_LOCAL_NETWORK)
        assertEquals(ProxyStatus.NO_LOCAL_NETWORK, denied.proxyStatus)
        assertTrue("再点一次去请求权限或系统设置", denied.canConnect)
        show(denied)

        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasText("没有访问局域网的权限"))
        compose.onNodeWithText("连接").assertIsEnabled()
    }

    @Test
    fun `连接诊断未测态与探测中态_无结论行且探测中按钮禁用`() {
        val actions = RecordingActions()
        var state by mutableStateOf(
            NetworkSettingsUiState(
                directSupported = true,
                localAuth = AuthCheckResult.LoggedIn(TokenCheckStatus.LocalPresent, WebSessionStatus.READY),
                diagnostic = DiagnosticState.Idle,
            ),
        )
        compose.setContent {
            ChogumiTheme {
                NetworkSettingsContent(
                    state = state,
                    actions = actions,
                    failures = FailureNotices(),
                    appVersion = "0.3.4 (304)",
                    zone = testZone,
                    onBack = {},
                    onConnect = {},
                )
            }
        }
        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticAuthRowTag))
        compose.onNodeWithText("连接诊断").assertExists()
        compose.onNodeWithText("用现在的线路（系统网络）测 bgm.tv 各站点与登录态").assertExists()
        compose.onNodeWithTag(DiagnosticRunButtonTag).assertIsEnabled()
        compose.onNodeWithText("开始诊断").assertExists().performClick()
        assertEquals(1, actions.checks)
        assertEquals(4, compose.onAllNodesWithText("—", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithText("本机已有授权令牌").assertExists()
        compose.onNodeWithText("网页会话已保存").assertExists()
        compose.onNodeWithTag(DiagnosticVerdictRowTag).assertDoesNotExist()

        state = state.copy(
            diagnostic = DiagnosticState.Running(
                roundId = 1L,
                sites = mapOf(
                    CheckSite.WEB to DiagnosticSiteState.Done(SiteProbeResult.Ok(200, 120)),
                    CheckSite.API to DiagnosticSiteState.Pending,
                    CheckSite.NEXT to DiagnosticSiteState.Pending,
                    CheckSite.IMAGES to DiagnosticSiteState.Pending,
                ),
                auth = null,
            ),
        )

        compose.onNodeWithTag(DiagnosticRunButtonTag).assertIsNotEnabled()
        compose.onNodeWithText("诊断中…").assertExists()
        compose.onNodeWithText("120 ms").assertExists()
        compose.onNodeWithText("等待接口响应后核对登录凭据…").assertExists()
        compose.onNodeWithTag(DiagnosticVerdictRowTag).assertDoesNotExist()
    }

    @Test
    fun `整站服务端异常展示HTTP状态码与不甩锅结论且跳过令牌核对`() {
        val sites = mapOf(
            CheckSite.WEB to SiteProbeResult.ServerError(502, 214),
            CheckSite.API to SiteProbeResult.ServerError(503, 198),
            CheckSite.NEXT to SiteProbeResult.ServerError(522, 3120),
            CheckSite.IMAGES to SiteProbeResult.Ok(200, 84),
        )
        val auth = AuthCheckResult.LoggedIn(
            token = TokenCheckStatus.Skipped(sites.getValue(CheckSite.API)),
            webSession = WebSessionStatus.READY,
        )
        show(NetworkSettingsUiState(directSupported = true, diagnostic = completedOf(sites, auth)))

        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticVerdictRowTag))
        compose.onNodeWithText("HTTP 502").assertExists()
        compose.onNodeWithText("HTTP 503").assertExists()
        compose.onNodeWithText("HTTP 522").assertExists()
        compose.onNodeWithText("84 ms").assertExists()
        compose.onNodeWithText("令牌未核对").assertExists()
        compose.onNodeWithText("网页会话已保存").assertExists()
        compose.onNodeWithText("Bangumi 服务端异常").assertExists()
        compose.onNodeWithText("这不是本地网络或客户端的问题", substring = true).assertExists()
        compose.onNodeWithTag(DiagnosticEnableDirectButtonTag).assertDoesNotExist()
    }

    @Test
    fun `单站异常与防护限流及令牌失效分别给出对应语义结论`() {
        var state by mutableStateOf(
            NetworkSettingsUiState(
                directSupported = true,
                diagnostic = completedOf(
                    sites = allOkSites() + (CheckSite.NEXT to SiteProbeResult.ServerError(502, 240)),
                    auth = AuthCheckResult.LoggedIn(TokenCheckStatus.Valid(200, 90), WebSessionStatus.READY),
                ),
            ),
        )
        compose.setContent {
            ChogumiTheme {
                NetworkSettingsContent(
                    state = state,
                    actions = RecordingActions(),
                    failures = FailureNotices(),
                    appVersion = "0.3.4 (304)",
                    zone = testZone,
                    onBack = {},
                    onConnect = {},
                )
            }
        }
        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticVerdictRowTag))
        compose.onNodeWithText("Bangumi 部分服务异常（新接口 502）").assertExists()
        compose.onNodeWithText("首页、社区与动态可能无法加载", substring = true).assertExists()

        // 防护 / 限流
        val blockedSites = mapOf(
            CheckSite.WEB to SiteProbeResult.Blocked(403, 182),
            CheckSite.API to SiteProbeResult.Blocked(429, 164),
            CheckSite.NEXT to SiteProbeResult.Ok(200, 120),
            CheckSite.IMAGES to SiteProbeResult.Ok(200, 91),
        )
        state = state.copy(
            mode = RouteMode.PROXY,
            diagnostic = completedOf(
                sites = blockedSites,
                auth = AuthCheckResult.LoggedIn(TokenCheckStatus.Skipped(blockedSites.getValue(CheckSite.API)), WebSessionStatus.ABSENT),
                route = RouteMode.PROXY,
            ),
        )
        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticVerdictRowTag))
        compose.onNodeWithText("访问受限").assertExists()
        compose.onNodeWithText("请求限流").assertExists()
        compose.onNodeWithText("触发站点防护或限流（403 / 429）").assertExists()
        compose.onNodeWithText("建议切换代理节点后再测", substring = true).assertExists()

        // 401 令牌失效
        state = state.copy(
            mode = RouteMode.SYSTEM,
            diagnostic = completedOf(
                sites = allOkSites(),
                auth = AuthCheckResult.LoggedIn(TokenCheckStatus.Expired(401, 110), WebSessionStatus.UNREADABLE),
                route = RouteMode.SYSTEM,
            ),
        )
        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticVerdictRowTag))
        compose.onNodeWithText("授权令牌已失效（401）").assertExists()
        compose.onNodeWithText("网页会话密钥失效").assertExists()
        compose.onNodeWithText("站点与线路正常，但登录凭据已失效").assertExists()

        // 登录态核对异常（/v0/me 503 与本机凭据读取失败）
        state = state.copy(
            diagnostic = completedOf(
                sites = allOkSites(),
                auth = AuthCheckResult.LoggedIn(TokenCheckStatus.Error(statusCode = 503), WebSessionStatus.READY),
                route = RouteMode.SYSTEM,
            ),
        )
        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticVerdictRowTag))
        compose.onNodeWithText("令牌核对异常").assertExists()
        compose.onNodeWithText("站点与线路正常，但登录态核对未完成").assertExists()
        compose.onNode(hasTestTag(DiagnosticVerdictRowTag) and hasText("HTTP 503", substring = true)).assertExists()

        state = state.copy(
            diagnostic = completedOf(
                sites = allOkSites(),
                auth = AuthCheckResult.StorageError,
                route = RouteMode.SYSTEM,
            ),
        )
        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticVerdictRowTag))
        compose.onNodeWithText("本机凭据读取失败").assertExists()
        compose.onNodeWithText("本机登录凭据读取失败", substring = true).assertExists()
    }

    @Test
    fun `设备不支持直连时网络受阻不出现打开直连按钮`() {
        val blockedSites = CheckSite.entries.associateWith { SiteProbeResult.NetworkFailed(NetworkFailureReason.CONNECTION_FAILED) }
        show(
            NetworkSettingsUiState(
                mode = RouteMode.SYSTEM,
                directSupported = false,
                diagnostic = completedOf(blockedSites, AuthCheckResult.Guest, route = RouteMode.SYSTEM, directSupported = false),
            ),
        )

        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticVerdictRowTag))
        compose.onNodeWithText("当前线路无法连上 bgm.tv").assertExists()
        compose.onNodeWithText("可尝试切换网络环境或配置代理后再测", substring = true).assertExists()
        compose.onNodeWithTag(DiagnosticEnableDirectButtonTag).assertDoesNotExist()
        compose.onNodeWithTag(DiagnosticCopyButtonTag).assertExists()
    }

    @Test
    fun `系统网络受阻时点打开直连弹出确认框并确认开启直连`() {
        val actions = RecordingActions()
        val blockedSites = mapOf(
            CheckSite.WEB to SiteProbeResult.NetworkFailed(NetworkFailureReason.TLS_FAILED),
            CheckSite.API to SiteProbeResult.NetworkFailed(NetworkFailureReason.DNS_FAILED),
            CheckSite.NEXT to SiteProbeResult.NetworkFailed(NetworkFailureReason.TIMEOUT),
            CheckSite.IMAGES to SiteProbeResult.NetworkFailed(NetworkFailureReason.PROXY_UNAVAILABLE),
        )
        show(
            state = NetworkSettingsUiState(
                mode = RouteMode.SYSTEM,
                directSupported = true,
                diagnostic = completedOf(blockedSites, AuthCheckResult.Guest, route = RouteMode.SYSTEM, directSupported = true),
            ),
            actions = actions,
        )

        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticVerdictRowTag))
        compose.onNodeWithText("TLS 握手失败").assertExists()
        compose.onNodeWithText("DNS 失败").assertExists()
        compose.onNodeWithText("连接超时").assertExists()
        compose.onNodeWithText("代理不可达").assertExists()
        compose.onNodeWithTag(DiagnosticEnableDirectButtonTag).assertIsEnabled().performClick()

        compose.onNodeWithText("打开直连？").assertExists()
        compose.onNodeWithText("打开").performClick()
        assertEquals(listOf(true), actions.direct)
    }

    @Test
    fun `复制诊断结果写入脱敏纯文本并原地反馈已复制_新一轮复位且不弹提示条`() {
        clipboard.setPrimaryClip(ClipData.newPlainText(null, "BEFORE"))
        val failures = FailureNotices()
        val sites = mapOf(
            CheckSite.WEB to SiteProbeResult.ServerError(502, 214),
            CheckSite.API to SiteProbeResult.Ok(200, 142),
            CheckSite.NEXT to SiteProbeResult.Ok(200, 165),
            CheckSite.IMAGES to SiteProbeResult.Ok(200, 76),
        )
        val auth = AuthCheckResult.LoggedIn(TokenCheckStatus.Valid(200, 95), WebSessionStatus.READY)
        var state by mutableStateOf(
            NetworkSettingsUiState(
                mode = RouteMode.PROXY,
                draft = draft,
                active = server,
                directSupported = true,
                diagnostic = completedOf(sites, auth, route = RouteMode.PROXY, roundId = 1L),
            ),
        )
        compose.setContent {
            ChogumiTheme {
                NetworkSettingsContent(
                    state = state,
                    actions = RecordingActions(),
                    failures = failures,
                    appVersion = "0.3.4 (304)",
                    zone = testZone,
                    onBack = {},
                    onConnect = {},
                )
            }
        }

        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticVerdictRowTag))
        compose.onNodeWithText("复制诊断结果").assertExists()
        compose.onNodeWithTag(DiagnosticCopyButtonTag).performClick()

        compose.onNodeWithText("已复制").assertExists()
        compose.runOnIdle {
            val copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
            assertNotNull(copied)
            val report = copied!!
            assertTrue("应含标题：$report", report.contains("Chogumi 连接诊断报告"))
            assertTrue("应含版本号：$report", report.contains("版本：0.3.4 (304)"))
            assertTrue("应含本地时间：$report", report.contains("时间：2026-12-07 08:48:00"))
            assertTrue("应含线路类型：$report", report.contains("线路：代理"))
            assertTrue("应含结论：$report", report.contains("诊断结论：Bangumi 部分服务异常（网页 502）"))
            assertTrue("应含站点状态：$report", report.contains("- 网页 (bgm.tv)：服务端异常 (HTTP 502, 214 ms)"))
            assertTrue("应含登录态摘要：$report", report.contains("- 授权令牌：有效（HTTP 200）"))
            assertTrue("应含网页会话摘要：$report", report.contains("- 网页会话：本机已保存"))
            assertFalse("不得泄露代理地址：$report", report.contains("127.0.0.1"))
            assertFalse("不得泄露代理端口：$report", report.contains("1080"))
            assertFalse("不得含分隔点：$report", report.contains("·"))
            assertEquals("复制成功不得经 FailureNotices 弹提示条", null, failures.current.value)
        }

        // 新一轮诊断完成后按钮回到「复制诊断结果」
        state = state.copy(diagnostic = completedOf(sites, auth, route = RouteMode.PROXY, roundId = 2L))
        compose.onNodeWithText("复制诊断结果").assertExists()
    }

    @Test
    fun `进程重建后同序号新时刻的诊断结果不会误显示已复制`() {
        val restoration = StateRestorationTester(compose)
        val sites = allOkSites()
        val auth = AuthCheckResult.LoggedIn(TokenCheckStatus.Valid(200, 90), WebSessionStatus.READY)
        var state by mutableStateOf(
            NetworkSettingsUiState(
                directSupported = true,
                diagnostic = completedOf(sites, auth, roundId = 1L, checkedAtMillis = testTimeMillis),
            ),
        )
        restoration.setContent {
            ChogumiTheme {
                NetworkSettingsContent(
                    state = state,
                    actions = RecordingActions(),
                    failures = FailureNotices(),
                    appVersion = "0.3.4 (304)",
                    zone = testZone,
                    onBack = {},
                    onConnect = {},
                )
            }
        }

        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticVerdictRowTag))
        compose.onNodeWithTag(DiagnosticCopyButtonTag).performClick()
        compose.onNodeWithText("已复制").assertExists()

        // 模拟进程重建后 ViewModel 重新从 roundId = 1L 开始新的一轮（时间戳已变化）
        state = state.copy(
            diagnostic = completedOf(sites, auth, roundId = 1L, checkedAtMillis = testTimeMillis + 60_000L),
        )
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticVerdictRowTag))
        compose.onNodeWithText("复制诊断结果").assertExists()
    }

    @Test
    fun `本机凭据读取失败时脱敏报告的网页会话字段如实标为读取失败而非无`() {
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        val completed = completedOf(allOkSites(), AuthCheckResult.StorageError)
        val report = buildDiagnosticReport(resources, "0.3.4 (304)", testZone, completed)

        assertTrue("授权令牌应标读取失败：$report", report.contains("- 授权令牌：本机凭据读取失败"))
        assertTrue("网页会话应标读取失败而非无：$report", report.contains("- 网页会话：本机凭据读取失败"))
        assertFalse("本机凭据不可读时不得写网页会话为无：$report", report.contains("- 网页会话：无"))
    }

    @Test
    @Config(sdk = [34], qualifiers = "zh-w380dp-h900dp")
    fun `窄屏380dp一点一倍字号下四格与结论按钮完整不重叠不越界`() {
        val sites = mapOf(
            CheckSite.WEB to SiteProbeResult.NetworkFailed(NetworkFailureReason.TLS_FAILED),
            CheckSite.API to SiteProbeResult.NetworkFailed(NetworkFailureReason.DIRECT_UNAVAILABLE),
            CheckSite.NEXT to SiteProbeResult.ServerError(522, 3120),
            CheckSite.IMAGES to SiteProbeResult.NetworkFailed(NetworkFailureReason.PROXY_UNAVAILABLE),
        )
        val auth = AuthCheckResult.LoggedIn(
            token = TokenCheckStatus.Skipped(sites.getValue(CheckSite.API)),
            webSession = WebSessionStatus.UNREADABLE,
        )
        val state = NetworkSettingsUiState(
            mode = RouteMode.SYSTEM,
            directSupported = true,
            diagnostic = completedOf(sites, auth, route = RouteMode.SYSTEM, directSupported = true),
        )

        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.1f)) {
                ChogumiTheme {
                    Box(Modifier.width(380.dp).fillMaxHeight()) {
                        NetworkSettingsContent(
                            state = state,
                            actions = RecordingActions(),
                            failures = FailureNotices(),
                            appVersion = "0.3.4 (304)",
                            zone = testZone,
                            onBack = {},
                            onConnect = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val rootBounds = compose.onRoot().getBoundsInRoot()

        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticHeaderRowTag))
        compose.waitForIdle()
        val runBtn = compose.onNodeWithTag(DiagnosticRunButtonTag).assertIsDisplayed().getBoundsInRoot()
        assertTrue("诊断按钮不得越界：$runBtn vs $rootBounds", runBtn.left >= rootBounds.left && runBtn.right <= rootBounds.right)

        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticTilesRowTag))
        compose.waitForIdle()
        val webTile = compose.onNodeWithTag(diagnosticSiteTileTag(CheckSite.WEB), useUnmergedTree = true).assertIsDisplayed().getBoundsInRoot()
        val apiTile = compose.onNodeWithTag(diagnosticSiteTileTag(CheckSite.API), useUnmergedTree = true).assertIsDisplayed().getBoundsInRoot()
        val nextTile = compose.onNodeWithTag(diagnosticSiteTileTag(CheckSite.NEXT), useUnmergedTree = true).assertIsDisplayed().getBoundsInRoot()
        val imgTile = compose.onNodeWithTag(diagnosticSiteTileTag(CheckSite.IMAGES), useUnmergedTree = true).assertIsDisplayed().getBoundsInRoot()

        assertTrue("左列左缘不得越界：$webTile vs $rootBounds", webTile.left >= rootBounds.left)
        assertTrue("右列右缘不得越界：$apiTile vs $rootBounds", apiTile.right <= rootBounds.right)
        assertTrue("首行两格不得重叠：$webTile vs $apiTile", webTile.right < apiTile.left)
        assertTrue("次行两格不得重叠：$nextTile vs $imgTile", nextTile.right < imgTile.left)
        assertEquals("同行两格应等高", webTile.height.value, apiTile.height.value, 1f)
        assertEquals("次行两格应等高", nextTile.height.value, imgTile.height.value, 1f)
        listOf("TLS 握手失败", "直连未就绪", "服务端异常", "代理不可达", "HTTP 522").forEach { label ->
            val bounds = compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed().getBoundsInRoot()
            assertTrue("窄屏下「$label」不得越出屏宽：$bounds vs $rootBounds", bounds.left >= rootBounds.left && bounds.right <= rootBounds.right)
        }

        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticVerdictRowTag))
        compose.waitForIdle()
        val enableBtn = compose.onNodeWithTag(DiagnosticEnableDirectButtonTag).assertIsDisplayed().getBoundsInRoot()
        val copyBtn = compose.onNodeWithTag(DiagnosticCopyButtonTag).assertIsDisplayed().getBoundsInRoot()
        assertTrue("打开直连按钮不得越界：$enableBtn vs $rootBounds", enableBtn.left >= rootBounds.left && enableBtn.right <= rootBounds.right)
        assertTrue("复制按钮不得越界：$copyBtn vs $rootBounds", copyBtn.left >= rootBounds.left && copyBtn.right <= rootBounds.right)
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-w380dp-h900dp")
    fun `英文环境下界面文案与复制出的脱敏报告均为英文`() {
        clipboard.setPrimaryClip(ClipData.newPlainText(null, "BEFORE"))
        val sites = allOkSites()
        val auth = AuthCheckResult.LoggedIn(TokenCheckStatus.Valid(200, 90), WebSessionStatus.ABSENT)
        show(NetworkSettingsUiState(directSupported = true, diagnostic = completedOf(sites, auth)))

        compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasTestTag(DiagnosticVerdictRowTag))
        compose.onNodeWithText("Connection diagnostics").assertExists()
        compose.onNodeWithText("Sign-in status").assertExists()
        compose.onNodeWithText("Token valid").assertExists()
        compose.onNodeWithText("No web session").assertExists()
        compose.onNodeWithText("Services and route look good").assertExists()
        compose.onNodeWithText("Copy report").assertExists()
        compose.onNodeWithTag(DiagnosticCopyButtonTag).performClick()

        compose.onNodeWithText("Copied").assertExists()
        compose.runOnIdle {
            val report = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
            assertTrue("应为英文报告头：$report", report.contains("Chogumi Connection Diagnostic Report"))
            assertTrue("英文键值应带冒号空格：$report", report.contains("Version: 0.3.4 (304)"))
            assertTrue("英文线路名：$report", report.contains("Route: System network"))
            assertTrue("英文站点段落：$report", report.contains("Service probes:"))
            assertTrue("英文站点行：$report", report.contains("- Web (bgm.tv): OK (HTTP 200, 118 ms)"))
            assertTrue("英文登录态段落：$report", report.contains("Sign-in status (no credentials):"))
            assertTrue("英文令牌摘要：$report", report.contains("- Access token: Valid (HTTP 200)"))
            assertTrue("英文网页会话摘要：$report", report.contains("- Web session: Not saved"))
            assertFalse("英文报告不应混入中文：$report", report.any { it in '\u4E00'..'\u9FFF' })
        }
    }
}
