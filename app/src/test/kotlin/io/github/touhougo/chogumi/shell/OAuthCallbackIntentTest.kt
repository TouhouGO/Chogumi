package io.github.touhougo.chogumi.shell

import android.app.Application
import android.content.Intent
import androidx.core.net.toUri
import io.github.touhougo.chogumi.core.data.repository.TestResources
import io.github.touhougo.chogumi.core.data.repository.testAuthRepository
import io.github.touhougo.chogumi.core.data.repository.testTokenStore
import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.OAuthError
import io.github.touhougo.chogumi.core.foundation.RejectReason
import io.github.touhougo.chogumi.core.network.AuthConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OAuthCallbackIntentTest {

    private val authConfig = AuthConfig("cid", "secret", "chogumi://oauth/callback")

    private fun appActivity(
        resources: TestResources,
    ): Pair<AppActivity, io.github.touhougo.chogumi.core.data.repository.AuthRepository> {
        val tokens = testTokenStore(resources.scope)
        val client = resources.apiClient { request ->
            when (request.url.encodedPath) {
                "/v0/me" -> respond(
                    """{"id":42,"username":"fixture_user","nickname":"Fixture User","user_group":10,"avatar":{"large":"","medium":"","small":""},"sign":""}""",
                    HttpStatusCode.OK,
                    headersOf("Content-Type", ContentType.Application.Json.toString()),
                )
                else -> respond("{}", HttpStatusCode.NotFound)
            }
        }
        val auth = testAuthRepository(resources, client, tokens, authConfig, resources.scope)
        val activity = AppActivity()
        activity.javaClass.getDeclaredField("authRepository\$delegate").apply { isAccessible = true }.set(activity, lazyOf(auth))
        activity.javaClass.getDeclaredField("authConfig\$delegate").apply { isAccessible = true }.set(activity, lazyOf(authConfig))
        return activity to auth
    }

    private suspend fun dispatch(activity: AppActivity, scopeJob: Job, url: String) {
        val before = scopeJob.children.toSet()
        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
        activity.javaClass.getDeclaredMethod("handleIntent", Intent::class.java).apply { isAccessible = true }.invoke(activity, intent)
        scopeJob.children.filter { it !in before }.toList().forEach { it.join() }
    }

    @Test
    fun `浏览器 OAuth 回调带 error 且 state 匹配时报告对应失败`() = runBlocking {
        val resources = TestResources()
        try {
            val (activity, auth) = appActivity(resources)
            val state = auth.buildAuthorizeUrl().substringAfter("state=")
            val scopeJob = resources.scope.coroutineContext[Job]!!

            dispatch(activity, scopeJob, "chogumi://oauth/callback?error=access_denied&state=$state")

            assertEquals(Failure.Http(403, OAuthError.ACCESS_DENIED), auth.loginError.value?.reason)
            assertFalse(auth.isLoggedIn.value)

            val stateWithFragment = auth.buildAuthorizeUrl().substringAfter("state=")
            dispatch(activity, scopeJob, "chogumi://oauth/callback?error=access_denied&state=$stateWithFragment#frag")
            assertEquals(Failure.Http(403, OAuthError.ACCESS_DENIED), auth.loginError.value?.reason)
        } finally {
            resources.close()
        }
    }

    @Test
    fun `伪造或缺少 state 的 error 回调不覆盖已登录会话_未登录时记为回调不匹配`() = runBlocking {
        val resources = TestResources()
        try {
            val (activity, auth) = appActivity(resources)
            auth.buildAuthorizeUrl()
            val scopeJob = resources.scope.coroutineContext[Job]!!

            dispatch(activity, scopeJob, "chogumi://oauth/callback?error=access_denied&state=forged")
            assertEquals(Failure.Rejected(RejectReason.LOGIN_CALLBACK_MISMATCH), auth.loginError.value?.reason)

            val validState = auth.buildAuthorizeUrl().substringAfter("state=")
            dispatch(activity, scopeJob, "chogumi://oauth/callback?error=access_denied")
            assertEquals(Failure.Rejected(RejectReason.LOGIN_CALLBACK_MISMATCH), auth.loginError.value?.reason)

            // 缺少 state 的回调没有消费掉有效 state，后续真回调仍生效
            dispatch(activity, scopeJob, "chogumi://oauth/callback?error=access_denied&state=$validState")
            assertEquals(Failure.Http(403, OAuthError.ACCESS_DENIED), auth.loginError.value?.reason)

            assertTrue(auth.loginWithToken("active-token"))
            dispatch(activity, scopeJob, "chogumi://oauth/callback?error=access_denied&state=forged")
            assertTrue(auth.isLoggedIn.value)
            assertNull(auth.loginError.value)
        } finally {
            resources.close()
        }
    }
}
