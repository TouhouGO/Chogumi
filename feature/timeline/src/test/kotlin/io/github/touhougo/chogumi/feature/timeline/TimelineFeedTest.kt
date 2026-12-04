package io.github.touhougo.chogumi.feature.timeline

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.common.paging.PagedList
import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.model.TimelineItemBo
import io.github.touhougo.chogumi.core.model.TimelineTargetBo
import io.github.touhougo.chogumi.core.reader.TimelineFilter
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 社区动态页签的筛选行：登录与游客各自的范围可用性、类别筛选菜单，以及加载和失败态不藏筛选行。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh")
class TimelineFeedTest {

    @get:Rule
    val compose = createComposeRule()

    private var isLoggedIn by mutableStateOf(true)
    private var scope by mutableStateOf(FeedScope.FRIENDS)
    private var filter by mutableStateOf(TimelineFilter.ALL)
    private var feed by mutableStateOf(PagedList<TimelineItemBo>(isLoading = false, nextOffset = null))
    private val scopeSelections = mutableListOf<FeedScope>()
    private val filterSelections = mutableListOf<TimelineFilter>()

    private fun show() {
        compose.setContent {
            ChogumiTheme {
                TimelineFeedContent(
                    isLoggedIn = isLoggedIn,
                    scope = scope,
                    onSelectScope = {
                        scopeSelections += it
                        scope = it
                    },
                    filter = filter,
                    onSelectFilter = {
                        filterSelections += it
                        filter = it
                    },
                    state = feed,
                    scanning = false,
                    paused = false,
                    onRefresh = {},
                    onUser = {},
                    onSubject = {},
                    onOpen = {},
                    onDelete = {},
                    onLoadMore = {},
                    onRetry = {},
                )
            }
        }
    }

    @Test
    fun `已登录默认选中好友_点击全站切换范围并可选类别`() {
        show()
        compose.onNodeWithText("好友").assertIsDisplayed().assertIsEnabled().assertIsSelected()
        compose.onNodeWithText("全站").assertIsDisplayed().assertIsEnabled().assertIsNotSelected()
        compose.onNodeWithText("全部").assertIsDisplayed()

        compose.onNodeWithText("全站").performClick()
        compose.onNodeWithText("全站").assertIsSelected()
        compose.onNodeWithText("好友").assertIsNotSelected()
        assertEquals(listOf(FeedScope.ALL), scopeSelections)

        compose.onNodeWithText("全部").performClick()
        compose.onNodeWithText("吐槽").performClick()
        assertEquals(listOf(TimelineFilter.STATUS), filterSelections)
    }

    @Test
    fun `未登录强制停在全站且禁用好友芯片`() {
        isLoggedIn = false
        scope = FeedScope.FRIENDS
        show()

        compose.onNodeWithText("好友").assertIsDisplayed().assertIsNotEnabled().assertIsNotSelected()
        compose.onNodeWithText("全站").assertIsDisplayed().assertIsEnabled().assertIsSelected()
        compose.onNodeWithText("好友").performClick()
        assertEquals(emptyList<FeedScope>(), scopeSelections)
    }

    @Test
    fun `加载失败时筛选行仍留在顶部以便切换范围`() {
        feed = PagedList(isLoading = false, error = Failure.Offline, nextOffset = null)
        show()

        compose.onNodeWithText("好友").assertIsDisplayed()
        compose.onNodeWithText("全站").assertIsDisplayed()
        compose.onNodeWithText("全部").assertIsDisplayed()
        compose.onNodeWithText("网络连接失败，请检查网络").assertIsDisplayed()
    }

    @Test
    fun `好友与全站页脚都停在待续取时_切换范围各自触发续取`() {
        val item = TimelineItemBo(
            id = 1L,
            uid = 1,
            user = null,
            cat = 4,
            type = 2,
            createdAt = 0L,
            text = "",
            targets = listOf(TimelineTargetBo(title = "目标", url = "")),
        )
        val friendsFeed = PagedList(items = listOf(item), isLoading = false, nextOffset = 20)
        val allFeed = PagedList(items = listOf(item), isLoading = false, nextOffset = 20)
        val loadMoreScopes = mutableListOf<FeedScope>()
        compose.setContent {
            ChogumiTheme {
                TimelineFeedContent(
                    isLoggedIn = true,
                    scope = scope,
                    onSelectScope = { scope = it },
                    filter = TimelineFilter.ALL,
                    onSelectFilter = {},
                    state = if (scope == FeedScope.FRIENDS) friendsFeed else allFeed,
                    scanning = false,
                    paused = false,
                    onRefresh = {},
                    onUser = {},
                    onSubject = {},
                    onOpen = {},
                    onDelete = {},
                    onLoadMore = { loadMoreScopes += scope },
                    onRetry = {},
                )
            }
        }
        compose.waitForIdle()
        assertEquals(listOf(FeedScope.FRIENDS), loadMoreScopes)

        compose.onNodeWithText("全站").performClick()
        compose.waitForIdle()
        assertEquals(listOf(FeedScope.FRIENDS, FeedScope.ALL), loadMoreScopes)
    }
}
