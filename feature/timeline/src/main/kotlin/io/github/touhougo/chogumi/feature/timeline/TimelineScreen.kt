package io.github.touhougo.chogumi.feature.timeline

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.touhougo.chogumi.core.common.draft.ComposerDraft
import io.github.touhougo.chogumi.core.common.paging.PagedList
import io.github.touhougo.chogumi.core.model.FloorReading
import io.github.touhougo.chogumi.core.model.TIMELINE_TEXT_LIMIT
import io.github.touhougo.chogumi.core.model.TimelineItemBo
import io.github.touhougo.chogumi.core.model.TimelineMode
import io.github.touhougo.chogumi.core.model.TimelineQuery
import io.github.touhougo.chogumi.core.model.userKeyOf
import io.github.touhougo.chogumi.core.reader.ComposerSheet
import io.github.touhougo.chogumi.core.reader.TimelineDetailSheet
import io.github.touhougo.chogumi.core.reader.TimelineFilter
import io.github.touhougo.chogumi.core.reader.TimelineGroupHeader
import io.github.touhougo.chogumi.core.reader.TimelineGroupHeaderSkeleton
import io.github.touhougo.chogumi.core.reader.TimelineRow
import io.github.touhougo.chogumi.core.reader.TimelineRowSkeleton
import io.github.touhougo.chogumi.core.reader.groupConsecutiveByUser
import io.github.touhougo.chogumi.core.reader.mergeConsecutiveTimelineItems
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.navigation.ScrollToTopOnTabReselect
import io.github.touhougo.chogumi.core.ui.common.rememberLoginGate
import io.github.touhougo.chogumi.core.ui.composables.ChogumiPullToRefreshBox
import io.github.touhougo.chogumi.core.ui.composables.ConfirmDialog
import io.github.touhougo.chogumi.core.ui.composables.EmptyLine
import io.github.touhougo.chogumi.core.ui.composables.FabClearance
import io.github.touhougo.chogumi.core.ui.composables.FailureNoticeEffect
import io.github.touhougo.chogumi.core.ui.composables.MenuChip
import io.github.touhougo.chogumi.core.ui.composables.RetryError
import io.github.touhougo.chogumi.core.ui.composables.SelectableChip
import io.github.touhougo.chogumi.core.ui.composables.loadMoreFooter
import io.github.touhougo.chogumi.core.ui.moderation.ModerationHost
import kotlinx.coroutines.flow.Flow
import org.koin.compose.viewmodel.koinViewModel

/**
 * 动态流的范围：「好友 / 全站」。
 *
 * @property endRes 翻到底时的页脚；全站时间线服务端只留最近一千条左右，到底时说清楚。
 * @property emptyRes 按类别筛、翻到底也没有一条时整页的那句话（`%1$s` 是类别名）。
 */
internal enum class FeedScope(
    val labelRes: Int,
    val iconRes: Int,
    val mode: TimelineMode,
    val endRes: Int,
    val emptyRes: Int,
) {
    FRIENDS(R.string.friends, R.drawable.group_24, TimelineMode.FRIENDS, R.string.load_more_end_timeline, R.string.timeline_empty_friends),
    ALL(
        R.string.everyone, R.drawable.explore_24, TimelineMode.ALL,
        R.string.load_more_end_timeline_everyone, R.string.timeline_empty_everyone,
    ),
}

/** 一个范围的动态查询。 */
private fun queryOf(scope: FeedScope) = TimelineQuery(scope.mode)

/** 一屏首次加载时的骨架：两组，每组一个作者头 + 两行作品行（真实动态绝大多数是作品行）。 */
private const val SKELETON_GROUPS = 2
private const val SKELETON_ROWS_PER_GROUP = 2

