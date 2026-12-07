package io.github.touhougo.chogumi.feature.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.viewModelScope
import io.github.touhougo.chogumi.core.data.repository.TestMain
import io.github.touhougo.chogumi.core.data.repository.awaitUntil
import io.github.touhougo.chogumi.core.data.repository.cancelAndAwait
import io.github.touhougo.chogumi.core.foundation.AppClock
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.model.WebSessionStatus
import io.github.touhougo.chogumi.core.netroute.AuthCheckResult
import io.github.touhougo.chogumi.core.netroute.CheckSite
import io.github.touhougo.chogumi.core.netroute.DiagnosisAction
import io.github.touhougo.chogumi.core.netroute.DiagnosisTone
import io.github.touhougo.chogumi.core.netroute.DiagnosisVerdict
import io.github.touhougo.chogumi.core.netroute.LocalNetworkAccess
import io.github.touhougo.chogumi.core.netroute.NetworkFailureReason
import io.github.touhougo.chogumi.core.netroute.ProxyServer
import io.github.touhougo.chogumi.core.netroute.ProxyType
import io.github.touhougo.chogumi.core.netroute.RouteMode
import io.github.touhougo.chogumi.core.netroute.SiteProbeResult
import io.github.touhougo.chogumi.core.netroute.TokenCheckStatus
import io.github.touhougo.chogumi.core.netroute.testNetRoute
import io.github.touhougo.chogumi.core.netroute.testRouteCheck
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** 「网络」页的 ViewModel 接真的 [io.github.touhougo.chogumi.core.netroute.NetRoute]（夹具：不起核心、试连与探测可控）。 */
class NetworkSettingsViewModelTest {
    private val main = TestMain()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val viewModels = mutableListOf<NetworkSettingsViewModel>()
    private val lan = ProxyServer(ProxyType.SOCKS5, "192.168.1.5", 1080)
    private val fixedClock = AppClock { 1_796_604_480_000L }

    @BeforeTest
    fun setUp() = main.install()

    @AfterTest
    fun tearDown() {
        val scopes = viewModels.map { it.viewModelScope } + scope
        cancelAndAwait(scopes)
        main.uninstall(scopes)
    }

    private fun newStore() = PreferenceDataStoreFactory.create(scope = scope) {
        Files.createTempDirectory("netroute").toFile().resolve("netroute.preferences_pb")
    }

    @Test
    fun `冷启动时存下的局域网代理缺权限_状态是缺权限且连接能点`() = runBlocking {
        val store = newStore()
        store.edit {
            it[stringPreferencesKey("route_mode")] = RouteMode.PROXY.name
            it[stringPreferencesKey("proxy_type")] = lan.type.name
            it[stringPreferencesKey("proxy_host")] = lan.host
            it[intPreferencesKey("proxy_port")] = lan.port
        }
        val route = testNetRoute(store, scope) { Outcome.Success(Unit) }
        scope.launch { route.run() }
        // 连上过之后，用户在系统设置里收回了局域网权限
        val revoked = LocalNetworkAccess { true }
        val viewModel = withContext(Dispatchers.Main) {
            NetworkSettingsViewModel(route, testRouteCheck(), revoked, fixedClock).also { viewModels += it }
        }

        awaitUntil("用上存下的那一组") { viewModel.uiState.value.active == lan && viewModel.uiState.value.draft.server == lan }

        assertEquals(ProxyStatus.NO_LOCAL_NETWORK, viewModel.uiState.value.proxyStatus, "不能说已连上：请求都会失败")
        assertTrue(viewModel.uiState.value.canConnect, "要能点「连接」走权限流程")
    }

