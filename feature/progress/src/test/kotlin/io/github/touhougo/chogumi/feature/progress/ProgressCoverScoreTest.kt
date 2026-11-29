package io.github.touhougo.chogumi.feature.progress

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.data.progress.CommitGate
import io.github.touhougo.chogumi.core.data.repository.FakeEpisodeDao
import io.github.touhougo.chogumi.core.data.repository.FakeEpisodeWatchStateDao
import io.github.touhougo.chogumi.core.data.repository.FakeSubjectDao
import io.github.touhougo.chogumi.core.data.repository.FakeSubjectSectionDao
import io.github.touhougo.chogumi.core.data.repository.FakeUserCollectionDao
import io.github.touhougo.chogumi.core.data.repository.TestPreferencesRepository
import io.github.touhougo.chogumi.core.data.repository.TestResources
import io.github.touhougo.chogumi.core.data.repository.WAIT_BUDGET_MS
import io.github.touhougo.chogumi.core.data.repository.testCollections
import io.github.touhougo.chogumi.core.data.repository.testNsfwFilter
import io.github.touhougo.chogumi.core.data.repository.testSubjectRepository
import io.github.touhougo.chogumi.core.data.repository.testTokenStore
import io.github.touhougo.chogumi.core.foundation.testing.testAppTime
import io.github.touhougo.chogumi.core.model.ExperienceMode
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.appFeatures
import io.github.touhougo.chogumi.core.network.api.CollectionApi
import io.github.touhougo.chogumi.core.network.api.NextApi
import io.github.touhougo.chogumi.core.network.api.SubjectApi
import io.github.touhougo.chogumi.core.ui.common.LocalAppFeatures
import io.github.touhougo.chogumi.core.ui.common.LocalPersonalCoverScores
import io.github.touhougo.chogumi.core.ui.common.navigation.ProgressEntryRequests
import io.github.touhougo.chogumi.core.ui.testing.PageSheetTestHost
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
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
 * 进度页封面分数角标随当前页排序档位切换：
 * - 按个人评分排序时画已打分条目的个人评分，受 [LocalPersonalCoverScores] 控制，不受公共评分与专注模式影响；
 * - 按公共评分排序时画公共评分，受 [LocalAppFeatures] 的公共评分与封面评分开关控制；
 * - 按最近操作等其余档位排序时不画封面分数角标。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-sw411dp-w411dp-h891dp")
class ProgressCoverScoreTest {

    @get:Rule(order = 0)
    val resources = TestResources()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val prefs = TestPreferencesRepository()

    @After
    fun tearDown() {
        prefs.close()
    }

