package io.github.touhougo.chogumi.core.netroute

import io.github.touhougo.chogumi.core.data.token.AccountSession
import io.github.touhougo.chogumi.core.data.token.SessionChangedException
import io.github.touhougo.chogumi.core.data.token.TokenStore
import io.github.touhougo.chogumi.core.data.util.outcomeOf
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.model.WebSessionStatus
import io.github.touhougo.chogumi.core.network.API_V0_HOST
import io.github.touhougo.chogumi.core.network.OkHttpCustomizer
import io.github.touhougo.chogumi.core.network.createProbeOkHttpClient
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * 连接诊断探测的四个 bgm.tv 站点，各对应一块核心功能，端点均经线上实测验证为公开只读、直达真实服务且健康时稳定返回 200：
 * - [WEB]：`HEAD /` 命中主站动态页面，验证旧站与 Cloudflare 边缘状态；
 * - [API]：`GET /v0/episodes?subject_id=1&limit=1`（需应用 User-Agent），绕过根路径假 200 与边缘缓存（`BYPASS`），直达 v0 网关；
 * - [NEXT]：`GET /p1/channels/2/tags?limit=1`（55 字节），绕过根路径静态 SPA 页，直达 p1 后端；
 * - [IMAGES]：`HEAD /pic/user/l/icon.jpg`（`lain.bgm.tv/` 根路径实测 404，默认头像资产稳定 200），验证图床 CDN 可达性。
 */
enum class CheckSite(
    val host: String,
    internal val probeMethod: String,
    internal val probePath: String,
) {
    WEB("bgm.tv", "HEAD", "/"),
    API("api.bgm.tv", "GET", "/v0/episodes?subject_id=1&limit=1"),
    NEXT("next.bgm.tv", "GET", "/p1/channels/2/tags?limit=1"),
    IMAGES("lain.bgm.tv", "HEAD", "/pic/user/l/icon.jpg"),
}

/** 单个站点的探测结果：收到 HTTP 响应时按状态码区分正常、服务端异常与防护限流；未收到响应时区分网络失败阶段。 */
sealed interface SiteProbeResult {
    /** 站点正常响应（2xx 或 3xx，不跟随跳转）。 */
    data class Ok(val statusCode: Int, val millis: Long) : SiteProbeResult

    /** 服务端异常（5xx 含 Cloudflare 520–526 等源站错误，或探测端点返回非预期异常状态码）。 */
    data class ServerError(val statusCode: Int, val millis: Long) : SiteProbeResult

    /** 触发站点安全校验、访问受限或频率限制（403 / 429 / 451）。 */
    data class Blocked(val statusCode: Int, val millis: Long) : SiteProbeResult

    /** 请求发出前或传输中失败，未能收到站点 HTTP 响应。 */
    data class NetworkFailed(val reason: NetworkFailureReason) : SiteProbeResult
}

/** 探测在网络层或线路层的失败阶段分类。 */
enum class NetworkFailureReason {
    /** 域名解析失败（`UnknownHostException`）。 */
    DNS_FAILED,

    /** TLS / ECH 握手或证书校验失败（`SSLException` 或直连核心回报握手失败）。 */
    TLS_FAILED,

    /** 拨号、握手或等待响应超时（`SocketTimeoutException` / `InterruptedIOException` / 核心超时）。 */
    TIMEOUT,

    /** 代理未连接、需要代理认证（407）或无法与代理建立隧道。 */
    PROXY_UNAVAILABLE,

    /** 直连核心未运行或无法通过核心抵达上游边缘节点。 */
    DIRECT_UNAVAILABLE,

    /** 其他连接失败（连接被拒、重置、断网或线路尚未初始化完成）。 */
    CONNECTION_FAILED,
}

/** 授权令牌的核对状态。 */
sealed interface TokenCheckStatus {
    /** 本机已有登录令牌，本轮尚未向服务端核对（开始诊断前的初始本机快照）。 */
    data object LocalPresent : TokenCheckStatus