    @Test
    fun `冷启动时存下的局域网代理有权限_照常是已连上`() = runBlocking {
        val store = newStore()
        store.edit {
            it[stringPreferencesKey("route_mode")] = RouteMode.PROXY.name
            it[stringPreferencesKey("proxy_type")] = lan.type.name
            it[stringPreferencesKey("proxy_host")] = lan.host
            it[intPreferencesKey("proxy_port")] = lan.port
        }
        val route = testNetRoute(store, scope) { Outcome.Success(Unit) }
        scope.launch { route.run() }
        val granted = LocalNetworkAccess { false }
        val viewModel = withContext(Dispatchers.Main) {
            NetworkSettingsViewModel(route, testRouteCheck(), granted, fixedClock).also { viewModels += it }
        }

        awaitUntil("用上存下的那一组") { viewModel.uiState.value.active == lan && viewModel.uiState.value.draft.server == lan }

        assertEquals(ProxyStatus.CONNECTED, viewModel.uiState.value.proxyStatus)
    }

    @Test
    fun `进入页面只读加载本机登录态快照_不发起任何网络探测`() = runBlocking {
        val store = newStore()
        val route = testNetRoute(store, scope, supported = true) { Outcome.Success(Unit) }
        scope.launch { route.run() }
        val probeCount = AtomicInteger(0)
        val authCheckCount = AtomicInteger(0)
        val expectedLocal = AuthCheckResult.LoggedIn(TokenCheckStatus.LocalPresent, WebSessionStatus.READY)
        val check = testRouteCheck(
            onProbe = {
                probeCount.incrementAndGet()
                SiteProbeResult.Ok(200, 30L)
            },
            onLocalAuth = { expectedLocal },
            onCheckAuth = {
                authCheckCount.incrementAndGet()
                expectedLocal
            },
        )
        val viewModel = withContext(Dispatchers.Main) {
            NetworkSettingsViewModel(route, check, LocalNetworkAccess { false }, fixedClock).also { viewModels += it }
        }

        awaitUntil("加载完本机登录态快照") { viewModel.uiState.value.localAuth == expectedLocal }

        assertEquals(DiagnosticState.Idle, viewModel.uiState.value.diagnostic)
        assertEquals(0, probeCount.get())
        assertEquals(0, authCheckCount.get())
    }

    @Test
    fun `开始诊断并发测完四站与登录态_产出结论与时钟时间戳且轮次递增`() = runBlocking {
        val store = newStore()
        val route = testNetRoute(store, scope, supported = true) { Outcome.Success(Unit) }
        scope.launch { route.run() }
        val startRounds = AtomicInteger(0)
        val seenApiResult = AtomicReference<SiteProbeResult?>(null)
        val nowMillis = AtomicReference(1_796_604_480_000L)
        val expectedAuth = AuthCheckResult.LoggedIn(TokenCheckStatus.Valid(200, 95L), WebSessionStatus.READY)
        val check = testRouteCheck(
            onStartRound = { startRounds.incrementAndGet() },
            onProbe = { site ->
                when (site) {
                    CheckSite.WEB -> SiteProbeResult.Ok(200, 118L)
                    CheckSite.API -> SiteProbeResult.Ok(200, 142L)
                    CheckSite.NEXT -> SiteProbeResult.Ok(200, 165L)
                    CheckSite.IMAGES -> SiteProbeResult.Ok(200, 76L)
                }
            },
            onLocalAuth = { AuthCheckResult.LoggedIn(TokenCheckStatus.LocalPresent, WebSessionStatus.READY) },
            onCheckAuth = { api ->
                seenApiResult.set(api)
                expectedAuth
            },
        )
        val viewModel = withContext(Dispatchers.Main) {
            NetworkSettingsViewModel(route, check, LocalNetworkAccess { false }, AppClock { nowMillis.get() }).also { viewModels += it }
        }

        withContext(Dispatchers.Main) { viewModel.onCheck() }
        awaitUntil("第一轮诊断完成") { viewModel.uiState.value.diagnostic is DiagnosticState.Completed }

        val first = assertIs<DiagnosticState.Completed>(viewModel.uiState.value.diagnostic)
        assertEquals(1, startRounds.get())
        assertEquals(SiteProbeResult.Ok(200, 142L), seenApiResult.get())
        assertEquals(expectedAuth, first.auth)
        assertEquals(DiagnosisVerdict.ALL_OK, first.diagnosis.verdict)
        assertEquals(DiagnosisTone.OK, first.diagnosis.tone)
        assertEquals(1_796_604_480_000L, first.checkedAtMillis)
        assertEquals(4, first.sites.size)

        nowMillis.set(1_796_604_540_000L)
        withContext(Dispatchers.Main) { viewModel.onCheck() }
        awaitUntil("第二轮诊断完成") {
            val done = viewModel.uiState.value.diagnostic as? DiagnosticState.Completed
            done != null && done.roundId > first.roundId
        }

        val second = assertIs<DiagnosticState.Completed>(viewModel.uiState.value.diagnostic)
        assertEquals(2, startRounds.get())
        assertEquals(1_796_604_540_000L, second.checkedAtMillis)
        assertTrue(second.roundId > first.roundId)
    }

