package io.github.touhougo.chogumi.feature.profile

import androidx.annotation.PluralsRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.model.CollectionType
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.displayNameOf
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.collection.rememberPosterMark
import io.github.touhougo.chogumi.core.ui.common.LocalPersonalCoverScores
import io.github.touhougo.chogumi.core.ui.common.loadMoreFooter
import io.github.touhougo.chogumi.core.ui.composables.CollectionTypeBadge
import io.github.touhougo.chogumi.core.ui.composables.ConnectedChoiceGroup
import io.github.touhougo.chogumi.core.ui.composables.CoverScoreTextBadge
import io.github.touhougo.chogumi.core.ui.composables.EmptyLine
import io.github.touhougo.chogumi.core.ui.composables.PersonGridItem
import io.github.touhougo.chogumi.core.ui.composables.PersonGridItemSkeleton
import io.github.touhougo.chogumi.core.ui.composables.PosterCard
import io.github.touhougo.chogumi.core.ui.composables.PosterCardSkeleton
import io.github.touhougo.chogumi.core.ui.composables.PosterCardStyle
import io.github.touhougo.chogumi.core.ui.composables.PressArea
import io.github.touhougo.chogumi.core.ui.composables.RetryError
import io.github.touhougo.chogumi.core.ui.composables.SelectableDropdownMenu
import io.github.touhougo.chogumi.core.ui.composables.iconRes
import io.github.touhougo.chogumi.core.ui.composables.labelResFor
import io.github.touhougo.chogumi.core.ui.composables.personalCoverScoreSubtitle

/**
 * 收藏 tab：分类由**右下角 FAB 菜单**切换（6 项）。
 * 「目录」不在收藏 tab（有独立的目录页）。
 *
 * 条目域首行画状态筛选行（左侧静默真实总数 + 右侧无边框下拉，随海报网格一起滚走不吸顶，加载/空态/失败态均保留入口）；
 * 「角色与人物」一档内部再分角色/人物两小类（小类随分类值走）。
 */
internal fun LazyGridScope.shelfItems(
    state: ShelfState,
    /** 看的是自己的收藏：资料主人就是「我」，右上角留统一状态角标，右下角按个人评分开关画我的评分角标。 */
    isSelf: Boolean,
    onStatusChange: (CollectionType?) -> Unit,
    onCharacterPersonTabChange: (CharacterPersonTab) -> Unit,
    onSubjectClick: (Int) -> Unit,
    onCharacterClick: (Int) -> Unit,
    onPersonClick: (Int) -> Unit,
    onLoadMore: () -> Unit,
    onRefresh: () -> Unit,
    endText: String?,
) {
    val category = state.shownCategory
    val content = shelfContentOf(state)
    when (category) {
        // 「角色与人物」档内部再分角色/人物：原型 `.cbg`。
        is ShelfCategory.CharacterPerson -> item(span = { GridItemSpan(maxLineSpan) }) {
            ConnectedChoiceGroup(
                options = CharacterPersonTab.entries,
                selected = category.tab,
                label = { stringResource(it.labelRes) },
                onSelect = onCharacterPersonTabChange,
            )
        }
        // 条目域状态筛选行必须画在错误/空态/加载早退之前：选到空状态或失败状态时仍能切回。
        is ShelfCategory.SubjectDomain -> item(key = "shelf-status-filter", span = { GridItemSpan(maxLineSpan) }) {
            ShelfStatusFilterRow(
                subjectType = category.type,
                status = state.status,
                total = (content as ProfileShelfContent.Subjects).total,
                onSelectStatus = onStatusChange,
            )
        }
    }

    val list = content.list
    val error = list.error
    if (error != null) {
        item(span = { GridItemSpan(maxLineSpan) }) { RetryError(error, onRetry = onRefresh, Modifier.fillMaxWidth()) }
        return
    }
    // 空页仍有游标时保留分页出口，不能误画成空收藏（[PagedList.isConfirmedEmpty]）。
    if (list.isConfirmedEmpty) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            val emptyText = if (category is ShelfCategory.SubjectDomain && state.status != null) {
                stringResource(R.string.empty_shelf_filtered, stringResource(state.status.labelResFor(category.type)))
            } else {
                stringResource(R.string.empty_shelf)
            }
            EmptyLine(emptyText)
        }
        return
    }
    when (content) {
        is ProfileShelfContent.Subjects -> if (list.isLoading) {
            items(6) { PosterCardSkeleton(PosterCardStyle.GRID) }
        } else {
            items(content.list.items, key = { it.subjectId }) { collection ->
                val subject = collection.subject
                val mark = rememberPosterMark(collection.subjectId, collection.subjectType)
                val scoreText = if (isSelf) personalCoverScoreSubtitle(collection.rate, LocalPersonalCoverScores.current) else null
                PosterCard(
                    imageUrl = subject?.let { it.coverUrl },
                    title = subject?.let { displayNameOf(it) } ?: "#${collection.subjectId}",
                    style = PosterCardStyle.GRID,
                    onClick = { onSubjectClick(collection.subjectId) },
                    mark = mark,
                ) {
                    // 右上角是「我」的收藏状态（长按标记的角标，状态色）。看自己的收藏时右下按个人评分开关画我的评分角标（长按出底部胶囊时让位）；
                    // 看别人的收藏时左上再画资料主人的状态（中性色），不画封面分以免同色角标混淆归属
                    if (!isSelf) {
                        CollectionTypeBadge(
                            collection.type,
                            collection.subjectType,
                            tinted = false,
                            labeled = false,
                            modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                        )
                    }
                    CoverScoreTextBadge(scoreText, mark)
                }
            }
        }
        is ProfileShelfContent.Characters -> if (list.isLoading) {
            items(6) { PersonGridItemSkeleton() }
        } else {
            items(content.list.items, key = { it.id }) { character ->
                PersonGridItem(
                    title = character.name,
                    imageUrl = character.images?.avatarUrl(),
                    onClick = { onCharacterClick(character.id) },
                )
            }
        }
        is ProfileShelfContent.Persons -> if (list.isLoading) {
            items(6) { PersonGridItemSkeleton() }
        } else {
            items(content.list.items, key = { it.id }) { person ->
                PersonGridItem(
                    title = person.name,
                    imageUrl = person.images?.avatarUrl(),
                    onClick = { onPersonClick(person.id) },
                )
            }
        }
    }
    loadMoreFooter(list, onLoadMore, endText)
}

