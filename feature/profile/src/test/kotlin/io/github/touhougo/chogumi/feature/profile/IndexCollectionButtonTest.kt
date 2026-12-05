package io.github.touhougo.chogumi.feature.profile

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.data.repository.BlockedUsersFeed
import io.github.touhougo.chogumi.core.data.repository.CommentRepository
import io.github.touhougo.chogumi.core.data.repository.ConcurrentRequestRecorder
import io.github.touhougo.chogumi.core.data.repository.FakeCommentRepository
import io.github.touhougo.chogumi.core.data.repository.IndexRepository
import io.github.touhougo.chogumi.core.data.repository.NoBlockedUsers
import io.github.touhougo.chogumi.core.data.repository.StillCommentSortStore
import io.github.touhougo.chogumi.core.data.repository.StillUserModeration
import io.github.touhougo.chogumi.core.data.repository.TestResources
import io.github.touhougo.chogumi.core.data.repository.WAIT_BUDGET_MS
import io.github.touhougo.chogumi.core.data.repository.testTokenStore
import io.github.touhougo.chogumi.core.data.repository.testWebSessionRepository
import io.github.touhougo.chogumi.core.data.web.TestWebSite
import io.github.touhougo.chogumi.core.model.CommentSortStore
import io.github.touhougo.chogumi.core.model.UserModeration
import io.github.touhougo.chogumi.core.network.api.IndexApi
import io.github.touhougo.chogumi.core.network.api.UserApi
import io.github.touhougo.chogumi.core.network.model.web.WebSession
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinIsolatedContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 目录详情顶栏收藏按钮显隐与网页兜底取消收藏接线（驱动真实 [IndexDetailsScreen]）：
 * 自己创建的目录无论是否已收藏都不显示收藏按钮；别人的目录随时显示收藏按钮，取消收藏遇 500 自动走网页会话兜底。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-w448dp-h900dp")
class IndexCollectionButtonTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val resources = TestResources()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val requests = ConcurrentRequestRecorder()

    @Volatile private var ownerUid = 1
    @Volatile private var collectedAt: Long? = null
    @Volatile private var collects = 0
    private lateinit var site: TestWebSite
    private lateinit var viewModel: IndexDetailsViewModel

    private fun indexJson(): String {
        val collectedField = collectedAt?.let { ""","collectedAt":$it""" }.orEmpty()
        return """
            {"id":1,"uid":$ownerUid,"type":0,"title":"测试目录","desc":"","private":false,"total":1,"replies":0,"collects":$collects,
             "stats":{"subject":{"anime":1}},"award":0,"createdAt":1700000000,"updatedAt":1700000000$collectedField}
        """.trimIndent()
    }

    private fun openScreen(): org.koin.core.KoinApplication {
        site = TestWebSite(userId = 1)
        val json = headersOf("Content-Type", ContentType.Application.Json.toString())
        val engine = MockEngine { request ->
            requests.record(request)
            when {
                request.method == HttpMethod.Get && request.url.encodedPath == "/p1/indexes/1" ->
                    respond(indexJson(), HttpStatusCode.OK, json)
                request.method == HttpMethod.Get && request.url.encodedPath == "/p1/indexes/1/related" ->
                    respond(ENTRIES_JSON, HttpStatusCode.OK, json)
                request.method == HttpMethod.Get && request.url.encodedPath == "/p1/indexes/1/comments" ->
                    respond("[]", HttpStatusCode.OK, json)
                request.method == HttpMethod.Put && request.url.encodedPath == "/p1/collections/indexes/1" -> {
                    collectedAt = 1_700_000_000L
                    collects += 1
                    respond("{}", HttpStatusCode.OK, json)
                }
                request.method == HttpMethod.Delete && request.url.encodedPath == "/p1/collections/indexes/1" -> {
                    // 模拟线上服务端 500，走网页会话取消并清空回读态
                    collectedAt = null
                    collects = (collects - 1).coerceAtLeast(0)
                    respond("{}", HttpStatusCode.InternalServerError, json)
                }
                else -> respond("{}", HttpStatusCode.NotFound, json)
            }
        }
        val client = resources.apiClient(engine)
        val tokenStore = testTokenStore(resources, userId = 1)
        val webSessions = testWebSessionRepository(tokenStore, resources.own(site.client))
        runBlocking { webSessions.save(tokenStore.session(), WebSession("chii_auth=c00k1e")) }
        val repository = IndexRepository(IndexApi(client), UserApi(client), tokenStore, webSessions)
        val application = koinApplication {
            modules(
                module {
                    single { repository }
                    single<CommentRepository> { FakeCommentRepository(resources.scope) }
                    single<UserModeration> { StillUserModeration() }
                    single<BlockedUsersFeed> { NoBlockedUsers() }
                    single<CommentSortStore> { StillCommentSortStore() }
                    viewModel { params -> IndexDetailsViewModel(params.get(), get(), get(), get(), get(), get()).also { viewModel = it } }
                },
            )
        }
        compose.setContent {
            KoinIsolatedContext(application) {
                ChogumiTheme {
                    IndexDetailsScreen(
                        indexId = 1,
                        isLoggedIn = true,
                        onLogin = {},
                        onBack = {},
                        onEntryClick = {},
                        onUserClick = {},
                    )
                }
            }
        }
        awaitUi { compose.onAllNodesWithText("测试条目").fetchSemanticsNodes().isNotEmpty() }
        return application
    }

    private fun awaitUi(condition: () -> Boolean) {
        compose.waitUntil(WAIT_BUDGET_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    }

    private fun collectDesc(collected: Boolean, count: Int): String {
        val state = context.getString(if (collected) R.string.collected else R.string.index_collect)
        val countLabel = context.getString(R.string.meta_collections, count)
        return context.getString(R.string.collect_action_desc, state, countLabel)
    }

    @Test
    fun `自己创建的未收藏目录不显示收藏按钮`() {
        ownerUid = 1
        collectedAt = null
        collects = 2
        val application = openScreen()
        try {
            compose.onNodeWithContentDescription(collectDesc(collected = false, count = 2)).assertDoesNotExist()
            compose.onNodeWithContentDescription(collectDesc(collected = true, count = 2)).assertDoesNotExist()
        } finally {
            application.close()
        }
    }

    @Test
    fun `自己创建的已误收藏目录同样不显示收藏按钮`() {
        ownerUid = 1
        collectedAt = 1_700_000_000L
        collects = 1
        val application = openScreen()
        try {
            compose.onNodeWithContentDescription(collectDesc(collected = true, count = 1)).assertDoesNotExist()
            compose.onNodeWithContentDescription(collectDesc(collected = false, count = 1)).assertDoesNotExist()
        } finally {
            application.close()
        }
    }

    @Test
    fun `别人的目录正常显示收藏按钮并可收藏与经网页兜底取消收藏`() {
        ownerUid = 2
        collectedAt = null
        collects = 3
        val application = openScreen()
        try {
            compose.onNodeWithContentDescription(collectDesc(collected = false, count = 3)).assertIsDisplayed().performClick()
            awaitUi {
                requests.toList().any { it.method == HttpMethod.Put && it.url.encodedPath == "/p1/collections/indexes/1" } &&
                    !viewModel.uiState.value.isCollectionLoading
            }
            compose.onNodeWithContentDescription(collectDesc(collected = true, count = 4))
                .assertIsDisplayed()
                .assertIsEnabled()
                .performClick()
            awaitUi { site.opened.isNotEmpty() && !viewModel.uiState.value.isCollectionLoading }
            compose.onNodeWithContentDescription(collectDesc(collected = false, count = 3))
                .assertIsDisplayed()
                .assertIsEnabled()
            assertEquals(null, viewModel.failures.current.value)
            assertEquals(
                listOf<Pair<String, String?>>("https://bgm.tv/index/1/erase_collect?gh=0a1b2c3d" to "chii_auth=c00k1e"),
                site.opened,
            )
        } finally {
            application.close()
        }
    }

    private companion object {
        val ENTRIES_JSON = """
            {"data":[{"id":11,"cat":0,"rid":0,"type":2,"sid":2,"order":0,"comment":"","award":"","createdAt":1,
              "subject":{"id":2,"name":"test","nameCN":"测试条目","type":2,"info":"","metaTags":[],
              "rating":{"rank":0,"count":[],"score":0,"total":0},"locked":false,"nsfw":false}}],"total":1}
        """.trimIndent()
    }
}