/**
 * 社区页「动态」页签的内容区（由 app 壳层经槽位注入社区页）：
 *
 * - 列表头是一排可横滑的筛选 chip（与社区「超展开」页签的筛选行同一排法）：「好友 / 全站」单选 chip +
 *   类别下拉 chip（[MenuChip]，与网页端动态分类相同）；未登录时停在「全站」，「好友」禁用；
 *   不套内层水平翻页器，内容区左右滑动归社区页的「小组 / 超展开 / 动态」；
 * - 好友与全站各自保留滚动位置；再点社区底栏时当前范围滚回顶部（[ScrollToTopOnTabReselect]）；
 * - 发动态的 FAB 放在社区页自己的脚手架槽位里，点击经 [publishRequests] 触发这里打开编辑器面板（[ComposerSheet]）；
 * - 同一人连续的动态只出一次作者头，下面是分段列表；点一条打开详情面板（[TimelineDetailSheet]），自己的动态长按删除。
 */
@Composable
fun TimelineFeed(
    isLoggedIn: Boolean,
    onLogin: () -> Unit,
    onSubjectClick: (Int) -> Unit,
    onUserClick: (String) -> Unit,
    snackbar: SnackbarHostState,
    publishRequests: Flow<Unit>,
    modifier: Modifier = Modifier,
    viewModel: TimelineViewModel = koinViewModel(),
) {
    val loginGate = rememberLoginGate(isLoggedIn, onLogin)
    var scope by rememberSaveable { mutableStateOf(if (isLoggedIn) FeedScope.FRIENDS else FeedScope.ALL) }
    val shownScope = if (isLoggedIn) scope else FeedScope.ALL
    val query = queryOf(shownScope)
    val state by remember(query) { viewModel.feed(query) }.collectAsStateWithLifecycle()
    val page by viewModel.uiState.collectAsStateWithLifecycle()
    val detail = page.detail
    var deleting by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(query, page.filter) { viewModel.open(query) }
    LaunchedEffect(publishRequests, viewModel) {
        publishRequests.collect { viewModel.composer.open(Unit) }
    }
    FailureNoticeEffect(viewModel.failures, snackbar)

    TimelineFeedContent(
        isLoggedIn = isLoggedIn,
        scope = shownScope,
        onSelectScope = { scope = it },
        filter = page.filter,
        onSelectFilter = viewModel::selectFilter,
        state = state,
        scanning = query.mode in page.scanning,
        paused = scanPaused(state.items, page.filter, page.resumeAfter[query.mode]),
        onRefresh = { viewModel.refresh(query) },
        onUser = onUserClick,
        onSubject = onSubjectClick,
        onOpen = viewModel.detail::open,
        onDelete = { deleting = it },
        onLoadMore = { viewModel.loadMore(query) },
        onRetry = { viewModel.refresh(query) },
        modifier = modifier,
    )

    detail.id?.let { id ->
        TimelineDetailSheet(
            item = state.items.firstOrNull { it.id == id },
            state = detail,
            onDismiss = viewModel.detail::close,
            onReact = loginGate.guard(viewModel.detail::react),
            composer = viewModel.detail.composer,
            onReply = loginGate.guard(viewModel.detail::reply),
            onSendReply = loginGate.guard { draft: ComposerDraft, token: String, land: (FloorReading, Int) -> Unit -> viewModel.detail.send(draft, token, land) },
            onModerate = loginGate.guard(viewModel.moderation::perform),
            onRetry = viewModel.detail::retry,
            onSelectSort = viewModel.detail::selectSort,
            onToggleOpOnly = viewModel.detail::toggleOpOnly,
            onUser = onUserClick,
            onSubject = onSubjectClick,
        )
    }
    ModerationHost(page.moderation, viewModel.moderation)

    if (page.composer.target != null) {
        ComposerSheet(
            title = stringResource(R.string.composer_status_title),
            sending = page.composer.sending,
            sent = page.composer.sent,
            failures = viewModel.composer.failures,
            onDismiss = viewModel.composer::close,
            onSend = loginGate.guard { draft: ComposerDraft, token: String -> viewModel.composer.send(draft, token) },
            initialText = page.composer.text,
            onChange = viewModel.composer::edit,
            maxLength = TIMELINE_TEXT_LIMIT,
        )
    }

    deleting?.let { id ->
        ConfirmDialog(
            target = id,
            confirmLabel = stringResource(R.string.delete),
            onConfirm = { timelineId -> loginGate.run { viewModel.delete(timelineId) } },
            onDismiss = { deleting = null },
            text = stringResource(R.string.delete_activity_confirm),
            destructive = true,
            confirmEnabled = !page.pending,
        )
    }
}

