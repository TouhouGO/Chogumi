package io.github.touhougo.chogumi.feature.progress

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import io.github.touhougo.chogumi.core.data.repository.cancelAndAwait
import io.github.touhougo.chogumi.core.data.repository.testCollections
import io.github.touhougo.chogumi.core.data.repository.testNsfwFilter
import io.github.touhougo.chogumi.core.data.repository.testSubjectRepository
import io.github.touhougo.chogumi.core.data.repository.testTokenStore
import io.github.touhougo.chogumi.core.foundation.testing.testAppTime
import io.github.touhougo.chogumi.core.model.ExperienceMode
import io.github.touhougo.chogumi.core.model.ProgressSort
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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    private fun cancelAndAwaitOnMainLooper(vararg scopes: CoroutineScope) {
        val future = CompletableFuture.runAsync { cancelAndAwait(scopes.asList()) }
        while (!future.isDone) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.yield()
        }
        future.get(WAIT_BUDGET_MS, TimeUnit.MILLISECONDS)
    }

    private fun SemanticsNode.collectTexts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            children.flatMap { it.collectTexts() }

    private fun displayedBadgeTexts(): List<String> {
        val badges = compose.onAllNodesWithTag("subject_score_badge", useUnmergedTree = true)
        val count = badges.fetchSemanticsNodes().size
        return (0 until count)
            .filter { badges[it].isDisplayed() }
            .flatMap { index -> badges[index].fetchSemanticsNode().collectTexts() }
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
            awaitUi { vm.uiState.value.collections.map { it.subjectId } == listOf(1, 2) && vm.uiState.value.pageOrder.sort == ProgressSort.MY_RATING }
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
            awaitUi { vm.uiState.value.collections.map { it.subjectId } == listOf(2, 1) && vm.uiState.value.pageOrder.sort == ProgressSort.PUBLIC_RATING }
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
            awaitUi { vm.uiState.value.collections.map { it.subjectId } == listOf(1, 2) && vm.uiState.value.pageOrder.sort == ProgressSort.RECENT }
            compose.waitForIdle()
            compose.onAllNodesWithTag("subject_score_badge", useUnmergedTree = true).assertCountEquals(0)
        } finally {
            cancelAndAwaitOnMainLooper(vm.viewModelScope)
            koin.close()
        }
    }

    @Test
    fun `重排在途时封面角标不早于列表重排出现_关掉公共评分偏好自动退回最近操作并跨分类页同步`() {
        runBlocking { prefs.repository.setProgressDefaultType(SubjectType.ANIME) }
        val animeJson = """
            {"data":[
              {"subject_id":1,"subject_type":2,"type":3,"ep_status":2,"rate":0,"comment":"",
               "tags":[],"vol_status":0,"private":false,"updated_at":"2026-09-12T10:00:00+08:00",
               "subject":{"id":1,"type":2,"name":"近期未自评动画","name_cn":"近期未自评动画","short_summary":"",
                 "images":{"large":"","common":"","medium":"","small":"","grid":""},
                 "eps":12,"volumes":0,"collection_total":100,"score":7.4,"rank":0,"tags":[]}},
              {"subject_id":2,"subject_type":2,"type":3,"ep_status":1,"rate":9,"comment":"",
               "tags":[],"vol_status":0,"private":false,"updated_at":"2026-09-11T10:00:00+08:00",
               "subject":{"id":2,"type":2,"name":"高分动画","name_cn":"高分动画","short_summary":"",
                 "images":{"large":"","common":"","medium":"","small":"","grid":""},
                 "eps":12,"volumes":0,"collection_total":100,"score":8.6,"rank":0,"tags":[]}}
            ],"total":2,"limit":50,"offset":0}
        """.trimIndent()
        val bookJson = """
            {"data":[
              {"subject_id":3,"subject_type":1,"type":3,"ep_status":4,"rate":8,"comment":"",
               "tags":[],"vol_status":1,"private":false,"updated_at":"2026-09-10T10:00:00+08:00",
               "subject":{"id":3,"type":1,"name":"高自评书籍","name_cn":"高自评书籍","short_summary":"",
                 "images":{"large":"","common":"","medium":"","small":"","grid":""},
                 "eps":20,"volumes":3,"collection_total":80,"score":8.1,"rank":0,"tags":[]}}
            ],"total":1,"limit":50,"offset":0}
        """.trimIndent()
        val emptyJson = """{"data":[],"total":0,"limit":50,"offset":0}"""
        val jsonHeaders = headersOf("Content-Type", ContentType.Application.Json.toString())

        val engine = MockEngine { request ->
            when {
                request.url.encodedPath.endsWith("/episodes") -> respond(emptyJson, HttpStatusCode.OK, jsonHeaders)
                request.url.parameters["subject_type"] == SubjectType.ANIME.value.toString() ->
                    respond(animeJson, HttpStatusCode.OK, jsonHeaders)
                request.url.parameters["subject_type"] == SubjectType.BOOK.value.toString() ->
                    respond(bookJson, HttpStatusCode.OK, jsonHeaders)
                else -> respond(emptyJson, HttpStatusCode.OK, jsonHeaders)
            }
        }
        val executor = Executors.newSingleThreadExecutor()
        val worker = executor.asCoroutineDispatcher()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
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
            worker,
        )

        val initialFeatures = appFeatures(
            ExperienceMode.FULL,
            showPublicRatings = true,
            showCoverScores = true,
            showFriendMarks = true,
        )
        val koin = koinApplication {
            modules(module { viewModel { vm } })
        }
        try {
            compose.setContent {
                val features by prefs.repository.appFeatures.collectAsStateWithLifecycle(initialValue = initialFeatures)
                KoinIsolatedContext(koin) {
                    ChogumiTheme {
                        CompositionLocalProvider(
                            LocalAppFeatures provides features,
                            LocalPersonalCoverScores provides true,
                        ) {
                            PageSheetTestHost {
                                ProgressScreen(onSubjectClick = {})
                            }
                        }
                    }
                }
            }

            awaitUi {
                !vm.uiState.value.isLoading &&
                    vm.uiState.value.collections.map { it.subjectId } == listOf(1, 2)
            }
            compose.waitForIdle()
            compose.onAllNodesWithTag("subject_score_badge", useUnmergedTree = true).assertCountEquals(0)

            // 挂住后台重排线程，切到「个人评分」：菜单选择已生效，但旧列表尚未重排完之前绝不能提前画出封面角标
            executor.execute {
                entered.countDown()
                release.await()
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            compose.onNodeWithContentDescription("排序", substring = true).performClick()
            compose.onNodeWithText("个人评分").performClick()
            awaitUi { vm.uiState.value.pageOrder.sort == ProgressSort.MY_RATING }
            compose.waitForIdle()
            assertEquals(listOf(1, 2), vm.uiState.value.collections.map { it.subjectId })
            compose.onAllNodesWithTag("subject_score_badge", useUnmergedTree = true).assertCountEquals(0)

            // 放行重排线程：列表顺序翻转为 [2, 1]，同拍显示「★ 9」
            release.countDown()
            awaitUi { vm.uiState.value.collections.map { it.subjectId } == listOf(2, 1) }
            compose.waitForIdle()
            assertEquals(listOf("★ 9"), displayedBadgeTexts())

            // 切换到「书籍」分类页：同一排序档位（个人评分）跨分类页同步，显示书籍个人评分角标「★ 8」
            compose.onNodeWithText("书籍").performClick()
            awaitUi {
                !vm.uiState.value.isLoading &&
                    vm.uiState.value.collections.map { it.subjectId } == listOf(3)
            }
            compose.waitForIdle()
            val bookTitles = compose.onAllNodesWithText("高自评书籍")
            assertTrue((0 until bookTitles.fetchSemanticsNodes().size).any { bookTitles[it].isDisplayed() })
            assertEquals(listOf("★ 8"), displayedBadgeTexts())

            // 切回「动画」页并选「公共评分」：列表按 [2, 1] 排并显示公共评分角标
            compose.onNodeWithText("动画").performClick()
            awaitUi { vm.uiState.value.collections.map { it.subjectId } == listOf(2, 1) }
            compose.onNodeWithContentDescription("排序", substring = true).performClick()
            compose.onNodeWithText("公共评分").performClick()
            awaitUi {
                vm.uiState.value.pageOrders[vm.uiState.value.selectedSubjectType].sort == ProgressSort.PUBLIC_RATING
            }
            compose.waitForIdle()
            assertEquals(listOf("★ 8.6", "★ 7.4"), displayedBadgeTexts())

            // 关闭公共评分偏好：自动退回「最近操作」顺序 [1, 2] 并收起角标；重新打开后恢复「公共评分」顺序 [2, 1] 与角标
            runBlocking { prefs.repository.setShowPublicRatings(false) }
            awaitUi {
                vm.uiState.value.pageOrders[vm.uiState.value.selectedSubjectType].sort == ProgressSort.RECENT &&
                    vm.uiState.value.collections.map { it.subjectId } == listOf(1, 2)
            }
            compose.waitForIdle()
            compose.onAllNodesWithTag("subject_score_badge", useUnmergedTree = true).assertCountEquals(0)

            runBlocking { prefs.repository.setShowPublicRatings(true) }
            awaitUi {
                vm.uiState.value.pageOrders[vm.uiState.value.selectedSubjectType].sort == ProgressSort.PUBLIC_RATING &&
                    vm.uiState.value.collections.map { it.subjectId } == listOf(2, 1)
            }
            compose.waitForIdle()
            assertEquals(listOf("★ 8.6", "★ 7.4"), displayedBadgeTexts())
        } finally {
            release.countDown()
            cancelAndAwaitOnMainLooper(vm.viewModelScope)
            worker.close()
            koin.close()
        }
    }
}
