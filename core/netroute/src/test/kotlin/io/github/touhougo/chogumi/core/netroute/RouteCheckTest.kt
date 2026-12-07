package io.github.touhougo.chogumi.core.netroute

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import io.github.touhougo.chogumi.core.data.repository.cancelAndAwait
import io.github.touhougo.chogumi.core.data.token.StoredWebSession
import io.github.touhougo.chogumi.core.data.token.TokenStore
import io.github.touhougo.chogumi.core.model.WebSessionStatus
import io.github.touhougo.chogumi.core.network.OkHttpCustomizer
import io.github.touhougo.chogumi.core.network.userAgent
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.Files
import java.util.Collections
import javax.net.SocketFactory
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Interceptor
import okhttp3.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteCheckTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val testUa = userAgent("0.3.4")

    @After
    fun tearDown() = cancelAndAwait(listOf(scope))

    private fun newTokenStore(): TokenStore {
        val dir = Files.createTempDirectory("route-check-tokens").toFile()
        val store = PreferenceDataStoreFactory.create(scope = scope) { dir.resolve("tokens.preferences_pb") }
        return TokenStore(store)
    }

    private fun noNetwork(): OkHttpCustomizer = OkHttpCustomizer { builder ->
        builder.proxy(Proxy.NO_PROXY)
        builder.dns { host -> throw UnknownHostException("测试禁止外联：$host") }
    }

    private fun redirectToServer(server: MockWebServer, sockets: SocketFactory? = null): OkHttpCustomizer {
        val local = server.url("/").newBuilder().host(InetAddress.getLoopbackAddress().hostAddress!!).build()
        return OkHttpCustomizer { builder ->
            builder.proxy(Proxy.NO_PROXY)
            if (sockets != null) builder.socketFactory(sockets)
            builder.addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val rewritten = req.url.newBuilder()
                    .scheme(local.scheme)
                    .host(local.host)
                    .port(local.port)
                    .build()
                chain.proceed(req.newBuilder().url(rewritten).build())
            })
        }
    }

    @Test
    fun `四个站点各自使用实测端点与方法并携带应用 User-Agent`() = runBlocking {
        val end = RecordingEnd()
        val check = OkHttpRouteCheck(listOf(end), userAgent = testUa)

        CheckSite.entries.forEach { site ->
            val result = check.probe(site)
            assertTrue("$site 应返回 Ok：$result", result is SiteProbeResult.Ok && result.statusCode == 200 && result.millis >= 0)
        }

        val byHost = end.requests.associateBy { it.url.host }
        assertEquals("HEAD", byHost["bgm.tv"]?.method)
        assertEquals("https://bgm.tv/", byHost["bgm.tv"]?.url.toString())

        assertEquals("GET", byHost["api.bgm.tv"]?.method)
        assertEquals("https://api.bgm.tv/v0/episodes?subject_id=1&limit=1", byHost["api.bgm.tv"]?.url.toString())

        assertEquals("GET", byHost["next.bgm.tv"]?.method)
        assertEquals("https://next.bgm.tv/p1/channels/2/tags?limit=1", byHost["next.bgm.tv"]?.url.toString())

        assertEquals("HEAD", byHost["lain.bgm.tv"]?.method)
        assertEquals("https://lain.bgm.tv/pic/user/l/icon.jpg", byHost["lain.bgm.tv"]?.url.toString())

        end.requests.forEach { req ->
            assertEquals("每个探测请求都必须带应用 User-Agent", testUa, req.header("User-Agent"))
        }
    }

    @Test
    fun `MockWebServer 返回 200_302_403_429_500_502_522 时按状态码准确归类且不跟随跳转`() = runBlocking {
        val server = MockWebServer()
        server.start(InetAddress.getLoopbackAddress(), 0)
        try {
            val check = OkHttpRouteCheck(listOf(redirectToServer(server)), userAgent = testUa)

            server.enqueue(MockResponse(code = 200, body = """{"data":[]}"""))
            val ok200 = check.probe(CheckSite.API)
            assertTrue("200 应归为 Ok：$ok200", ok200 is SiteProbeResult.Ok && ok200.statusCode == 200 && ok200.millis >= 0)

            server.enqueue(MockResponse(code = 302, headers = okhttp3.Headers.headersOf("Location", "https://unreachable.example.invalid/")))
            val ok302 = check.probe(CheckSite.WEB)
            assertTrue("302 跳转也算可达且不跟随：$ok302", ok302 is SiteProbeResult.Ok && ok302.statusCode == 302)

            // HEAD 响应在 HTTP/1.1 中不含响应体；带 body 会破坏同一持久连接的后续帧
            server.enqueue(MockResponse(code = 403))
            val blocked403 = check.probe(CheckSite.WEB)
            assertTrue("403 应归为 Blocked：$blocked403", blocked403 is SiteProbeResult.Blocked && blocked403.statusCode == 403)

            server.enqueue(MockResponse(code = 429, body = "rate limited"))
            val blocked429 = check.probe(CheckSite.API)
            assertTrue("429 应归为 Blocked：$blocked429", blocked429 is SiteProbeResult.Blocked && blocked429.statusCode == 429)

            server.enqueue(MockResponse(code = 500, body = "internal error"))
            val err500 = check.probe(CheckSite.NEXT)
            assertTrue("500 应归为 ServerError：$err500", err500 is SiteProbeResult.ServerError && err500.statusCode == 500)

            server.enqueue(MockResponse(code = 502))
            val err502 = check.probe(CheckSite.WEB)
            assertTrue("502 应归为 ServerError：$err502", err502 is SiteProbeResult.ServerError && err502.statusCode == 502)

            server.enqueue(MockResponse(code = 522, body = "origin timed out"))
            val err522 = check.probe(CheckSite.NEXT)
            assertTrue("522 应归为 ServerError：$err522", err522 is SiteProbeResult.ServerError && err522.statusCode == 522)

            assertEquals("共 7 次探测，不跟随跳转也不重试", 7, server.requestCount)
        } finally {
            server.close()
        }

        // HTTP 407（需要代理认证）归类为 PROXY_UNAVAILABLE
        val proxyAuthRequired = OkHttpRouteCheck(
            listOf(noNetwork(), RecordingEnd { Response.Builder().code(407).message("Proxy Authentication Required") }),
            userAgent = testUa,
        )
        assertEquals(
            SiteProbeResult.NetworkFailed(NetworkFailureReason.PROXY_UNAVAILABLE),
            proxyAuthRequired.probe(CheckSite.WEB),
        )
    }

    @Test
    fun `网络异常按 DNS_TLS_超时_代理_直连与通用连接失败准确分类`() = runBlocking {
        suspend fun probeThrowing(error: IOException): SiteProbeResult {
            val failing = OkHttpCustomizer { builder -> builder.addInterceptor(Interceptor { throw error }) }
            return OkHttpRouteCheck(listOf(failing), userAgent = testUa).probe(CheckSite.WEB)
        }

        assertEquals(
            SiteProbeResult.NetworkFailed(NetworkFailureReason.DNS_FAILED),
            probeThrowing(UnknownHostException("bgm.tv")),
        )
        assertEquals(
            SiteProbeResult.NetworkFailed(NetworkFailureReason.TLS_FAILED),
            probeThrowing(SSLHandshakeException("handshake aborted")),
        )
        assertEquals(
            SiteProbeResult.NetworkFailed(NetworkFailureReason.TIMEOUT),
            probeThrowing(SocketTimeoutException("read timed out")),
        )
        assertEquals(
            SiteProbeResult.NetworkFailed(NetworkFailureReason.TIMEOUT),
            probeThrowing(InterruptedIOException("timeout")),
        )
        assertEquals(
            SiteProbeResult.NetworkFailed(NetworkFailureReason.CONNECTION_FAILED),
            probeThrowing(IOException("connection reset")),
        )

        // 代理开关开着但未连上：ProxyRouting 抛出 ProxyNotConnectedException（尾部加断网兜底，坏了也绝不外联）
        val proxyFallback = RecordingEnd()
        val proxyUnconnected = OkHttpRouteCheck(
            listOf(ProxyRouting { CoreRoute.ProxyUnavailable }, noNetwork(), proxyFallback),
            userAgent = testUa,
        )
        assertEquals(
            SiteProbeResult.NetworkFailed(NetworkFailureReason.PROXY_UNAVAILABLE),
            proxyUnconnected.probe(CheckSite.WEB),
        )
        assertTrue("代理未连上时请求不得放行", proxyFallback.requests.isEmpty())

        // 选了直连但核心未运行：DirectRouting 抛出 DirectCoreUnavailableException（尾部加断网兜底，坏了也绝不外联）
        val directFallback = RecordingEnd()
        val directStopped = OkHttpRouteCheck(
            listOf(DirectRouting { CoreRoute.Unavailable }, noNetwork(), directFallback),
            userAgent = testUa,
        )
        assertEquals(
            SiteProbeResult.NetworkFailed(NetworkFailureReason.DIRECT_UNAVAILABLE),
            directStopped.probe(CheckSite.WEB),
        )
        assertTrue("直连核心未运行时请求不得放行", directFallback.requests.isEmpty())
    }

    @Test
    fun `经不可达代理端口或代理返回 407 探测归类为 PROXY_UNAVAILABLE`() = runBlocking {
        val loopbackOnlyDns = OkHttpCustomizer { builder ->
            builder.dns { host ->
                val addr = InetAddress.getByName(host)
                if (!addr.isLoopbackAddress) throw UnknownHostException("测试禁止外联：$host")
                listOf(addr)
            }
        }
        // 1) 找一个确定未监听的本机端口模拟代理软件已退出
        val unusedPort = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        val deadProxy = ProxyServer(ProxyType.HTTP, InetAddress.getLoopbackAddress().hostAddress!!, unusedPort)
        val deadCheck = OkHttpRouteCheck(
            customizers = listOf(ProxyRouting { CoreRoute.Proxied(deadProxy) }, loopbackOnlyDns),
            userAgent = testUa,
        )
        assertEquals(SiteProbeResult.NetworkFailed(NetworkFailureReason.PROXY_UNAVAILABLE), deadCheck.probe(CheckSite.WEB))

        // 2) HTTP 代理对 CONNECT 返回 407（需要代理认证）同样归类为 PROXY_UNAVAILABLE
        val proxyServer = MockWebServer()
        proxyServer.start(InetAddress.getLoopbackAddress(), 0)
        try {
            proxyServer.enqueue(MockResponse(code = 407))
            val authProxy = ProxyServer(ProxyType.HTTP, InetAddress.getLoopbackAddress().hostAddress!!, proxyServer.port)
            val authProxyCheck = OkHttpRouteCheck(
                customizers = listOf(ProxyRouting { CoreRoute.Proxied(authProxy) }, loopbackOnlyDns),
                userAgent = testUa,
            )
            assertEquals(
                SiteProbeResult.NetworkFailed(NetworkFailureReason.PROXY_UNAVAILABLE),
                authProxyCheck.probe(CheckSite.WEB),
            )
        } finally {
            proxyServer.close()
        }
    }

    @Test
    fun `直连核心回报的上游错误与上游真实 502 正确区分`() = runBlocking {
        val core = CoreRoute.Core(CoreEndpoint(4242, "secret"))

        // 上游真实 502（不带 X-Chogumi-Proxy-Error）：必须原样识别为 ServerError(502)
        val upstream502 = OkHttpRouteCheck(
            listOf(DirectRouting { core }, RecordingEnd { Response.Builder().code(502).message("Bad Gateway") }),
            userAgent = testUa,
        )
        val real502 = upstream502.probe(CheckSite.NEXT)
        assertTrue("上游真实 502 必须归服务端异常：$real502", real502 is SiteProbeResult.ServerError && real502.statusCode == 502)

        // Go 核心回报上游超时 → TIMEOUT
        val coreTimeout = OkHttpRouteCheck(
            listOf(
                DirectRouting { core },
                RecordingEnd {
                    Response.Builder().code(502).message("Bad Gateway")
                        .header("X-Chogumi-Proxy-Error", "104.26.8.23:443: context deadline exceeded")
                },
            ),
            userAgent = testUa,
        )
        assertEquals(SiteProbeResult.NetworkFailed(NetworkFailureReason.TIMEOUT), coreTimeout.probe(CheckSite.API))

        // Go 核心回报 ECH / TLS 握手失败 → TLS_FAILED
        val coreEch = OkHttpRouteCheck(
            listOf(
                DirectRouting { core },
                RecordingEnd {
                    Response.Builder().code(502).message("Bad Gateway")
                        .header("X-Chogumi-Proxy-Error", "104.26.8.23:443: tls: server rejected ECH")
                },
            ),
            userAgent = testUa,
        )
        assertEquals(SiteProbeResult.NetworkFailed(NetworkFailureReason.TLS_FAILED), coreEch.probe(CheckSite.API))

        // Go 核心回报连接被重置等通用边缘故障 → DIRECT_UNAVAILABLE（且含 ech 子串的普通词不误判）
        val coreReset = OkHttpRouteCheck(
            listOf(
                DirectRouting { core },
                RecordingEnd {
                    Response.Builder().code(502).message("Bad Gateway")
                        .header("X-Chogumi-Proxy-Error", "104.26.8.23:443: read tcp: connection reset by peer")
                },
            ),
            userAgent = testUa,
        )
        assertEquals(SiteProbeResult.NetworkFailed(NetworkFailureReason.DIRECT_UNAVAILABLE), coreReset.probe(CheckSite.API))
    }

    @Test
    fun `登录态核对在 v0_me 返回 200_401_403_503 时准确区分且绝不清会话`() = runBlocking {
        val server = MockWebServer()
        server.start(InetAddress.getLoopbackAddress(), 0)
        try {
            val store = newTokenStore()
            val startedSession = store.beginSession("secret_access_token", "secret_refresh_token")
            val session = store.completeSession(startedSession, userId = 42, username = "alice")
            store.saveWebSession(session, StoredWebSession("sealed_cookie_blob"))

            val check = OkHttpRouteCheck(
                customizers = listOf(redirectToServer(server)),
                userAgent = testUa,
                credentials = TokenStoreDiagnosticCredentials(store) { WebSessionStatus.READY },
            )

            // 初始本机快照不发网络请求
            assertEquals(
                AuthCheckResult.LoggedIn(TokenCheckStatus.LocalPresent, WebSessionStatus.READY),
                check.localAuthStatus(),
            )
            assertEquals(0, server.requestCount)

            // 1) /v0/me 返回 200 → Valid，并核实发出了 Bearer 与 User-Agent
            server.enqueue(MockResponse(code = 200, body = """{"id":42,"username":"alice","nickname":"Alice"}"""))
            val validResult = check.checkAuth(SiteProbeResult.Ok(200, 50L))
            assertTrue(validResult is AuthCheckResult.LoggedIn && validResult.token is TokenCheckStatus.Valid && validResult.token.statusCode == 200)
            assertEquals(WebSessionStatus.READY, (validResult as AuthCheckResult.LoggedIn).webSession)

            val req200 = server.takeRequest()
            assertEquals("GET", req200.method)
            assertEquals("/v0/me", req200.url.encodedPath)
            assertEquals("Bearer secret_access_token", req200.headers["Authorization"])
            assertEquals(testUa, req200.headers["User-Agent"])

            // 2) /v0/me 返回 401 → Expired(401)，且 TokenStore 凭据与会话代次分毫不改
            server.enqueue(MockResponse(code = 401, body = """{"title":"Unauthorized","description":"expired"}"""))
            val expiredResult = check.checkAuth(SiteProbeResult.Ok(200, 48L))
            assertTrue(
                expiredResult is AuthCheckResult.LoggedIn &&
                    expiredResult.token is TokenCheckStatus.Expired &&
                    expiredResult.token.statusCode == 401,
            )
            assertEquals("401 不得清空或改动 TokenStore 会话", session, store.session())
            assertEquals("401 不得清除访问令牌", "secret_access_token", store.tokenFor(session))
            assertEquals("只发了一次 /v0/me，不触发刷新或重试", 2, server.requestCount)

            // 3) /v0/me 返回 403 → Error(statusCode = 403)，会话与令牌原样保留且不重试
            server.enqueue(MockResponse(code = 403, body = """{"title":"Forbidden"}"""))
            val forbiddenResult = check.checkAuth(SiteProbeResult.Ok(200, 45L))
            assertEquals(
                AuthCheckResult.LoggedIn(TokenCheckStatus.Error(statusCode = 403), WebSessionStatus.READY),
                forbiddenResult,
            )
            assertEquals("403 不得改动 TokenStore 会话", session, store.session())
            assertEquals("403 不得清除访问令牌", "secret_access_token", store.tokenFor(session))
            assertEquals("403 不得额外发请求", 3, server.requestCount)

            // 4) /v0/me 返回 503 → Error(statusCode = 503)，会话与令牌原样保留且不重试
            server.enqueue(MockResponse(code = 503, body = "service unavailable"))
            val unavailableResult = check.checkAuth(SiteProbeResult.Ok(200, 46L))
            assertEquals(
                AuthCheckResult.LoggedIn(TokenCheckStatus.Error(statusCode = 503), WebSessionStatus.READY),
                unavailableResult,
            )
            assertEquals("503 不得改动 TokenStore 会话", session, store.session())
            assertEquals("503 不得清除访问令牌", "secret_access_token", store.tokenFor(session))
            assertEquals("503 不得额外发请求", 4, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `api 探测失败或游客态时跳过 v0_me 请求_不额外打服务端`() = runBlocking {
        // 短路拦截 + 断网兜底：就算实现坏了也绝不会连到真实 api.bgm.tv
        val end = RecordingEnd()

        // 1) 游客态
        val guestStore = newTokenStore()
        val guestCheck = OkHttpRouteCheck(
            customizers = listOf(noNetwork(), end),
            userAgent = testUa,
            credentials = TokenStoreDiagnosticCredentials(guestStore) { WebSessionStatus.ABSENT },
        )
        assertEquals(AuthCheckResult.Guest, guestCheck.localAuthStatus())
        assertEquals(AuthCheckResult.Guest, guestCheck.checkAuth(SiteProbeResult.Ok(200, 30L)))
        assertTrue("游客态不得发网络请求", end.requests.isEmpty())

        // 2) 已登录但 api.bgm.tv 返回 502，且网页会话密钥不可解密
        val loggedStore = newTokenStore()
        loggedStore.completeSession(loggedStore.beginSession("tok_123"), userId = 9, username = "bob")
        val loggedCheck = OkHttpRouteCheck(
            customizers = listOf(noNetwork(), end),
            userAgent = testUa,
            credentials = TokenStoreDiagnosticCredentials(loggedStore) { WebSessionStatus.UNREADABLE },
        )
        val apiFailure = SiteProbeResult.ServerError(502, 210L)
        assertEquals(
            AuthCheckResult.LoggedIn(TokenCheckStatus.Skipped(apiFailure), WebSessionStatus.UNREADABLE),
            loggedCheck.checkAuth(apiFailure),
        )
        assertTrue("api 不可用时不得发 /v0/me", end.requests.isEmpty())
    }

    @Test
    fun `v0_me 核对途中登出不把旧账号结果归到当前状态_本机存储损坏返回 StorageError`() = runBlocking {
        // 1) /v0/me 途中使用户登出
        val store = newTokenStore()
        store.completeSession(store.beginSession("tok_logout"), userId = 11, username = "charlie")
        val logoutMidFlight = RecordingEnd {
            runBlocking { store.clear() }
            Response.Builder().code(200).message("OK")
        }
        val check = OkHttpRouteCheck(
            customizers = listOf(logoutMidFlight),
            userAgent = testUa,
            credentials = TokenStoreDiagnosticCredentials(store) { WebSessionStatus.ABSENT },
        )
        assertEquals("登出后应返回当前游客态而非旧账号 Valid", AuthCheckResult.Guest, check.checkAuth(SiteProbeResult.Ok(200, 20L)))

        // 2) 本机 DataStore 读盘失败
        val brokenStore = TokenStore(
            object : DataStore<Preferences> {
                override val data: Flow<Preferences> = flow { throw IOException("disk corrupted") }
                override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                    throw IOException("disk corrupted")
            },
        )
        val brokenCheck = OkHttpRouteCheck(
            customizers = listOf(noNetwork()),
            userAgent = testUa,
            credentials = TokenStoreDiagnosticCredentials(brokenStore) { WebSessionStatus.ABSENT },
        )
        assertEquals(AuthCheckResult.StorageError, brokenCheck.localAuthStatus())
        assertEquals(AuthCheckResult.StorageError, brokenCheck.checkAuth(SiteProbeResult.Ok(200, 15L)))
    }

    @Test
    fun `v0_me 在途发生同会话令牌刷新时丢弃旧 401 并用新令牌复核一次`() = runBlocking {
        val server = MockWebServer()
        server.start(InetAddress.getLoopbackAddress(), 0)
        try {
            val store = newTokenStore()
            val session = store.completeSession(
                store.beginSession("stale_token", "refresh_1"),
                userId = 42,
                username = "alice",
            )
            val seenAuth = Collections.synchronizedList(mutableListOf<String?>())
            server.dispatcher = object : mockwebserver3.Dispatcher() {
                override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                    val auth = request.headers["Authorization"]
                    seenAuth += auth
                    return when (auth) {
                        "Bearer stale_token" -> {
                            // 模拟另一路 API 并发触发了同一 AccountSession 的令牌刷新
                            assertTrue(runBlocking { store.refreshSession(session, "fresh_token", "refresh_2") })
                            MockResponse(code = 401, body = """{"title":"Unauthorized"}""")
                        }
                        "Bearer fresh_token" -> MockResponse(code = 200, body = """{"id":42,"username":"alice"}""")
                        else -> MockResponse(code = 500)
                    }
                }
            }
            val check = OkHttpRouteCheck(
                customizers = listOf(redirectToServer(server)),
                userAgent = testUa,
                credentials = TokenStoreDiagnosticCredentials(store) { WebSessionStatus.READY },
            )

            val result = check.checkAuth(SiteProbeResult.Ok(200, 30L))

            assertTrue("同会话令牌刷新后应丢弃旧 401 并以新令牌复核为 Valid：$result", result is AuthCheckResult.LoggedIn && result.token is TokenCheckStatus.Valid)
            assertEquals(WebSessionStatus.READY, (result as AuthCheckResult.LoggedIn).webSession)
            assertEquals(listOf("Bearer stale_token", "Bearer fresh_token"), seenAuth.toList())
            assertEquals("只读复核不得改动刷新后的会话与新令牌", session, store.session())
            assertEquals("fresh_token", store.tokenFor(session))
        } finally {
            server.close()
        }
    }

    @Test
    fun `v0_me 在途连续刷新或换号时有限回落_不发出新账号请求也不误报旧 401`() = runBlocking {
        // 1) 同会话在途连续刷新两次：最多复核两轮，不无限重试，回落 LocalPresent 而非误报旧 401
        val refreshStore = newTokenStore()
        val session = refreshStore.completeSession(
            refreshStore.beginSession("tok_1", "ref_1"),
            userId = 42,
            username = "alice",
        )
        val refreshEnd = RecordingEnd { req ->
            when (req.header("Authorization")) {
                "Bearer tok_1" -> runBlocking { refreshStore.refreshSession(session, "tok_2", "ref_2") }
                "Bearer tok_2" -> runBlocking { refreshStore.refreshSession(session, "tok_3", "ref_3") }
            }
            Response.Builder().code(401).message("Unauthorized")
        }
        val refreshCheck = OkHttpRouteCheck(
            customizers = listOf(noNetwork(), refreshEnd),
            userAgent = testUa,
            credentials = TokenStoreDiagnosticCredentials(refreshStore) { WebSessionStatus.READY },
        )
        assertEquals(
            AuthCheckResult.LoggedIn(TokenCheckStatus.LocalPresent, WebSessionStatus.READY),
            refreshCheck.checkAuth(SiteProbeResult.Ok(200, 25L)),
        )
        assertEquals(listOf("Bearer tok_1", "Bearer tok_2"), refreshEnd.requests.map { it.header("Authorization") })

        // 2) 在途切换为另一个账号：直接回落新账号本机未核对态，绝不在旧账号检查中带着新账号令牌发请求
        val switchStore = newTokenStore()
        switchStore.completeSession(switchStore.beginSession("tok_alice"), userId = 42, username = "alice")
        val switchEnd = RecordingEnd {
            runBlocking {
                switchStore.completeSession(switchStore.beginSession("tok_bob"), userId = 99, username = "bob")
            }
            Response.Builder().code(401).message("Unauthorized")
        }
        val switchCheck = OkHttpRouteCheck(
            customizers = listOf(noNetwork(), switchEnd),
            userAgent = testUa,
            credentials = TokenStoreDiagnosticCredentials(switchStore) { s ->
                if (s.userId == 99) WebSessionStatus.READY else WebSessionStatus.ABSENT
            },
        )
        assertEquals(
            AuthCheckResult.LoggedIn(TokenCheckStatus.LocalPresent, WebSessionStatus.READY),
            switchCheck.checkAuth(SiteProbeResult.Ok(200, 25L)),
        )
        assertEquals("换号后不得继续发新账号的 /v0/me", listOf("Bearer tok_alice"), switchEnd.requests.map { it.header("Authorization") })
    }

    @Test
    fun `新一轮清掉上一轮的连接_套接字不在调用方的线程上关`() = runBlocking {
        // 页面在主线程上开始新一轮；关一条 TLS 连接要写 close_notify，主线程上写套接字在 Android 上抛 NetworkOnMainThreadException
        val server = MockWebServer()
        server.start(InetAddress.getLoopbackAddress(), 0)
        try {
            server.enqueue(MockResponse(code = 200))
            server.enqueue(MockResponse(code = 200, body = """{"id":7}"""))
            val sockets = CloseRecordingSockets()
            val store = newTokenStore()
            store.completeSession(store.beginSession("tok_io"), userId = 7, username = "io_tester")
            val check = OkHttpRouteCheck(
                customizers = listOf(redirectToServer(server, sockets)),
                userAgent = testUa,
                credentials = TokenStoreDiagnosticCredentials(store) { WebSessionStatus.ABSENT },
            )
            assertTrue(check.probe(CheckSite.WEB) is SiteProbeResult.Ok)
            assertTrue(check.checkAuth(SiteProbeResult.Ok(200, 10L)) is AuthCheckResult.LoggedIn)

            val caller = Thread.currentThread()
            check.startRound()

            assertTrue("上一轮留下的连接被关掉", sockets.closedOn.isNotEmpty())
            sockets.closedOn.forEach { closedThread ->
                assertNotEquals("不得在调用方的线程上关套接字", caller, closedThread)
            }
        } finally {
            server.close()
        }
    }
}

/** 造普通套接字，记下每一个是在哪个线程上关的。 */
private class CloseRecordingSockets : SocketFactory() {
    val closedOn: MutableList<Thread> = Collections.synchronizedList(mutableListOf())

    override fun createSocket(): Socket = object : Socket() {
        override fun close() {
            if (!isClosed) closedOn += Thread.currentThread()
            super.close()
        }
    }

    override fun createSocket(host: String, port: Int): Socket = throw UnsupportedOperationException()

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = throw UnsupportedOperationException()

    override fun createSocket(host: InetAddress, port: Int): Socket = throw UnsupportedOperationException()

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        throw UnsupportedOperationException()
}