    private fun awaitUi(condition: () -> Boolean) {
        compose.waitUntil(WAIT_BUDGET_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    }

    @Test
    fun `进度页按个人评分排序画个人评分角标_按公共评分排序画公共评分角标_按其余档位不画`() {
        val collectionsJson = """
            {"data":[
              {"subject_id":1,"subject_type":2,"type":3,"ep_status":2,"rate":9,"comment":"",
               "tags":[],"vol_status":0,"private":false,"updated_at":"2026-09-12T10:00:00+08:00",
               "subject":{"id":1,"type":2,"name":"高自评动画","name_cn":"高自评动画","short_summary":"",
                 "images":{"large":"","common":"","medium":"","small":"","grid":""},
                 "eps":12,"volumes":0,"collection_total":100,"score":7.4,"rank":0,"tags":[]}},
              {"subject_id":2,"subject_type":2,"type":3,"ep_status":1,"rate":0,"comment":"",
               "tags":[],"vol_status":0,"private":false,"updated_at":"2026-09-11T10:00:00+08:00",
               "subject":{"id":2,"type":2,"name":"未自评动画","name_cn":"未自评动画","short_summary":"",
                 "images":{"large":"","common":"","medium":"","small":"","grid":""},
                 "eps":12,"volumes":0,"collection_total":100,"score":8.6,"rank":0,"tags":[]}}
            ],"total":2,"limit":50,"offset":0}
        """.trimIndent()
        val emptyJson = """{"data":[],"total":0,"limit":50,"offset":0}"""
        val jsonHeaders = headersOf("Content-Type", ContentType.Application.Json.toString())

        val engine = MockEngine { request ->
            when {
                request.url.encodedPath.endsWith("/episodes") -> respond(emptyJson, HttpStatusCode.OK, jsonHeaders)
                request.url.parameters["subject_type"] == SubjectType.ANIME.value.toString() ->
                    respond(collectionsJson, HttpStatusCode.OK, jsonHeaders)
                else -> respond(emptyJson, HttpStatusCode.OK, jsonHeaders)
            }
        }
        val client = resources.apiClient(engine)
        val tokenStore = testTokenStore(scope = resources.scope).also { store ->
            runBlocking {
                val pending = store.beginSession("token")
                store.completeSession(pending, 7, "fixture_user")
            }
        }
        val subjectDao = FakeSubjectDao()
        val dao = FakeUserCollectionDao()
        val watchStateDao = FakeEpisodeWatchStateDao()
        val episodeDao = FakeEpisodeDao()
        val collectionRepo = testCollections(resources, CollectionApi(client), subjectDao, dao, tokenStore, watchStateDao, episodeDao)
        val subjectRepo = testSubjectRepository(
            resources,
            SubjectApi(client),
            NextApi(client),
            subjectDao,
            episodeDao,
            FakeSubjectSectionDao(),
            testNsfwFilter(resources),
            tokenStore = tokenStore,
        )
        val orchestrator = collectionRepo.progressOrchestrator(subjectRepo)
        val commitGate = CommitGate(open = true)
        val coordinator = collectionRepo.epTapCoordinator(orchestrator, resources.scope, { 0L }, commitGate::await)
        val vm = ProgressViewModel(
            collectionRepo.store,
            collectionRepo.observer,
            collectionRepo.watchStates,
            subjectRepo,
            coordinator,
            ProgressEntryRequests(),
            prefs.repository,
            collectionRepo.editing(subjectRepo, orchestrator),
            testAppTime(MutableStateFlow(1_760_000_000_000L)),
            Dispatchers.Default,
        )

        var features by mutableStateOf(
            appFeatures(ExperienceMode.FULL, showPublicRatings = true, showCoverScores = true, showFriendMarks = true),
        )
        var showPersonal by mutableStateOf(true)

        val koin = koinApplication {
            modules(module { viewModel { vm } })
        }
        try {
            compose.setContent {
                KoinIsolatedContext(koin) {
                    ChogumiTheme {
                        CompositionLocalProvider(
                            LocalAppFeatures provides features,
                            LocalPersonalCoverScores provides showPersonal,
                        ) {
                            PageSheetTestHost {
                                ProgressScreen(onSubjectClick = {})
                            }
                        }
                    }
                }
            }

            awaitUi { vm.uiState.value.opened && vm.uiState.value.collections.size == 2 }
            compose.waitForIdle()
            compose.onNodeWithText("高自评动画").assertIsDisplayed()
            compose.onNodeWithText("未自评动画").assertIsDisplayed()

            // 默认按最近操作排：不画封面分数角标
            compose.onAllNodesWithTag("subject_score_badge", useUnmergedTree = true).assertCountEquals(0)

            // 切到个人评分排序：只画已打分条目的整数分，未打分不画
            compose.onNodeWithContentDescription("排序", substring = true).performClick()
            compose.onNodeWithText("个人评分").performClick()
            awaitUi { vm.uiState.value.pageOrder.sort.name == "MY_RATING" }
            compose.waitForIdle()
            compose.onNodeWithText("★ 9", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("★ 7.4", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithText("★ 8.6", useUnmergedTree = true).assertDoesNotExist()
            compose.onAllNodesWithTag("subject_score_badge", useUnmergedTree = true).assertCountEquals(1)

            // 即使关闭公共评分与公共封面评分并开启专注模式，个人评分角标照常显示
            compose.runOnIdle {
                features = appFeatures(ExperienceMode.FOCUS, showPublicRatings = false, showCoverScores = false, showFriendMarks = false)
            }
            compose.waitForIdle()
            compose.onNodeWithText("★ 9", useUnmergedTree = true).assertIsDisplayed()

            // 关闭个人封面评分开关后隐藏，再打开恢复
            compose.runOnIdle { showPersonal = false }
            compose.waitForIdle()
            compose.onAllNodesWithTag("subject_score_badge", useUnmergedTree = true).assertCountEquals(0)
            compose.runOnIdle {
                showPersonal = true
                features = appFeatures(ExperienceMode.FULL, showPublicRatings = true, showCoverScores = true, showFriendMarks = true)
            }
            compose.waitForIdle()
            compose.onNodeWithText("★ 9", useUnmergedTree = true).assertIsDisplayed()

            // 切到公共评分排序：即使关闭个人封面评分开关，仍画公共评分角标
            compose.runOnIdle { showPersonal = false }
            compose.onNodeWithContentDescription("排序", substring = true).performClick()
            compose.onNodeWithText("公共评分").performClick()
            awaitUi { vm.uiState.value.pageOrder.sort.name == "PUBLIC_RATING" }
            compose.waitForIdle()
            compose.onNodeWithText("★ 8.6", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("★ 7.4", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("★ 9", useUnmergedTree = true).assertDoesNotExist()
            compose.onAllNodesWithTag("subject_score_badge", useUnmergedTree = true).assertCountEquals(2)

            // 关闭公共封面评分开关后隐藏
            compose.runOnIdle {
                features = appFeatures(ExperienceMode.FULL, showPublicRatings = true, showCoverScores = false, showFriendMarks = true)
            }
            compose.waitForIdle()
            compose.onAllNodesWithTag("subject_score_badge", useUnmergedTree = true).assertCountEquals(0)

            // 切回最近操作排序：即使两个开关都开，也不画封面分数角标
            compose.runOnIdle {
                showPersonal = true
                features = appFeatures(ExperienceMode.FULL, showPublicRatings = true, showCoverScores = true, showFriendMarks = true)
            }
            compose.onNodeWithContentDescription("排序", substring = true).performClick()
            compose.onNodeWithText("最近操作").performClick()
            awaitUi { vm.uiState.value.pageOrder.sort.name == "RECENT" }
            compose.waitForIdle()
            compose.onAllNodesWithTag("subject_score_badge", useUnmergedTree = true).assertCountEquals(0)
        } finally {
            vm.viewModelScope.cancel()
            koin.close()
        }
    }
}
