package io.github.touhougo.chogumi.feature.settings

import androidx.lifecycle.viewModelScope
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.common.viewmodel.StateViewModel
import io.github.touhougo.chogumi.core.data.util.storageAsLoad
import io.github.touhougo.chogumi.core.foundation.AppClock
import io.github.touhougo.chogumi.core.foundation.failureOrNull
import io.github.touhougo.chogumi.core.netroute.AuthCheckResult
import io.github.touhougo.chogumi.core.netroute.CheckSite
import io.github.touhougo.chogumi.core.netroute.LocalNetworkAccess
import io.github.touhougo.chogumi.core.netroute.NetRoute
import io.github.touhougo.chogumi.core.netroute.NetworkDiagnosis
import io.github.touhougo.chogumi.core.netroute.ProxyConnect
import io.github.touhougo.chogumi.core.netroute.ProxyServer
import io.github.touhougo.chogumi.core.netroute.ProxyType
import io.github.touhougo.chogumi.core.netroute.RouteCheck
import io.github.touhougo.chogumi.core.netroute.RouteMode
import io.github.touhougo.chogumi.core.netroute.SiteProbeResult
import io.github.touhougo.chogumi.core.netroute.TokenCheckStatus
import io.github.touhougo.chogumi.core.netroute.diagnoseNetwork
import io.github.touhougo.chogumi.core.netroute.proxyHostInput
import io.github.touhougo.chogumi.core.netroute.proxyPortInput
import io.github.touhougo.chogumi.core.netroute.proxyServerOf
import io.github.touhougo.chogumi.core.res.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/** 代理输入框里的那一组（还没连上之前只是草稿）。 */
data class ProxyDraft(val type: ProxyType = ProxyType.SOCKS5, val host: String = "", val port: String = "") {
    /** 填好了的代理；没填好时为 null。 */
    val server: ProxyServer? get() = proxyServerOf(type, host, port)
}

/** 「连接」这一下的进度：在连、连不上、缺局域网权限（这两种输入改了就回到空闲），其余是空闲。 */
enum class ProxyConnecting { IDLE, BUSY, FAILED, NO_LOCAL_NETWORK }

/** 连接诊断单格的状态：还在测，或已拿到结构化探测结果。 */
sealed interface DiagnosticSiteState {
    data object Pending : DiagnosticSiteState

    data class Done(val result: SiteProbeResult) : DiagnosticSiteState
}

/** 连接诊断一轮的状态：未测（或切换线路后清空）、探测中、本轮已完成（含纯函数结论与完成时刻）。 */
sealed interface DiagnosticState {
    data object Idle : DiagnosticState

    data class Running(
        val roundId: Long,
        val sites: Map<CheckSite, DiagnosticSiteState>,
        val auth: AuthCheckResult? = null,
    ) : DiagnosticState

    data class Completed(
        val roundId: Long,
        val sites: Map<CheckSite, SiteProbeResult>,
        val auth: AuthCheckResult,
        val diagnosis: NetworkDiagnosis,
        val checkedAtMillis: Long,
    ) : DiagnosticState
}

/** 「网络」分类页的状态。 */
data class NetworkSettingsUiState(
    /** 设置里存的线路（直连与代理互斥，都不开是系统网络）。 */
    val mode: RouteMode = RouteMode.SYSTEM,
    /** 设备能不能用直连：不能时没有直连那一块。 */
    val directSupported: Boolean = false,
    val draft: ProxyDraft = ProxyDraft(),
    /** 正在用的代理（已连上）。 */
    val active: ProxyServer? = null,
    val connecting: ProxyConnecting = ProxyConnecting.IDLE,
    /** 未开始诊断前的本机登录态只读快照；初次读取完成前为 null。 */
    val localAuth: AuthCheckResult? = null,
    /** 这一轮连接诊断的状态；线路换了之后回到 [DiagnosticState.Idle]。 */
    val diagnostic: DiagnosticState = DiagnosticState.Idle,
) {
    /** 「连接」能不能点：不在连、填好了、而且和正在用的那一组不一样（连不上、缺权限之后可以再点）。 */
    val canConnect: Boolean
        get() = connecting != ProxyConnecting.BUSY && draft.server != null &&
            (draft.server != active || connecting == ProxyConnecting.FAILED || connecting == ProxyConnecting.NO_LOCAL_NETWORK)

    /** 代理那一块的状态行。 */
    val proxyStatus: ProxyStatus
        get() = when {
            connecting == ProxyConnecting.BUSY -> ProxyStatus.CONNECTING
            connecting == ProxyConnecting.FAILED -> ProxyStatus.UNREACHABLE
            connecting == ProxyConnecting.NO_LOCAL_NETWORK -> ProxyStatus.NO_LOCAL_NETWORK
            active != null && draft.server == active -> ProxyStatus.CONNECTED
            active != null -> ProxyStatus.CHANGED
            else -> ProxyStatus.FILL_IN
        }

    /** 连接诊断正在测。 */
    val checking: Boolean get() = diagnostic is DiagnosticState.Running
}