    /** 经 `GET /v0/me` 核对有效（2xx）。 */
    data class Valid(val statusCode: Int, val millis: Long) : TokenCheckStatus

    /** 接口可达，但服务端拒绝当前授权令牌（HTTP 401）。 */
    data class Expired(val statusCode: Int, val millis: Long) : TokenCheckStatus

    /** `api.bgm.tv` 不可用，跳过线上 `/v0/me` 核对（仅保留本机凭据状态）。 */
    data class Skipped(val apiResult: SiteProbeResult) : TokenCheckStatus

    /** 核对 `/v0/me` 本身失败（非 2xx / 非 401 的 HTTP 状态码，或网络层失败）。 */
    data class Error(
        val statusCode: Int? = null,
        val failureReason: NetworkFailureReason? = null,
    ) : TokenCheckStatus
}

/** 登录态与本机网页会话的诊断结果（严格只读，绝不含用户名、UID、令牌或 Cookie）。 */
sealed interface AuthCheckResult {
    /** 当前未登录（游客浏览）。 */
    data object Guest : AuthCheckResult

    /** 读取本机凭据存储失败（DataStore IO 异常）。 */
    data object StorageError : AuthCheckResult

    /** 本机已登录：含授权令牌状态与网页会话本机就绪状态。 */
    data class LoggedIn(
        val token: TokenCheckStatus,
        val webSession: WebSessionStatus,
    ) : AuthCheckResult
}

/**
 * 连接诊断执行器：按当前线路探测 bgm.tv 四个站点与登录态，只读不改任何线路设置或本机凭据。
 */
interface RouteCheck {
    /** 新的一轮开始：清掉上一轮的连接（在 IO 线程上关）。 */
    suspend fun startRound()

    /** 探测单个站点，返回结构化的状态码或网络失败阶段。 */
    suspend fun probe(site: CheckSite): SiteProbeResult

    /** 只读获取本机登录态与网页会话就绪快照，不发任何网络请求。 */
    suspend fun localAuthStatus(): AuthCheckResult

    /**
     * 在 `api.bgm.tv` 探测完成后核对登录态：仅当已登录且 [apiResult] 为 [SiteProbeResult.Ok] 时，
     * 经探测客户端发一次 `GET /v0/me`（不经 Ktor Auth、不触发刷新、绝不清会话）；否则跳过线上请求，仅返回本机凭据状态。
     */
    suspend fun checkAuth(apiResult: SiteProbeResult): AuthCheckResult
}

/** 本机凭据只读快照（仅内部使用，绝不向界面或报告暴露凭据值）。 */
internal sealed interface LocalCredentialSnapshot {
    data object Guest : LocalCredentialSnapshot

    data object StorageError : LocalCredentialSnapshot

    data class LoggedIn(
        val session: AccountSession,
        val token: String,
        val webSession: WebSessionStatus,
    ) : LocalCredentialSnapshot
}

/** 为 [OkHttpRouteCheck] 提供只读本机凭据检查。 */
internal fun interface DiagnosticCredentials {
    suspend fun readLocal(): LocalCredentialSnapshot
}

/** 基于 [TokenStore] 与只读网页会话检查的凭据来源：绝不刷新、绝不清理任何本机凭据。 */
internal class TokenStoreDiagnosticCredentials(
    private val tokenStore: TokenStore,
    private val webSessionStatus: suspend (AccountSession) -> WebSessionStatus,
) : DiagnosticCredentials {
    override suspend fun readLocal(): LocalCredentialSnapshot {
        repeat(MAX_READ_ATTEMPTS) {
            try {
                val session = tokenStore.session()
                if (!session.authenticated) return LocalCredentialSnapshot.Guest
                val token = tokenStore.tokenFor(session)?.takeIf { it.isNotBlank() }
                    ?: return LocalCredentialSnapshot.Guest
                val webStatus = webSessionStatus(session)
                return LocalCredentialSnapshot.LoggedIn(session, token, webStatus)
            } catch (_: SessionChangedException) {
                // 读取中途发生登出或换号，重读一次当前会话快照
            } catch (_: IOException) {
                return LocalCredentialSnapshot.StorageError
            }
        }
        return LocalCredentialSnapshot.StorageError
    }

    private companion object {
        const val MAX_READ_ATTEMPTS = 2
    }
}

