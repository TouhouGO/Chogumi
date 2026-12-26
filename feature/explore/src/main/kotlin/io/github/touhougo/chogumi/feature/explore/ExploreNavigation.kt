package io.github.touhougo.chogumi.feature.explore

import io.github.touhougo.chogumi.core.model.ExploreEntry
import io.github.touhougo.chogumi.core.model.SearchCriteria
import io.github.touhougo.chogumi.core.model.ShelfVisit
import io.github.touhougo.chogumi.core.model.SubjectType

/** 预设与自建作品模块有两个入口，箭头从头看，继续浏览恢复本地记录。 */
typealias OpenShelfSearch = (SearchCriteria, String, ShelfVisit) -> Unit

/**
 * 探索页顶部搜索框对应的初始搜索条件（唯一判定点）：
 * - [searchAllByDefault] 为 false（默认）时按当前选中的分类 [selectedType] 进入；
 * - 为 true 时不限定分类（进入「全部」范围，查看搜索历史并跨分类搜索）。
 *
 * 探索页顶部搜索框的提示语（经 [SearchCriteria.searchHint]）与点击跳转共用这一份条件；
 * 入口行、货架、方块与年代尺继续走各自的条件，不经这里。
 */
internal fun exploreSearchBarCriteria(
    selectedType: SubjectType,
    searchAllByDefault: Boolean,
): SearchCriteria = SearchCriteria(
    subjectType = if (searchAllByDefault) null else selectedType,
)

/**
 * [ExploreEntry] → 页面导航语义的唯一映射。
 *
 * 契约规则：
 * - [ExploreEntry.Calendar] 交给 [onOpenCalendar]
 * - [ExploreEntry.OpenFilters] 带上该分类的条件并请求展开筛选
 * - [ExploreEntry.Search] 带上条件，标题是入口上显示的 [title]
 */
internal fun openExploreEntry(
    entry: ExploreEntry,
    title: String,
    onOpenSearch: (criteria: SearchCriteria, title: String?, openFilters: Boolean) -> Unit,
    onOpenCalendar: () -> Unit,
) {
    when (entry) {
        is ExploreEntry.Calendar -> onOpenCalendar()
        is ExploreEntry.OpenFilters -> onOpenSearch(entry.criteria, null, true)
        is ExploreEntry.Search -> onOpenSearch(entry.criteria, title, false)
    }
}