/** 动态流的纯界面内容：下拉刷新 + 筛选行 + 动态列表；测试与生产共用这一路径。 */
@Composable
internal fun TimelineFeedContent(
    isLoggedIn: Boolean,
    scope: FeedScope,
    onSelectScope: (FeedScope) -> Unit,
    filter: TimelineFilter,
    onSelectFilter: (TimelineFilter) -> Unit,
    state: PagedList<TimelineItemBo>,
    scanning: Boolean,
    paused: Boolean,
    onRefresh: () -> Unit,
    onUser: (String) -> Unit,
    onSubject: (Int) -> Unit,
    onOpen: (TimelineItemBo) -> Unit,
    onDelete: (Long) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shownScope = if (isLoggedIn) scope else FeedScope.ALL
    val friendsListState = rememberLazyListState()
    val allListState = rememberLazyListState()
    val filterScrollState = rememberScrollState()
    val listState = if (shownScope == FeedScope.FRIENDS) friendsListState else allListState
    ScrollToTopOnTabReselect(listState)

    ChogumiPullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
    ) {
        // 好友与全站按字符串键隔离组合周期：各自续取页脚的 LaunchedEffect(Unit) 独立触发，不跨范围复用同 id 项槽位。
        key(shownScope.name) {
            FeedList(
                listState = listState,
                state = state,
                filter = filter,
                markFriends = !shownScope.mode.onlyFriends,
                scanning = scanning,
                paused = paused,
                endText = stringResource(shownScope.endRes),
                emptyText = if (filter == TimelineFilter.ALL) {
                    stringResource(R.string.no_content)
                } else {
                    stringResource(shownScope.emptyRes, stringResource(filter.labelRes))
                },
                header = {
                    FeedFilterRow(
                        selectedScope = shownScope,
                        isLoggedIn = isLoggedIn,
                        scrollState = filterScrollState,
                        onSelectScope = onSelectScope,
                        filter = filter,
                        onSelectFilter = onSelectFilter,
                    )
                },
                onUser = onUser,
                onSubject = onSubject,
                onOpen = onOpen,
                onDelete = onDelete,
                onLoadMore = onLoadMore,
                onRetry = onRetry,
            )
        }
    }
}

/** 范围与类别筛选行：与社区「超展开」页签的筛选行同一排法（间距 8，左右 16，下 8），随列表滚走。 */
@Composable
private fun FeedFilterRow(
    selectedScope: FeedScope,
    isLoggedIn: Boolean,
    scrollState: ScrollState,
    onSelectScope: (FeedScope) -> Unit,
    filter: TimelineFilter,
    onSelectFilter: (TimelineFilter) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FeedScope.entries.forEach { option ->
            SelectableChip(
                label = stringResource(option.labelRes),
                selected = option == selectedScope,
                unselectedLeadingIcon = option.iconRes,
                enabled = option != FeedScope.FRIENDS || isLoggedIn,
                onClick = { onSelectScope(option) },
            )
        }
        MenuChip(
            selected = filter,
            options = TimelineFilter.entries,
            label = { stringResource(it.labelRes) },
            icon = R.drawable.filter_list_24,
            onSelect = onSelectFilter,
        )
    }
}

/**
 * 动态流（上 4、底部让出发动态 FAB、行左右 16、组间 16、组内分段项间 2）。
 *
 * 只出一个加载指示器：首屏是骨架，翻页是统一页脚。当前类别还一条都没列出、仍在往前找时也是骨架
 * （内容没到画占位，不在空页正中转圈）。列表头在加载、出错、空态与正文里始终留在第一项，切换范围或类别不必等当前请求落定。
 */
