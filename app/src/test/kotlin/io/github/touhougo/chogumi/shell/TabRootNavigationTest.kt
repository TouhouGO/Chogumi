package io.github.touhougo.chogumi.shell

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.ui.common.navigation.AppNavigator
import io.github.touhougo.chogumi.core.ui.common.navigation.CommunityEntryRequests
import io.github.touhougo.chogumi.core.ui.common.navigation.CommunityPage
import io.github.touhougo.chogumi.core.ui.common.navigation.PageSheetRegistry
import io.github.touhougo.chogumi.core.ui.common.navigation.ProgressEntryRequest
import io.github.touhougo.chogumi.core.ui.common.navigation.ProgressEntryRequests
import io.github.touhougo.chogumi.core.ui.common.navigation.Route
import io.github.touhougo.chogumi.core.ui.common.navigation.rememberAppNavigator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 带入口请求的跨 tab 跳转（首页去社区动态、首页去进度、外部通知去社区）在目标 tab 已压着子页时，
 * 必须清掉子页露出目标 tab 的第一层，而不是停在旧子页上。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class TabRootNavigationTest {

    @get:Rule
    val compose = createComposeRule()

    private fun mountNav(): () -> AppNavigator {
        lateinit var navigator: AppNavigator
        compose.setContent {
            navigator = rememberAppNavigator()
            val sheets = remember { PageSheetRegistry() }
            NavDisplay(
                entries = navigator.entries(
                    entryProvider = { key ->
                        val tag = "route:${key.javaClass.simpleName}"
                        NavEntry(key) { Text(tag, Modifier.testTag(tag)) }
                    },
                    sheets = sheets,
                ),
                onBack = navigator::goBack,
            )
        }
        compose.waitForIdle()
        return { navigator }
    }

    @Test
    fun `社区栈压着全部小组时_从首页点动态入口露出社区第一层并登记动态页`() {
        val getNavigator = mountNav()
        val requests = CommunityEntryRequests()

        compose.runOnIdle {
            val nav = getNavigator()
            nav.navigate(Route.Community)
            nav.navigate(Route.AllGroups)
            nav.navigate(Route.Home)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("route:Home").assertIsDisplayed()

        compose.runOnIdle { openCommunityFeed(requests, getNavigator()::openTabRoot) }
        compose.waitForIdle()

        val nav = getNavigator()
        assertEquals(Route.Community, nav.currentTab)
        assertTrue("目标社区 tab 必须回到第一层", nav.atTabRoot)
        assertEquals(CommunityPage.FEED, requests.pending.value)
        compose.onNodeWithTag("route:Community").assertIsDisplayed()
        compose.onNodeWithTag("route:AllGroups").assertDoesNotExist()
    }

    @Test
    fun `进度栈压着作品详情时_从首页点进度入口露出进度第一层并登记分类`() {
        val getNavigator = mountNav()
        val requests = ProgressEntryRequests()

        compose.runOnIdle {
            val nav = getNavigator()
            nav.navigate(Route.Progress)
            nav.navigate(Route.SubjectDetails(1))
            nav.navigate(Route.Home)
        }
        compose.waitForIdle()

        compose.runOnIdle { openProgress(requests, SubjectType.ANIME, getNavigator()::openTabRoot) }
        compose.waitForIdle()

        val nav = getNavigator()
        assertEquals(Route.Progress, nav.currentTab)
        assertTrue("目标进度 tab 必须回到第一层", nav.atTabRoot)
        assertEquals(ProgressEntryRequest(seq = 1, type = SubjectType.ANIME), requests.latest.value)
        compose.onNodeWithTag("route:Progress").assertIsDisplayed()
        compose.onNodeWithTag("route:SubjectDetails").assertDoesNotExist()
    }

    @Test
    fun `外部通知路由到社区时露出第一层_普通站内链接仍在当前tab压栈`() {
        val getNavigator = mountNav()

        // 场景一：当前在首页，社区栈压着全部小组
        compose.runOnIdle {
            val nav = getNavigator()
            nav.navigate(Route.Community)
            nav.navigate(Route.AllGroups)
            nav.navigate(Route.Home)
        }
        compose.waitForIdle()

        compose.runOnIdle { openLinkRoute(getNavigator(), Route.Community) }
        compose.waitForIdle()
        assertEquals(Route.Community, getNavigator().currentTab)
        assertTrue("通知切到社区必须露出第一层", getNavigator().atTabRoot)
        compose.onNodeWithTag("route:Community").assertIsDisplayed()
        compose.onNodeWithTag("route:AllGroups").assertDoesNotExist()

        // 场景二：当前已在社区子页上，再次收到社区通知也回到第一层
        compose.runOnIdle { getNavigator().navigate(Route.AllGroups) }
        compose.waitForIdle()
        compose.onNodeWithTag("route:AllGroups").assertIsDisplayed()

        compose.runOnIdle { openLinkRoute(getNavigator(), Route.Community) }
        compose.waitForIdle()
        assertTrue("已在社区子页上收到通知也必须回到第一层", getNavigator().atTabRoot)
        compose.onNodeWithTag("route:Community").assertIsDisplayed()
        compose.onNodeWithTag("route:AllGroups").assertDoesNotExist()

        // 场景三：普通站内链接仍在当前 tab 压栈
        compose.runOnIdle { openLinkRoute(getNavigator(), Route.SubjectDetails(99)) }
        compose.waitForIdle()
        assertEquals(Route.Community, getNavigator().currentTab)
        compose.onNodeWithTag("route:SubjectDetails").assertIsDisplayed()
    }
}
