package io.github.touhougo.chogumi.feature.login

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.data.repository.cancelAndAwait
import io.github.touhougo.chogumi.core.data.repository.testAuthRepository
import io.github.touhougo.chogumi.core.data.repository.testTokenStore
import io.github.touhougo.chogumi.core.data.repository.testWebClient
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.network.AuthConfig
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 压在不同 tab 栈里的登录页是同一个登录页：从一处换到另一处，还是那张验证码，
 * 不会再开始一次网站登录、再要一张。每个导航页有自己的 ViewModelStore，这里用两个各自的存储冒充两个 tab 里的登录页。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh")
class LoginScreenSharedStateTest {
    @get:org.junit.Rule
    val resources = io.github.touhougo.chogumi.core.data.repository.TestResources()


    @get:Rule
    val compose = createComposeRule()

    /** 网站登录页被打开的次数（每次就是开始一次登录）与要过的验证码张数。 */
    private val loginPages = AtomicInteger()
    private val captchas = AtomicInteger()
    @Volatile private var loginPageUnreachable = false

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /** 一个导航页的 ViewModel 存储（同 rememberViewModelStoreNavEntryDecorator 给每页的那份）。 */
    private class EntryStore : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }

    private val entries = List(2) { EntryStore() }

    private val refreshLabel = ApplicationProvider.getApplicationContext<Context>().getString(R.string.login_captcha_refresh)

    private val repository = testAuthRepository(
        resources,
        client = resources.apiClient { request -> error("不该请求接口：${request.url}") },
        tokenStore = testTokenStore(scope),
        authConfig = AuthConfig("cid", "secret", "chogumi://oauth/callback"),
        scope = scope,
        webClient = testWebClient { request ->
            when (request.url.encodedPath) {
                "/login" -> {
                    loginPages.incrementAndGet()
                    if (loginPageUnreachable) throw java.io.IOException("connection reset")
                    respond(LOGIN_PAGE, HttpStatusCode.OK, headersOf(HttpHeaders.SetCookie, "chii_sid=s1; path=/"))
                }
                "/signup/captcha" -> {
                    captchas.incrementAndGet()
                    respond(CAPTCHA_IMAGE, HttpStatusCode.OK)
                }
                else -> error("不该打开网页：${request.url}")
            }
        },
    )

    @After
    fun tearDown() {
        entries.forEach { it.viewModelStore.clear() }
        cancelAndAwait(listOf(scope))
    }

    /** 屏上有一张能点了换的验证码（图到了才能点；到了就一直在）。 */
    private fun captchaShown(): Boolean = compose.onAllNodes(
        SemanticsMatcher("能换的验证码") { it.config.getOrNull(SemanticsActions.OnClick)?.label == refreshLabel },
    ).fetchSemanticsNodes().isNotEmpty()

    private fun startBrowserLogin(): String = requireNotNull(Url(runBlocking(Dispatchers.IO) { repository.buildAuthorizeUrl() }).parameters["state"])

    private fun deliverRefusal(state: String) {
        val jobs = scope.coroutineContext.job
        val before = jobs.children.toSet()
        repository.handleCallbackError("access_denied", state)
        runBlocking { jobs.children.filter { it !in before }.toList().forEach { it.join() } }
    }

    @Test
    fun 浏览器盖住登录页时不领取拒绝_回到原页显示真实提示() {
        val page = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        page.lifecycle.currentState = Lifecycle.State.RESUMED
        lateinit var login: LoginViewModel
        compose.setContent {
            ChogumiTheme {
                CompositionLocalProvider(LocalLifecycleOwner provides page) {
                    login = viewModel(viewModelStoreOwner = loginViewModelOwner()) { LoginViewModel(repository, NoDirectRoute) }
                    LoginScreen(login, onBack = {}, onNetworkClick = {}, onSettingsClick = {}, modifier = Modifier)
                }
            }
        }
        compose.waitUntil(WAIT_MS) { captchaShown() }
        val state = startBrowserLogin()
        compose.runOnIdle { page.lifecycle.currentState = Lifecycle.State.CREATED }
        deliverRefusal(state)
        compose.runOnIdle {
            assertNotNull("回调应留给恢复后的登录页", repository.loginError.value)
            assertNull(login.failures.current.value)
            page.lifecycle.currentState = Lifecycle.State.RESUMED
        }
        val text = ApplicationProvider.getApplicationContext<Context>().getString(R.string.failure_oauth_access_denied)
        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun 离开登录页之后到达的授权拒绝不留到下次进页() {
        var shown by mutableStateOf(true)
        lateinit var login: LoginViewModel
        compose.setContent {
            ChogumiTheme {
                if (shown) {
                    login = viewModel(viewModelStoreOwner = loginViewModelOwner()) { LoginViewModel(repository, NoDirectRoute) }
                    LoginScreen(login, onBack = { shown = false }, onNetworkClick = {}, onSettingsClick = {}, modifier = Modifier)
                }
            }
        }
        compose.waitUntil(WAIT_MS) { captchaShown() }
        val state = startBrowserLogin()
        compose.runOnIdle { shown = false }
        compose.waitForIdle()
        deliverRefusal(state)
        compose.runOnIdle { shown = true }
        compose.waitUntil(WAIT_MS) { captchaShown() }
        compose.runOnIdle { assertNull("重新进页不能接到已离开那一页的拒绝", login.failures.current.value?.text) }
    }

    @Test
    fun 从登录页打开设置期间到达的授权拒绝_返回登录页后仍显示提示() {
        var inSettings by mutableStateOf(false)
        lateinit var login: LoginViewModel
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.setContent {
            ChogumiTheme {
                if (!inSettings) {
                    login = viewModel(viewModelStoreOwner = loginViewModelOwner()) { LoginViewModel(repository, NoDirectRoute) }
                    LoginScreen(
                        login,
                        onBack = {},
                        onNetworkClick = {},
                        onSettingsClick = { inSettings = true },
                        modifier = Modifier,
                    )
                }
            }
        }
        compose.waitUntil(WAIT_MS) { captchaShown() }
        val state = startBrowserLogin()
        compose.onNodeWithContentDescription(context.getString(R.string.settings)).performClick()
        compose.waitForIdle()
        deliverRefusal(state)
        compose.runOnIdle {
            assertNotNull("临时打开设置页不应作废当次浏览器授权", repository.loginError.value)
            inSettings = false
        }
        val text = context.getString(R.string.failure_oauth_access_denied)
        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun 从验证码失败的登录页进网络设置恢复连通后返回_自动收起旧提示并重取验证码() {
        loginPageUnreachable = true
        var inNetwork by mutableStateOf(false)
        lateinit var login: LoginViewModel
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.setContent {
            ChogumiTheme {
                if (!inNetwork) {
                    login = viewModel(viewModelStoreOwner = loginViewModelOwner()) { LoginViewModel(repository, DirectRouteAvailable) }
                    LoginScreen(
                        login,
                        onBack = {},
                        onNetworkClick = { inNetwork = true },
                        onSettingsClick = {},
                        modifier = Modifier,
                    )
                }
            }
        }
        val unreachableText = context.getString(R.string.login_unreachable)
        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithText(unreachableText).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(context.getString(R.string.settings_network)).performClick()
        compose.waitForIdle()
        loginPageUnreachable = false
        compose.runOnIdle {
            assertNull("进入网络设置页应清掉上一轮直连提示", login.failures.current.value)
            inNetwork = false
        }
        compose.waitUntil("从网络设置返回后自动重取验证码", WAIT_MS) {
            captchaShown() && login.uiState.value.captcha is Load.Ready
        }
        assertEquals(1, captchas.get())
        compose.runOnIdle { assertNull(login.failures.current.value) }
    }

    @Test
    fun 换到另一处登录页_还是那张验证码_不再开始一次登录() {
        var shown by mutableIntStateOf(0)
        compose.setContent {
            ChogumiTheme {
                CompositionLocalProvider(LocalViewModelStoreOwner provides entries[shown]) {
                    key(shown) {
                        // 同 LoginScreen 取 ViewModel 的那一行，只是不经 Koin（单测里的 startKoin 会被编译插件当整图校验）
                        val viewModel = viewModel(viewModelStoreOwner = loginViewModelOwner()) { LoginViewModel(repository, NoDirectRoute) }
                        LoginScreen(viewModel, onBack = {}, onNetworkClick = {}, onSettingsClick = {}, modifier = Modifier)
                    }
                }
            }
        }
        compose.waitUntil(WAIT_MS) { captchaShown() }

        compose.runOnIdle { shown = 1 }
        compose.waitForIdle()
        // 另一处一出现验证码就看：各自一份状态时，它是自己又开了一次登录、要来第二张之后才出现的
        compose.waitUntil(WAIT_MS) { captchaShown() }

        assertEquals("开始登录的次数", 1, loginPages.get())
        assertEquals("要验证码的次数", 1, captchas.get())
    }

    private companion object {
        const val WAIT_MS = 10_000L

        val LOGIN_PAGE = """<form id="loginForm" method="post" action="/FollowTheRabbit"><input type="hidden" name="formhash" value="f0f0" /></form>"""

        val CAPTCHA_IMAGE = byteArrayOf(0x47, 0x49, 0x46, 0x38)
    }
}
