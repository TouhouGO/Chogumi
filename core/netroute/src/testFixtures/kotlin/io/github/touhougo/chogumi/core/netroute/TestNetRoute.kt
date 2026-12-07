package io.github.touhougo.chogumi.core.netroute

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import io.github.touhougo.chogumi.core.foundation.Outcome
import kotlinx.coroutines.CoroutineScope

/**
 * feature 模块测试用的 [NetRoute]：设备不支持直连（不起核心），网络不变，WebView 不管；试连按 [reach] 答。存储由测试给，
 * 冷启动的设置提前写进去。[NetRoute.run] 由调用方在 [scope] 里起。
 */
fun testNetRoute(
    store: DataStore<Preferences>,
    scope: CoroutineScope,
    supported: Boolean = false,
    reach: suspend (ProxyServer) -> Outcome<Unit>,
): NetRoute = NetRoute(
    store,
    scope,
    BuiltinEdgeAddresses,
    supported = supported,
    core = object : DirectCore {
        override fun start(addresses: List<String>, config: ByteArray, edgeBudgetMillis: Long, onConfig: (ByteArray) -> Unit, log: ((String) -> Unit)?) =
            if (supported) CoreEndpoint(4242, "test-token") else error("测试里的 NetRoute 不起直连核心")

        override fun resetNetwork() = Unit

        override fun stop() = Unit
    },
    networkChanges = { },
    log = null,
    probe = ProxyProbe(reach),
    webView = { },
)

/**
 * feature 模块测试用的 [RouteCheck]：不发真实网络请求，默认所有站点返回正常 200、登录态为游客；
 * 可按需注入 [onStartRound]、[onProbe]、[onLocalAuth] 与 [onCheckAuth] 驱动任意诊断状态与取消时序。
 */
fun testRouteCheck(
    onStartRound: suspend () -> Unit = {},
    onProbe: suspend (CheckSite) -> SiteProbeResult = { SiteProbeResult.Ok(200, 42L) },
    onLocalAuth: suspend () -> AuthCheckResult = { AuthCheckResult.Guest },
    onCheckAuth: suspend (SiteProbeResult) -> AuthCheckResult = { onLocalAuth() },
): RouteCheck = object : RouteCheck {
    override suspend fun startRound() = onStartRound()

    override suspend fun probe(site: CheckSite): SiteProbeResult = onProbe(site)

    override suspend fun localAuthStatus(): AuthCheckResult = onLocalAuth()

    override suspend fun checkAuth(apiResult: SiteProbeResult): AuthCheckResult = onCheckAuth(apiResult)
}