    @Test
    fun `单站与登录态先完成时立即更新运行态_期间重复点击被忽略`() = runBlocking {
        val store = newStore()
        val route = testNetRoute(store, scope, supported = true) { Outcome.Success(Unit) }
        scope.launch { route.run() }
        val nextGate = CompletableDeferred<SiteProbeResult>()
        val startRounds = AtomicInteger(0)
        val verifiedAuth = AuthCheckResult.LoggedIn(TokenCheckStatus.Valid(200, 88L), WebSessionStatus.ABSENT)
        val check = testRouteCheck(
            onStartRound = { startRounds.incrementAndGet() },
            onProbe = { site ->
                if (site == CheckSite.NEXT) nextGate.await() else SiteProbeResult.Ok(200, 50L)
            },
            onCheckAuth = { verifiedAuth },
        )
        val viewModel = withContext(Dispatchers.Main) {
            NetworkSettingsViewModel(route, check, LocalNetworkAccess { false }, fixedClock).also { viewModels += it }
        }

        withContext(Dispatchers.Main) { viewModel.onCheck() }
        awaitUntil("除新接口外其余站点与登录态已落定") {
            val running = viewModel.uiState.value.diagnostic as? DiagnosticState.Running ?: return@awaitUntil false
            running.sites[CheckSite.WEB] is DiagnosticSiteState.Done &&
                running.sites[CheckSite.API] is DiagnosticSiteState.Done &&
                running.sites[CheckSite.IMAGES] is DiagnosticSiteState.Done &&
                running.sites[CheckSite.NEXT] == DiagnosticSiteState.Pending &&
                running.auth == verifiedAuth
        }
        assertTrue(viewModel.uiState.value.checking)

        withContext(Dispatchers.Main) { viewModel.onCheck() }
        assertEquals(1, startRounds.get(), "探测进行中重复点击不得开启第二轮")

        nextGate.complete(SiteProbeResult.ServerError(502, 240L))
        awaitUntil("整轮完成") { viewModel.uiState.value.diagnostic is DiagnosticState.Completed }

        val completed = assertIs<DiagnosticState.Completed>(viewModel.uiState.value.diagnostic)
        assertFalse(viewModel.uiState.value.checking)
        assertEquals(DiagnosisVerdict.PARTIAL_SERVER_ERROR, completed.diagnosis.verdict)
        assertEquals(listOf(CheckSite.NEXT), completed.diagnosis.affectedSites)
        assertEquals(listOf(502), completed.diagnosis.statusCodes)
    }