@Composable
private fun FeedList(
    listState: LazyListState,
    state: PagedList<TimelineItemBo>,
    filter: TimelineFilter,
    /** 作者名旁画不画「好友」小牌：好友动态里人人都是好友，不画（[TimelineMode.onlyFriends]）。 */
    markFriends: Boolean,
    /** 正在按类别往前找（一轮里连取多页，页脚一直是加载中）。 */
    scanning: Boolean,
    /** 按类别往前找了一大段没找到，停下等用户点「继续往前找」（[scanPaused]）。 */
    paused: Boolean,
    endText: String,
    emptyText: String,
    header: @Composable () -> Unit,
    onUser: (String) -> Unit,
    onSubject: (Int) -> Unit,
    onOpen: (TimelineItemBo) -> Unit,
    onDelete: (Long) -> Unit,
    onLoadMore: () -> Unit,
    /** 列表为空时取失败的重试（整页错误）。 */
    onRetry: () -> Unit,
) {
    val shown = remember(state.items, filter) { state.items.filter(filter::accepts) }
    val userGroups = remember(shown) { groupConsecutiveByUser(mergeConsecutiveTimelineItems(shown)) }
    // 还没列出一条、也没有停下的理由（到底、出错、该停）：内容还在路上
    val searching = shown.isEmpty() && state.hasMore && !paused && state.error == null && state.loadMoreError == null
    val pausedText = if (paused) {
        pluralStringResource(R.plurals.timeline_scan_paused, state.items.size, state.items.size, stringResource(filter.labelRes))
    } else null
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        // 底部让出发动态的 FAB
        contentPadding = PaddingValues(top = 4.dp, bottom = FabClearance),
    ) {
        item(key = "head") { header() }
        if ((state.isLoading && state.items.isEmpty()) || searching) {
            repeat(SKELETON_GROUPS) { group ->
                item(key = "skeleton-head-$group") {
                    TimelineGroupHeaderSkeleton(
                        markFriend = markFriends,
                        modifier = Modifier.padding(horizontal = 16.dp).groupTop(group),
                    )
                }
                items(SKELETON_ROWS_PER_GROUP, key = { row -> "skeleton-row-$group-$row" }) { row ->
                    TimelineRowSkeleton(
                        row,
                        SKELETON_ROWS_PER_GROUP,
                        modifier = Modifier.padding(horizontal = 16.dp).segmentTop(row),
                    )
                }
            }
            return@LazyColumn
        }
        state.error?.let { error ->
            item(key = "error") { RetryError(error, onRetry = onRetry, Modifier.fillMaxWidth(), compact = true) }
            return@LazyColumn
        }
        userGroups.forEachIndexed { groupIndex, userGroup ->
            val head = userGroup.items.first().anchor
            item(key = "head-${head.id}") {
                TimelineGroupHeader(
                    user = userGroup.user,
                    uid = userGroup.uid,
                    createdAt = userGroup.latestTime,
                    count = userGroup.items.size,
                    markFriend = markFriends,
                    onUser = { onUser(userKeyOf(userGroup.user?.username, userGroup.uid)) },
                    modifier = Modifier.padding(horizontal = 16.dp).groupTop(groupIndex),
                )
            }
            itemsIndexed(userGroup.items, key = { _, group -> "row-${group.anchor.id}" }) { index, group ->
                val item = group.anchor
                TimelineRow(
                    group = group,
                    index = index,
                    count = userGroup.items.size,
                    onOpen = { onOpen(item) },
                    onDelete = if (item.isOwn) ({ onDelete(item.id) }) else null,
                    onSubject = onSubject,
                    modifier = Modifier.padding(horizontal = 16.dp).segmentTop(index),
                )
            }
        }
        if (shown.isEmpty() && !state.isLoading && !state.hasMore) {
            item(key = "empty") { EmptyLine(emptyText) }
        }
        loadMoreFooter(
            loadingMore = state.isLoadingMore || scanning,
            hasMore = state.hasMore,
            error = state.loadMoreError,
            endText = endText,
            hasItems = shown.isNotEmpty(),
            pausedText = pausedText,
            onLoadMore = onLoadMore,
        )
    }
}

/** 组与组之间 16，第一组贴顶。 */
private fun Modifier.groupTop(groupIndex: Int): Modifier = if (groupIndex == 0) this else padding(top = 16.dp)

/** 组内分段项之间 [ListItemDefaults.SegmentedGap]，第一项贴着作者头。 */
private fun Modifier.segmentTop(index: Int): Modifier = if (index == 0) this else padding(top = ListItemDefaults.SegmentedGap)