/** 固定返回游客态的凭据来源（仅用于不关心登录态的纯网络探测测试）。 */
internal object GuestDiagnosticCredentials : DiagnosticCredentials {
    override suspend fun readLocal(): LocalCredentialSnapshot = LocalCredentialSnapshot.Guest
}

/**
 * 生产连接诊断实现：
 * - 自己的 [ConnectionPool]，每轮开始前经 [Dispatchers.IO] 清空：测的是真实建连与握手耗时；
 * - 使用 [createProbeOkHttpClient]（套用全部 [OkHttpCustomizer]，带应用 User-Agent，不跟随跳转、不重发）；
 * - 碰套接字的事都不在调用方（页面主线程）上做：清连接池在 IO 线程，响应在 OkHttp 回调线程关闭，
 *   避免主线程写 TLS `close_notify` 抛 `NetworkOnMainThreadException`；
 * - 登录态复核直接发裸 `GET /v0/me`，不经 Ktor Auth，401 绝不触发刷新或清会话。
 */
internal class OkHttpRouteCheck(
    customizers: List<OkHttpCustomizer>,
    userAgent: String? = null,
    private val credentials: DiagnosticCredentials = GuestDiagnosticCredentials,
) : RouteCheck {
    private val pool = ConnectionPool()
    private val tracker = ProbeCallTracker()
    private val client: OkHttpClient = createProbeOkHttpClient(customizers, userAgent)
        .newBuilder()
        .connectionPool(pool)
        .eventListenerFactory(tracker)
        .build()

    override suspend fun startRound() = withContext(Dispatchers.IO) { pool.evictAll() }

    override suspend fun probe(site: CheckSite): SiteProbeResult {
        val started = System.nanoTime()
        return client.newCall(probeRequestOf(site)).executeSiteProbe(started, tracker)
    }

    override suspend fun localAuthStatus(): AuthCheckResult = when (val local = credentials.readLocal()) {
        LocalCredentialSnapshot.Guest -> AuthCheckResult.Guest
        LocalCredentialSnapshot.StorageError -> AuthCheckResult.StorageError
        is LocalCredentialSnapshot.LoggedIn -> AuthCheckResult.LoggedIn(
            token = TokenCheckStatus.LocalPresent,
            webSession = local.webSession,
        )
    }

    override suspend fun checkAuth(apiResult: SiteProbeResult): AuthCheckResult {
        var local = when (val snap = credentials.readLocal()) {
            LocalCredentialSnapshot.Guest -> return AuthCheckResult.Guest
            LocalCredentialSnapshot.StorageError -> return AuthCheckResult.StorageError
            is LocalCredentialSnapshot.LoggedIn -> snap
        }
        if (apiResult !is SiteProbeResult.Ok) {
            return AuthCheckResult.LoggedIn(
                token = TokenCheckStatus.Skipped(apiResult),
                webSession = local.webSession,
            )
        }
        // 请求后重读本机凭据快照核对 `(session, token)`：`TokenStore.refreshSession` 只替换访问令牌不改 `AccountSession`，
        // 仅比对会话会误把并发刷新前旧令牌的 401 判成已失效；同一会话换了新令牌时只读复核一次，换号或再次轮换则回落本机未核对态。
        repeat(MAX_AUTH_PROBE_ATTEMPTS) { attempt ->
            val started = System.nanoTime()
            val request = Request.Builder()
                .url("$API_V0_HOST/v0/me")
                .get()
                .header("Authorization", "Bearer ${local.token}")
                .build()
            val tokenStatus = client.newCall(request).executeAuthProbe(started, tracker)
            when (val latest = credentials.readLocal()) {
                LocalCredentialSnapshot.Guest -> return AuthCheckResult.Guest
                LocalCredentialSnapshot.StorageError -> return AuthCheckResult.StorageError
                is LocalCredentialSnapshot.LoggedIn -> {
                    if (latest.session == local.session && latest.token == local.token) {
                        return AuthCheckResult.LoggedIn(
                            token = tokenStatus,
                            webSession = latest.webSession,
                        )
                    }
                    if (latest.session != local.session || attempt + 1 >= MAX_AUTH_PROBE_ATTEMPTS) {
                        return AuthCheckResult.LoggedIn(
                            token = TokenCheckStatus.LocalPresent,
                            webSession = latest.webSession,
                        )
                    }
                    local = latest
                }
            }
        }
        return localAuthStatus()
    }

    private companion object {
        const val MAX_AUTH_PROBE_ATTEMPTS = 2
    }
}