/**
 * 条目收藏网格首行的状态筛选头：左侧静默真实总数（仅就绪后显示，加载与失败时留空不伪造 0），
 * 右侧无边框轻量下拉入口（未筛时「全部状态」，已筛时按条目域显示对应动词），点开弹出 [SelectableDropdownMenu]。
 */
@Composable
private fun ShelfStatusFilterRow(
    subjectType: SubjectType,
    status: CollectionType?,
    total: Int?,
    onSelectStatus: (CollectionType?) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val filtered = status != null
    val triggerColor = if (filtered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val triggerStyle = if (filtered) MaterialTheme.typography.labelLargeEmphasized else MaterialTheme.typography.labelLarge

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (total != null) {
            Text(
                text = pluralStringResource(shelfCountPluralRes(subjectType), total, total),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        Box {
            PressArea(
                onClick = { menuOpen = true },
                shape = MaterialTheme.shapes.small,
                role = Role.DropdownList,
                modifier = Modifier
                    .heightIn(min = ShelfFilterTriggerMinHeight)
                    .testTag(SHELF_STATUS_TRIGGER_TAG),
            ) {
                Row(
                    modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = shelfStatusLabel(status, subjectType),
                        style = triggerStyle,
                        color = triggerColor,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Icon(
                        painter = painterResource(R.drawable.expand_more_24),
                        contentDescription = null,
                        tint = triggerColor,
                        modifier = Modifier.size(ShelfFilterChevronSize),
                    )
                }
            }
            SelectableDropdownMenu(
                open = menuOpen,
                options = ShelfStatusOptions,
                selected = status,
                label = { option -> shelfStatusLabel(option, subjectType) },
                icon = { option, selected ->
                    option?.iconRes(filled = selected)
                        ?: if (selected) R.drawable.grid_view_filled_24 else R.drawable.grid_view_24
                },
                onDismiss = { menuOpen = false },
                onPick = onSelectStatus,
            )
        }
    }
}

@Composable
private fun shelfStatusLabel(status: CollectionType?, subjectType: SubjectType): String =
    status?.let { stringResource(it.labelResFor(subjectType)) } ?: stringResource(R.string.profile_shelf_status_all)

/** 条目收藏总数的量词资源（部 / 本 / 张，与生涯页保持同一口径）。 */
@PluralsRes
private fun shelfCountPluralRes(subjectType: SubjectType): Int = when (subjectType) {
    SubjectType.BOOK -> R.plurals.profile_shelf_count_book
    SubjectType.MUSIC -> R.plurals.profile_shelf_count_music
    SubjectType.ANIME, SubjectType.GAME, SubjectType.REAL, SubjectType.UNKNOWN -> R.plurals.profile_shelf_count
}

/** 下拉菜单选项顺序：「全部状态」在前，五态按 [CollectionType.choices] 顺序在后。 */
private val ShelfStatusOptions: List<CollectionType?> = listOf(null) + CollectionType.choices

/** 筛选按钮最小高度 40dp（与同页 [ProfileNumberLine] 一致，设计决定，not in M3）。 */
private val ShelfFilterTriggerMinHeight = 40.dp
private val ShelfFilterChevronSize = 18.dp


/** 收藏 FAB 的图标：条目域走 [SubjectType.iconRes]，角色与人物用 face 图标。 */
internal fun ShelfCategory.fabIconRes(): Int = when (this) {
    is ShelfCategory.SubjectDomain -> type.iconRes()
    is ShelfCategory.CharacterPerson -> R.drawable.face_24
}


/** 收藏 FAB 菜单项的测试标签（唯一来源）；仪器测试按它定位各项。 */
internal val ShelfCategory.fabOptionTestTag: String
    get() = when (this) {
        is ShelfCategory.SubjectDomain -> "shelf_fab_option_${type.name}"
        is ShelfCategory.CharacterPerson -> "shelf_fab_option_CHARACTER_PERSON"
    }

/** 收藏状态筛选触发按钮的测试标签（唯一来源）。 */
internal const val SHELF_STATUS_TRIGGER_TAG = "shelf_status_filter_trigger"