/** 代理那一块状态行说的事。 */
enum class ProxyStatus { CONNECTING, UNREACHABLE, NO_LOCAL_NETWORK, CONNECTED, CHANGED, FILL_IN }

/** 「网络」分类页的界面事件。 */
interface NetworkSettingsActions {
    /** 开（已确认过）或关直连；核心起不来时开关留在关、发到 `failures`。打开时代理随之关掉。 */
    fun onDirectChange(value: Boolean)

    /** 开或关代理；打开时直连随之关掉，连上过的那一组带出来并自动连一次。 */
    fun onProxyChange(value: Boolean)

    fun onProxyType(type: ProxyType)

    fun onProxyHost(text: String)

    fun onProxyPort(text: String)

    /** 经填好的那一组试连 bgm.tv，连上了才用它；缺局域网权限时不试连，状态行说缺权限。 */
    fun onProxyConnect()

    /** 填好的那一组还缺局域网权限（界面据此先请求权限）。 */
    fun localNetworkMissing(): Boolean

    /** 用户没给局域网权限。 */
    fun onLocalNetworkDenied()

    /** 按现在的线路对四个站点与登录态跑一轮连接诊断。 */
    fun onCheck()
}

class NetworkSettingsViewModel(
    private val netRoute: NetRoute,
    private val routeCheck: RouteCheck,
    private val localNetwork: LocalNetworkAccess,
    private val clock: AppClock,
) : StateViewModel<NetworkSettingsUiState>(NetworkSettingsUiState(directSupported = netRoute.directSupported)),
    NetworkSettingsActions {

    /** 核心起不来（打开时，或选着直连而核心没起来时，可重试）、设置写不进的提示。 */
    val failures = FailureNotices()

    private var connectJob: Job? = null
    private var checkJob: Job? = null
    private var localAuthJob: Job? = null
    private var nextRoundId = 0L

    /** 存下的那一组（连上过的）；草稿还空着时第一次读到就带进输入框。 */
    private var saved: ProxyServer? = null

    override fun onDirectChange(value: Boolean) = switchTo(if (value) RouteMode.DIRECT else RouteMode.SYSTEM, R.string.network_direct_failed)

    override fun onProxyChange(value: Boolean) {
        if (!value) {
            updateState { it.copy(draft = saved?.let(::draftOf) ?: it.draft) }
            switchTo(RouteMode.SYSTEM, null)
            return
        }
        viewModelScope.launch {
            val switched = netRoute.setMode(RouteMode.PROXY)
            switched.failureOrNull()?.let { failures.post(it); return@launch }
            saved?.let { server ->
                updateState { it.copy(draft = draftOf(server)) }
                onProxyConnect()
            }
        }
    }

    override fun onProxyType(type: ProxyType) = editDraft { it.copy(type = type) }

    override fun onProxyHost(text: String) = editDraft { it.copy(host = proxyHostInput(text)) }

    override fun onProxyPort(text: String) = editDraft { it.copy(port = proxyPortInput(text)) }

    override fun onProxyConnect() {
        if (!currentState.canConnect) return
        val server = currentState.draft.server ?: return
        if (localNetwork.missing(server)) {
            updateState { it.copy(connecting = ProxyConnecting.NO_LOCAL_NETWORK) }
            return
        }
        updateState { it.copy(connecting = ProxyConnecting.BUSY) }
        connectJob = viewModelScope.launch {
            val result = netRoute.connectProxy(server)
            updateState { it.copy(connecting = if (result is ProxyConnect.Unreachable) ProxyConnecting.FAILED else ProxyConnecting.IDLE) }
            if (result is ProxyConnect.NotSaved) failures.post(result.failure)
        }
    }

    override fun localNetworkMissing(): Boolean = currentState.draft.server?.let(localNetwork::missing) == true

    override fun onLocalNetworkDenied() = updateState { it.copy(connecting = ProxyConnecting.NO_LOCAL_NETWORK) }

    override fun onCheck() {
        if (currentState.checking) return
        checkJob?.cancel()
        val roundId = ++nextRoundId
        val initialSites = CheckSite.entries.associateWith<CheckSite, DiagnosticSiteState> { DiagnosticSiteState.Pending }
        updateState { it.copy(diagnostic = DiagnosticState.Running(roundId = roundId, sites = initialSites)) }
        checkJob = viewModelScope.launch {
            routeCheck.startRound()
            val apiProbe = CompletableDeferred<SiteProbeResult>()
            val siteDeferreds = CheckSite.entries.map { site ->
                async {
                    val result = routeCheck.probe(site)
                    if (site == CheckSite.API) apiProbe.complete(result)
                    updateState { state ->
                        val running = state.diagnostic as? DiagnosticState.Running
                        if (running == null || running.roundId != roundId) return@updateState state
                        state.copy(diagnostic = running.copy(sites = running.sites + (site to DiagnosticSiteState.Done(result))))
                    }
                    site to result
                }
            }
            val authDeferred = async {
                val apiResult = apiProbe.await()
                val authResult = routeCheck.checkAuth(apiResult)
                updateState { state ->
                    val running = state.diagnostic as? DiagnosticState.Running
                    if (running == null || running.roundId != roundId) return@updateState state
                    state.copy(diagnostic = running.copy(auth = authResult))
                }
                authResult
            }
            val finalSites = siteDeferreds.awaitAll().toMap()
            val authResult = authDeferred.await()
            val checkedAtMillis = clock.nowMillis()
            val refreshedLocal = localSnapshotFrom(authResult)
            updateState { state ->
                val running = state.diagnostic as? DiagnosticState.Running
                if (running == null || running.roundId != roundId) return@updateState state
                val diagnosis = diagnoseNetwork(
                    results = finalSites,
                    route = state.mode,
                    directSupported = state.directSupported,
                    auth = authResult,
                )
                state.copy(
                    localAuth = refreshedLocal,
                    diagnostic = DiagnosticState.Completed(
                        roundId = roundId,
                        sites = finalSites,
                        auth = authResult,
                        diagnosis = diagnosis,
                        checkedAtMillis = checkedAtMillis,
                    ),
                )
            }
        }
    }

    private fun refreshLocalAuth() {
        localAuthJob?.cancel()
        localAuthJob = viewModelScope.launch {
            val snapshot = routeCheck.localAuthStatus()
            updateState { it.copy(localAuth = snapshot) }
        }
    }

    private fun editDraft(change: (ProxyDraft) -> ProxyDraft) = updateState {
        it.copy(draft = change(it.draft), connecting = if (it.connecting == ProxyConnecting.BUSY) it.connecting else ProxyConnecting.IDLE)
    }

    /** 换到代理以外的线路：在途的「连接」作废（它的结果不会再用），状态回到空闲，再打开代理时能重新连。 */
    private fun switchTo(mode: RouteMode, failedText: Int?) {
        connectJob?.cancel()
        updateState { it.copy(connecting = ProxyConnecting.IDLE) }
        viewModelScope.launch {
            val failure = netRoute.setMode(mode).failureOrNull() ?: return@launch
            if (failedText != null) failures.post(failedText) else failures.post(failure)
        }
    }

    init {
        refreshLocalAuth()
        follow(failures, { netRoute.mode.storageAsLoad() }) { mode -> updateState { it.copy(mode = mode) } }
        follow(failures, { netRoute.proxy.storageAsLoad() }) { server ->
            saved = server
            if (server != null && currentState.draft == ProxyDraft()) updateState { it.copy(draft = draftOf(server)) }
        }
        // 用上的那一组缺局域网权限（冷启动用存下的那一组时，权限可能已在系统设置里被收回）：请求都会失败，不能说已连上，「连接」要能点
        netRoute.activeProxy.onEach { active ->
            updateState {
                val revoked = active != null && it.connecting == ProxyConnecting.IDLE && localNetwork.missing(active)
                it.copy(active = active, connecting = if (revoked) ProxyConnecting.NO_LOCAL_NETWORK else it.connecting)
            }
        }.launchIn(viewModelScope)
        // 线路换了（开关直连或代理、连上另一组代理），上一轮的结果不再说明现在的线路
        combine(netRoute.mode, netRoute.activeProxy) { mode, active -> mode to active }
            .distinctUntilChanged()
            .drop(1)
            .onEach {
                checkJob?.cancel()
                updateState { state -> state.copy(diagnostic = DiagnosticState.Idle) }
                refreshLocalAuth()
            }
            .launchIn(viewModelScope)
        netRoute.directUnavailable
            .filter { it }
            .onEach { failures.post(R.string.network_direct_failed, retry = { onDirectChange(true) }) }
            .launchIn(viewModelScope)
    }
}

private fun localSnapshotFrom(result: AuthCheckResult): AuthCheckResult = when (result) {
    AuthCheckResult.Guest -> AuthCheckResult.Guest
    AuthCheckResult.StorageError -> AuthCheckResult.StorageError
    is AuthCheckResult.LoggedIn -> AuthCheckResult.LoggedIn(
        token = TokenCheckStatus.LocalPresent,
        webSession = result.webSession,
    )
}

private fun draftOf(server: ProxyServer) = ProxyDraft(server.type, server.host, server.port.toString())