/** 经候选的代理试连一次 bgm.tv，不经网络层的线路调整（这一组还没用上）；第一个响应就算连上，不跟随跳转。 */
internal object OkHttpProxyProbe : ProxyProbe {
    private val base by lazy { createProbeOkHttpClient(emptyList()) }

    override suspend fun reach(server: ProxyServer): Outcome<Unit> = outcomeOf {
        base.newBuilder().proxy(server.toProxy()).build().newCall(headOf(CheckSite.WEB.host)).reach()
    }
}

private fun headOf(host: String) = Request.Builder().url("https://$host/").head().build()

private fun probeRequestOf(site: CheckSite): Request = Request.Builder()
    .url("https://${site.host}${site.probePath}")
    .method(site.probeMethod, null)
    .build()

/** 记录单次探测调用是否经过非直连代理以及是否已进入 TLS 握手，用于准确区分代理故障与目标站故障。 */
internal class ProbeCallState(
    @Volatile var usedProxy: Boolean = false,
    @Volatile var reachedTls: Boolean = false,
)

private class ProbeCallTracker : EventListener.Factory {
    private val states = ConcurrentHashMap<Call, ProbeCallState>()

    override fun create(call: Call): EventListener {
        val state = ProbeCallState()
        states[call] = state
        return object : EventListener() {
            override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
                if (proxy.type() != Proxy.Type.DIRECT) state.usedProxy = true
            }

            override fun secureConnectStart(call: Call) {
                state.reachedTls = true
            }

            override fun callEnd(call: Call) {
                states.remove(call)
            }
        }
    }

    fun consume(call: Call): ProbeCallState = states.remove(call) ?: ProbeCallState()

    fun clear(call: Call) {
        states.remove(call)
    }
}

/** 将站点探测的 HTTP 状态码映射为结构化结果（2xx/3xx 正常，403/429/451 受限，407 代理不可用，5xx 及其他异常归服务端异常）。 */
internal fun classifyHttpStatus(statusCode: Int, millis: Long): SiteProbeResult = when (statusCode) {
    in 200..399 -> SiteProbeResult.Ok(statusCode, millis)
    403, 429, 451 -> SiteProbeResult.Blocked(statusCode, millis)
    407 -> SiteProbeResult.NetworkFailed(NetworkFailureReason.PROXY_UNAVAILABLE)
    else -> SiteProbeResult.ServerError(statusCode, millis)
}

/** 将 `/v0/me` 登录态核对的状态码映射为令牌状态。 */
internal fun classifyAuthStatus(statusCode: Int, millis: Long): TokenCheckStatus = when (statusCode) {
    in 200..299 -> TokenCheckStatus.Valid(statusCode, millis)
    401 -> TokenCheckStatus.Expired(statusCode, millis)
    else -> TokenCheckStatus.Error(statusCode = statusCode)
}