    @Test
    fun `切换线路取消在途诊断并清空已完成结果_且刷新本机登录态`() = runBlocking {
        val store = newStore()
        val route = testNetRoute(store, scope, supported = true) { Outcome.Success(Unit) }
        scope.launch { route.run() }
        val gate = CompletableDeferred<Unit>()
        val probeEntered = AtomicInteger(0)
        val localAuthSnapshot = AtomicReference<AuthCheckResult>(
            AuthCheckResult.LoggedIn(TokenCheckStatus.LocalPresent, WebSessionStatus.READY),
        )
        val check = testRouteCheck(
            onProbe = {
                probeEntered.incrementAndGet()
                gate.await()
                SiteProbeResult.Ok(200, 60L)
            },
            onLocalAuth = { localAuthSnapshot.get() },
            onCheckAuth = { AuthCheckResult.LoggedIn(TokenCheckStatus.Valid(200, 70L), WebSessionStatus.READY) },
        )
        val viewModel = withContext(Dispatchers.Main) {
            NetworkSettingsViewModel(route, check, LocalNetworkAccess { false }, fixedClock).also { viewModels += it }
        }
        awaitUntil("初始状态就绪") { viewModel.uiState.value.localAuth != null }

        // 1. 在途探测期间切到直连：取消在途探测并清回 Idle
        withContext(Dispatchers.Main) { viewModel.onCheck() }
        awaitUntil("探测协程已进入") { probeEntered.get() >= 4 && viewModel.uiState.value.checking }

        withContext(Dispatchers.Main) { viewModel.onDirectChange(true) }
        awaitUntil("切到直连后诊断清空") {
            viewModel.uiState.value.mode == RouteMode.DIRECT && viewModel.uiState.value.diagnostic == DiagnosticState.Idle
        }
        // 放行被取消的旧探测闸门，确认不会迟到写回 Completed
        gate.complete(Unit)
        withContext(Dispatchers.Main) {}
        assertEquals(DiagnosticState.Idle, viewModel.uiState.value.diagnostic)

        // 2. 在直连下跑完一轮，再切回系统网络：已完成结果也要清空且本机快照刷新
        withContext(Dispatchers.Main) { viewModel.onCheck() }
        awaitUntil("直连诊断完成") { viewModel.uiState.value.diagnostic is DiagnosticState.Completed }

        localAuthSnapshot.set(AuthCheckResult.Guest)
        withContext(Dispatchers.Main) { viewModel.onDirectChange(false) }
        awaitUntil("切回系统网络清空旧结论并刷新本机登录态") {
            viewModel.uiState.value.mode == RouteMode.SYSTEM &&
                viewModel.uiState.value.diagnostic == DiagnosticState.Idle &&
                viewModel.uiState.value.localAuth == AuthCheckResult.Guest
        }
    }

    @Test
    fun `系统网络受阻时仅在支持直连的设备上给出打开直连动作`() = runBlocking {
        suspend fun runBlocked(supported: Boolean): DiagnosticState.Completed {
            val store = newStore()
            val route = testNetRoute(store, scope, supported = supported) { Outcome.Success(Unit) }
            scope.launch { route.run() }
            val check = testRouteCheck(
                onProbe = { SiteProbeResult.NetworkFailed(NetworkFailureReason.TLS_FAILED) },
                onCheckAuth = { AuthCheckResult.Guest },
            )
            val vm = withContext(Dispatchers.Main) {
                NetworkSettingsViewModel(route, check, LocalNetworkAccess { false }, fixedClock).also { viewModels += it }
            }
            withContext(Dispatchers.Main) { vm.onCheck() }
            awaitUntil("诊断完成") { vm.uiState.value.diagnostic is DiagnosticState.Completed }
            return assertIs(vm.uiState.value.diagnostic)
        }

        val supportedResult = runBlocked(supported = true)
        assertEquals(DiagnosisVerdict.NETWORK_BLOCKED, supportedResult.diagnosis.verdict)
        assertEquals(DiagnosisAction.ENABLE_DIRECT, supportedResult.diagnosis.primaryAction)

        val unsupportedResult = runBlocked(supported = false)
        assertEquals(DiagnosisVerdict.NETWORK_BLOCKED, unsupportedResult.diagnosis.verdict)
        assertNull(unsupportedResult.diagnosis.primaryAction)
    }
}
