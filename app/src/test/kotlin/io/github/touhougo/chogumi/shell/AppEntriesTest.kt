package io.github.touhougo.chogumi.shell

import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.model.AppFeatures
import io.github.touhougo.chogumi.core.model.MonoType
import io.github.touhougo.chogumi.core.model.SignedInAccount
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.TopicType
import io.github.touhougo.chogumi.core.ui.common.navigation.CommunityEntryRequests
import io.github.touhougo.chogumi.core.ui.common.navigation.CommunityPage
import io.github.touhougo.chogumi.core.ui.common.navigation.InboxRequests
import io.github.touhougo.chogumi.core.ui.common.navigation.ProgressEntryRequest
import io.github.touhougo.chogumi.core.ui.common.navigation.ProgressEntryRequests
import io.github.touhougo.chogumi.core.ui.common.navigation.Route
import io.github.touhougo.chogumi.core.ui.common.navigation.SettingsSection
import io.github.touhougo.chogumi.core.ui.common.navigation.TopLevelDestination
import io.github.touhougo.chogumi.core.ui.common.navigation.topLevelDestinationsFor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 每种路由都接上了页面，首页动态入口经社区动态请求跳往社区 tab，底栏不新增动态目的地。 */
class AppEntriesTest {

    private val samples: List<Route> = listOf(
        Route.Home,
        Route.Explore,
        Route.Progress,
        Route.Community,
        Route.Profile,
        Route.Login,
        Route.Calendar,
        Route.Settings,
        Route.SettingsPage(SettingsSection.APPEARANCE),
        Route.About,
        Route.GestureTour,
        Route.ProfileSettings,
        Route.Search(),
        Route.UserProfile("fixture_user"),
        Route.SubjectDetails(1),
        Route.SubjectRelations(1),
        Route.SubjectTopics(1),
        Route.Topic(TopicType.GROUP, 1),
        Route.Episode(1),
        Route.Group("boring"),
        Route.AllGroups,
        Route.MyTopics,
        Route.MutedGroups,
        Route.BlockedUsers,
        Route.SubjectReviews(1),
        Route.SubjectIndexes(1),
        Route.MonoDetails(MonoType.PERSON, 1),
        Route.MonoWorks(MonoType.CHARACTER, 1),
        Route.MonoRelations(MonoType.PERSON, 1),
        Route.PersonCharacters(1),
        Route.UserBlogs("fixture_user"),
        Route.BlogDetails(1),
        Route.UserIndexes("fixture_user", createdCount = 1, collectedCount = 2),
        Route.IndexDetails(1),
        Route.UserCareer(null, SubjectType.ANIME),
        Route.Dollars,
        Route.PmConversation(1),
        Route.PmWrite(),
    )

    @Test
    fun `样例覆盖全部路由`() {
        val all = Route::class.java.declaredClasses.filter { Route::class.java.isAssignableFrom(it) }.toSet()
        assertEquals(all, samples.map { it.javaClass }.toSet())
    }

    @Test
    fun `每种路由都有页面`() {
        val signedIn = appEntries(
            navigate = {},
            openTabRoot = {},
            goBack = {},
            account = SignedInAccount(userId = 1, username = "me"),
            progressEntryRequests = ProgressEntryRequests(),
            communityEntryRequests = CommunityEntryRequests(),
            inboxRequests = InboxRequests(),
            bottomPadding = { 0.dp },
        )
        assertEquals(emptyList(), samples.filter { runCatching { signedIn(it) }.isFailure }, "已登录下这些路由没有页面")

        val guest = appEntries(
            navigate = {},
            openTabRoot = {},
            goBack = {},
            account = null,
            progressEntryRequests = ProgressEntryRequests(),
            communityEntryRequests = CommunityEntryRequests(),
            inboxRequests = InboxRequests(),
            bottomPadding = { 0.dp },
        )
        assertEquals(emptyList(), samples.filter { runCatching { guest(it) }.isFailure }, "未登录下这些路由没有页面")
    }

    @Test
    fun `首页动态入口先登记社区动态页再切到社区第一层`() {
        val requests = CommunityEntryRequests()
        val openedRoots = mutableListOf<Route>()
        var pendingAtNavigation: CommunityPage? = null

        openCommunityFeed(requests) { route ->
            pendingAtNavigation = requests.pending.value
            openedRoots += route
        }

        assertEquals(CommunityPage.FEED, pendingAtNavigation)
        assertEquals(listOf<Route>(Route.Community), openedRoots)
        assertEquals(CommunityPage.FEED, requests.pending.value)
    }

    @Test
    fun `首页进度入口先登记目标分类再切到进度第一层`() {
        val requests = ProgressEntryRequests()
        val openedRoots = mutableListOf<Route>()
        var latestAtNavigation: ProgressEntryRequest? = null

        openProgress(requests, SubjectType.ANIME) { route ->
            latestAtNavigation = requests.latest.value
            openedRoots += route
        }

        assertEquals(ProgressEntryRequest(seq = 1, type = SubjectType.ANIME), latestAtNavigation)
        assertEquals(listOf<Route>(Route.Progress), openedRoots)
        assertEquals(ProgressEntryRequest(seq = 1, type = SubjectType.ANIME), requests.latest.value)
    }

    @Test
    fun `完整模式底栏保持五个目的地_专注模式隐藏社区`() {
        val full = topLevelDestinationsFor(AppFeatures(community = true, publicRatings = true, coverScores = true, friendMarks = true))
        assertEquals(5, full.size)
        assertTrue(TopLevelDestination.COMMUNITY in full)

        val focus = topLevelDestinationsFor(AppFeatures(community = false, publicRatings = true, coverScores = true, friendMarks = false))
        assertEquals(4, focus.size)
        assertFalse(TopLevelDestination.COMMUNITY in focus)
    }
}