/** 按异常类型链与连接阶段将传输失败归类为 [NetworkFailureReason]，不嗅探通用异常文本。 */
internal fun classifyProbeFailure(
    error: Throwable,
    state: ProbeCallState = ProbeCallState(),
): NetworkFailureReason {
    val chain = generateSequence(error) { it.cause }.take(MAX_CAUSE_DEPTH).toList()
    chain.firstNotNullOfOrNull { cause ->
        when (cause) {
            is ProxyNotConnectedException -> NetworkFailureReason.PROXY_UNAVAILABLE
            is DirectCoreUnavailableException -> NetworkFailureReason.DIRECT_UNAVAILABLE
            is DirectUpstreamException -> classifyDirectUpstreamReason(cause.upstreamReason)
            is UnknownHostException -> NetworkFailureReason.DNS_FAILED
            is SSLException -> NetworkFailureReason.TLS_FAILED
            is SocketTimeoutException, is InterruptedIOException -> NetworkFailureReason.TIMEOUT
            else -> null
        }
    }?.let { return it }
    if (state.usedProxy && !state.reachedTls) return NetworkFailureReason.PROXY_UNAVAILABLE
    return NetworkFailureReason.CONNECTION_FAILED
}

/** 将 Go 直连核心在 `X-Chogumi-Proxy-Error` 头里回报的上游失败原因归类。 */
internal fun classifyDirectUpstreamReason(reason: String): NetworkFailureReason {
    val normalized = reason.lowercase(Locale.ROOT)
    return when {
        normalized.contains("tls:") ||
            normalized.contains("x509:") ||
            normalized.contains("encrypted client hello") ||
            ECH_ERROR_TOKEN.containsMatchIn(normalized) -> NetworkFailureReason.TLS_FAILED
        normalized.contains("deadline exceeded") ||
            normalized.contains("i/o timeout") ||
            normalized.contains("timeout") -> NetworkFailureReason.TIMEOUT
        else -> NetworkFailureReason.DIRECT_UNAVAILABLE
    }
}

private val ECH_ERROR_TOKEN = Regex("""\bech\b|ech[-_]""")
private const val MAX_CAUSE_DEPTH = 8

/** 发出站点探测 [Call]，收到响应头就在 OkHttp 回调线程关掉响应；协程取消时取消本次调用。 */
private suspend fun Call.executeSiteProbe(
    startedNanos: Long,
    tracker: ProbeCallTracker,
): SiteProbeResult = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation {
        cancel()
        tracker.clear(this)
    }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            val millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos)
            val code = response.code
            response.close()
            tracker.clear(call)
            if (continuation.isActive) {
                continuation.resume(classifyHttpStatus(code, millis))
            }
        }

        override fun onFailure(call: Call, e: IOException) {
            val state = tracker.consume(call)
            if (call.isCanceled() && !continuation.isActive) return
            if (continuation.isActive) {
                continuation.resume(SiteProbeResult.NetworkFailed(classifyProbeFailure(e, state)))
            }
        }
    })
}

/** 发出登录态 `/v0/me` 核对 [Call]，响应同样在 OkHttp 回调线程关闭。 */
private suspend fun Call.executeAuthProbe(
    startedNanos: Long,
    tracker: ProbeCallTracker,
): TokenCheckStatus = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation {
        cancel()
        tracker.clear(this)
    }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            val millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos)
            val code = response.code
            response.close()
            tracker.clear(call)
            if (continuation.isActive) {
                continuation.resume(classifyAuthStatus(code, millis))
            }
        }

        override fun onFailure(call: Call, e: IOException) {
            val state = tracker.consume(call)
            if (call.isCanceled() && !continuation.isActive) return
            if (continuation.isActive) {
                continuation.resume(TokenCheckStatus.Error(failureReason = classifyProbeFailure(e, state)))
            }
        }
    })
}

/** 发出 [Call]，收到响应头就在 OkHttp 回调的线程上关掉响应；协程取消时取消这次调用。 */
private suspend fun Call.reach(): Unit = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            response.close()
            continuation.resume(Unit)
        }

        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
    })
}
