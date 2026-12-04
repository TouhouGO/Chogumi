package io.github.touhougo.chogumi.feature.community

import androidx.lifecycle.viewModelScope
import io.github.touhougo.chogumi.core.data.repository.CommunityRepository
import io.github.touhougo.chogumi.core.data.repository.FakeMutedGroupDao
import io.github.touhougo.chogumi.core.data.repository.GroupMuteRepository
import io.github.touhougo.chogumi.core.data.repository.GroupRepository
import io.github.touhougo.chogumi.core.data.repository.NoBlockedUsers
import io.github.touhougo.chogumi.core.data.repository.TestMain
import io.github.touhougo.chogumi.core.data.repository.awaitUntil
import io.github.touhougo.chogumi.core.data.repository.fixedViewer
import io.github.touhougo.chogumi.core.foundation.AppClock
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.model.CommunityTopicBo
import io.github.touhougo.chogumi.core.model.GroupBo
import io.github.touhougo.chogumi.core.model.GroupFeedCursor
import io.github.touhougo.chogumi.core.model.GroupFeedPage
import io.github.touhougo.chogumi.core.model.GroupSummaryBo
import io.github.touhougo.chogumi.core.model.GroupTopicScope
import io.github.touhougo.chogumi.core.model.PagedResult
import io.github.touhougo.chogumi.core.model.RakuenFilter
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.navigation.CommunityEntryRequests
import io.github.touhougo.chogumi.core.ui.common.navigation.CommunityPage
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** 社区页顶部的三页与经 [CommunityEntryRequests] 跳进「动态」页签的状态流转。 */
class CommunityFeedTabTest {

    private val main = TestMain()
    private var viewModel: CommunityViewModel? = null

    @BeforeTest
    fun setUp() {
        main.install()
    }

    @AfterTest
    fun tearDown() {
        main.uninstall(listOfNotNull(viewModel?.viewModelScope))
    }

    private val community = object : CommunityRepository {
        override suspend fun getGroupFeed(scope: GroupTopicScope?, cursor: GroupFeedCursor): GroupFeedPage = error("不该拉小组帖")
        override suspend fun getRakuen(filter: RakuenFilter, offset: Int): PagedResult<CommunityTopicBo> = error("不该拉超展开")
        override suspend fun getMyTopics(scope: GroupTopicScope, offset: Int): PagedResult<CommunityTopicBo> = error("不该拉我的帖子")
    }

    private val groups = object : GroupRepository {
        override suspend fun getGroup(name: String): GroupBo = error("不该拉小组")
        override suspend fun getTopics(name: String, offset: Int): PagedResult<CommunityTopicBo> = error("不该拉小组帖")
        override suspend fun getAllGroups(offset: Int): PagedResult<GroupSummaryBo> = error("不该拉全部小组")
        override suspend fun getJoinedGroups(): List<GroupSummaryBo> = error("不该拉加入小组")
        override suspend fun createTopic(name: String, title: String, content: String, turnstileToken: String): Outcome<Int> = error("不该发帖")
        override suspend fun setJoined(name: String, joined: Boolean): Outcome<GroupBo> = error("不该改加入状态")
        override val pinned: Flow<Load<List<String>>> = flowOf(Load.Ready(emptyList()))
        override suspend fun setPinned(name: String, pinned: Boolean) = Unit
    }

    private suspend fun createViewModel(entryRequests: CommunityEntryRequests): CommunityViewModel = withContext(main.dispatcher) {
        CommunityViewModel(
            community,
            groups,
            GroupMuteRepository(FakeMutedGroupDao(), fixedViewer()),
            AppClock { 0 },
            NoBlockedUsers(),
            entryRequests,
        ).also { viewModel = it }
    }

    @Test
    fun `社区顶部页签依次为小组超展开动态`() {
        assertEquals(
            listOf(R.string.community_page_groups, R.string.community_page_rakuen, R.string.timeline_title),
            CommunityPage.entries.map { it.labelRes },
        )
    }

    @Test
    fun `建页前已发动态入口请求时直接落到动态页且消费请求`() = runBlocking {
        val requests = CommunityEntryRequests()
        requests.open(CommunityPage.FEED)

        val vm = createViewModel(requests)

        assertEquals(CommunityPage.FEED, vm.uiState.value.page)
        assertNull(requests.pending.value)
    }

    @Test
    fun `社区页已在小组页时收到动态入口请求切到动态并只消费一次`() = runBlocking {
        val requests = CommunityEntryRequests()
        val vm = createViewModel(requests)
        assertEquals(CommunityPage.GROUPS, vm.uiState.value.page)

        requests.open(CommunityPage.FEED)
        awaitUntil("切到动态页并清掉待处理请求") {
            vm.uiState.value.page == CommunityPage.FEED && requests.pending.value == null
        }

        withContext(main.dispatcher) { vm.selectPage(CommunityPage.GROUPS) }
        assertEquals(CommunityPage.GROUPS, vm.uiState.value.page)
        assertNull(requests.pending.value)

        requests.open(CommunityPage.FEED)
        awaitUntil("再次从别处进入动态页") {
            vm.uiState.value.page == CommunityPage.FEED && requests.pending.value == null
        }
    }
}
