package io.github.touhougo.chogumi.feature.subjectdetails

import android.app.Application
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.data.repository.BlockedUsersFeed
import io.github.touhougo.chogumi.core.data.repository.CommentRepository
import io.github.touhougo.chogumi.core.data.repository.FakeCommentRepository
import io.github.touhougo.chogumi.core.data.repository.NoBlockedUsers
import io.github.touhougo.chogumi.core.data.repository.StillCommentSortStore
import io.github.touhougo.chogumi.core.data.repository.StillUserModeration
import io.github.touhougo.chogumi.core.data.repository.SubjectCommunityRepository
import io.github.touhougo.chogumi.core.data.repository.TestResources
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.model.BgmWeb
import io.github.touhougo.chogumi.core.model.CollectionType
import io.github.touhougo.chogumi.core.model.CommentSortStore
import io.github.touhougo.chogumi.core.model.CommentThreadBo
import io.github.touhougo.chogumi.core.model.EpisodeBo
import io.github.touhougo.chogumi.core.model.EpisodeThreadBo
import io.github.touhougo.chogumi.core.model.EpisodeType
import io.github.touhougo.chogumi.core.model.IndexBo
import io.github.touhougo.chogumi.core.model.IndexCategory
import io.github.touhougo.chogumi.core.model.IndexTarget
import io.github.touhougo.chogumi.core.model.PagedResult
import io.github.touhougo.chogumi.core.model.SlimBlogBo
import io.github.touhougo.chogumi.core.model.SubjectBo
import io.github.touhougo.chogumi.core.model.SubjectCollectorBo
import io.github.touhougo.chogumi.core.model.SubjectTopicBo
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.LocalIndexPicker
import io.github.touhougo.chogumi.core.ui.common.rememberLoginGate
import io.github.touhougo.chogumi.core.ui.composables.ScrollableModalSheet
import io.github.touhougo.chogumi.core.ui.testing.PageSheetTestHost
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinIsolatedContext
import org.koin.core.KoinApplication
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 单集抽屉头部的「更多」分组菜单：提供网页、分享、收录与展开为页面。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-w400dp-h900dp")
class EpisodeDetailSheetActionsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val resources = TestResources()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun showSheet(picked: MutableList<IndexTarget>, onOpenPage: () -> Unit): KoinApplication {
        val application = koinApplication {
            modules(
                module {
                    single<SubjectCommunityRepository> { EmptyCommunityRepository }
                    single<CommentRepository> { FakeCommentRepository(resources.scope) }
                    single<StillUserModeration> { StillUserModeration() }
                    single<BlockedUsersFeed> { NoBlockedUsers() }
                    single<CommentSortStore> { StillCommentSortStore() }
                    viewModel { params -> EpisodeCommentsViewModel(params.get(), get(), get(), get<StillUserModeration>(), get(), get()) }
                },
            )
        }
        composeRule.setContent {
            KoinIsolatedContext(application) {
                ChogumiTheme {
                    CompositionLocalProvider(
                        LocalIndexPicker provides { target, onDismiss ->
                            SideEffect {
                                picked += target
                                onDismiss()
                            }
                        },
                    ) {
                        PageSheetTestHost {
                            val gate = rememberLoginGate(isLoggedIn = true, onLogin = {})
                            ScrollableModalSheet(onDismiss = {}) {
                                EpisodeDetailSheet(
                                    episode = EPISODE,
                                    subject = SUBJECT,
                                    loginGate = gate,
                                    onOpenPage = onOpenPage,
                                    onUserClick = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        return application
    }

    @Test
    fun 单集抽屉头部菜单提供网页分享收录与展开为页面() {
        val picked = mutableListOf<IndexTarget>()
        var openPageCount = 0
        val application = showSheet(picked = picked, onOpenPage = { openPageCount++ })
        try {
            val moreLabel = app.getString(R.string.page_more)
            val webLabel = app.getString(R.string.page_more_web)
            val shareLabel = app.getString(R.string.page_more_share)
            val collectLabel = app.getString(R.string.page_more_collect)
            val openPageLabel = app.getString(R.string.episode_open_page)

            composeRule.onNodeWithContentDescription(moreLabel).performClick()
            composeRule.onNodeWithText(webLabel).assertIsDisplayed()
            composeRule.onNodeWithText(shareLabel).assertIsDisplayed()
            composeRule.onNodeWithText(collectLabel).assertIsDisplayed()
            composeRule.onNodeWithText(openPageLabel).assertIsDisplayed()

            composeRule.onNodeWithText(collectLabel).performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(IndexTarget(IndexCategory.EPISODE, EPISODE.id)), picked)

            composeRule.onNodeWithContentDescription(moreLabel).performClick()
            composeRule.onNodeWithText(shareLabel).performClick()
            val chooser = shadowOf(app).nextStartedActivity
            @Suppress("DEPRECATION")
            val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
            assertEquals("测试作品 12 最终话\n${BgmWeb.episode(EPISODE.id)}", send.getStringExtra(Intent.EXTRA_TEXT))

            composeRule.onNodeWithContentDescription(moreLabel).performClick()
            composeRule.onNodeWithText(openPageLabel).performClick()
            composeRule.waitForIdle()
            assertEquals(1, openPageCount)
        } finally {
            application.close()
        }
    }

    private object EmptyCommunityRepository : SubjectCommunityRepository {
        override suspend fun getComments(subjectId: Int, type: CollectionType?, limit: Int, offset: Int) = PagedResult(emptyList<CommentThreadBo>(), 0, null)
        override suspend fun getTopics(subjectId: Int, limit: Int, offset: Int) = PagedResult(emptyList<SubjectTopicBo>(), 0, null)
        override suspend fun getReviews(subjectId: Int, limit: Int, offset: Int) = PagedResult(emptyList<SlimBlogBo>(), 0, null)
        override suspend fun getIndexes(subjectId: Int, limit: Int, offset: Int) = PagedResult(emptyList<IndexBo>(), 0, null)
        override suspend fun getCollectors(subjectId: Int, type: CollectionType?, limit: Int, offset: Int) = PagedResult(emptyList<SubjectCollectorBo>(), 0, null)
        override suspend fun setCommentReaction(commentId: Int, value: Int?) = Outcome.Success(Unit)
        override suspend fun getEpisode(episodeId: Int): EpisodeThreadBo = error("unused")
        override suspend fun getEpisodeComments(episodeId: Int): List<CommentThreadBo> = emptyList()
        override suspend fun setEpisodeCommentReaction(commentId: Int, value: Int?) = Outcome.Success(Unit)
    }

    private companion object {
        val SUBJECT = SubjectBo(id = 8, type = SubjectType.ANIME, name = "Test Subject", nameCn = "测试作品")
        val EPISODE = EpisodeBo(
            id = 7654,
            subjectId = 8,
            type = EpisodeType.NORMAL,
            name = "Final Episode",
            nameCn = "最终话",
            sort = 12.0,
            airdate = "2026-09-28",
        )
    }
}
