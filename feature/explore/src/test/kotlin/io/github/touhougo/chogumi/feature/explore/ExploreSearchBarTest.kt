package io.github.touhougo.chogumi.feature.explore

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.model.FixedWorkShelf
import io.github.touhougo.chogumi.core.model.SearchCriteria
import io.github.touhougo.chogumi.core.model.SearchSort
import io.github.touhougo.chogumi.core.model.SubjectBo
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.exploreEntriesFor
import io.github.touhougo.chogumi.core.model.exploreShelvesFor
import io.github.touhougo.chogumi.core.model.fixedWorkShelfEntry
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 探索页顶部搜索框：默认按当前分类进入、提示语对应当前分类；
 * 开启「默认进入全部」后只改变顶部搜索框本身（进入全部、提示语对应全部），入口行与货架不受影响。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-sw380dp-w380dp-h800dp")
class ExploreSearchBarTest {

    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 10, 15)

    private fun bookState(searchAllByDefault: Boolean): ExploreUiState {
        val type = SubjectType.BOOK
        val rankingEntry = fixedWorkShelfEntry(FixedWorkShelf.RANKING)
        val shelves = exploreShelvesFor(type, today, listOf(rankingEntry))
        val works = listOf(SubjectBo(id = 101, type = type, name = "示例书籍", nameCn = "示例书籍"))
        return ExploreUiState(
            today = today,
            selectedType = type,
            layouts = mapOf(
                type to ExploreLayout(
                    entries = exploreEntriesFor(type, today),
                    shelves = shelves,
                    shelfLayout = listOf(rankingEntry),
                ),
            ),
            contents = mapOf(
                type to ExploreTypeContent(
                    shelves = shelves.associate { it.id to Load.Ready(works) },
                ),
            ),
            searchAllByDefault = searchAllByDefault,
        )
    }

    @Test
    fun 默认关闭时点探索页顶部搜索框进入当前分类且提示语对应当前分类() {
        val opened = mutableListOf<Triple<SearchCriteria, String?, Boolean>>()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.1f)) {
                ChogumiTheme {
                    Box(Modifier.width(380.dp).height(800.dp)) {
                        ExploreContent(
                            state = bookState(searchAllByDefault = false),
                            onSelectType = {},
                            onRefresh = {},
                            onTilesShown = { _, _, _ -> },
                            onSubjectClick = {},
                            onOpenSearch = { criteria, title, openFilters ->
                                opened += Triple(criteria, title, openFilters)
                            },
                            onOpenShelfSearch = { _, _, _ -> },
                            onOpenCalendar = {},
                            arrangeActions = NoArrangeActions,
                        )
                    }
                }
            }
        }

        compose.onNodeWithTag("explore_search_bar")
            .assertIsDisplayed()
            .assert(hasText("搜索书籍"))
            .performClick()

        assertEquals(
            listOf(Triple(SearchCriteria(subjectType = SubjectType.BOOK), null, false)),
            opened,
        )
    }

    @Test
    fun 开启后点探索页顶部搜索框进入全部且提示语对应全部_入口与货架仍走各自分类() {
        val opened = mutableListOf<Triple<SearchCriteria, String?, Boolean>>()
        val rankingShelfId = fixedWorkShelfEntry(FixedWorkShelf.RANKING).id
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.1f)) {
                ChogumiTheme {
                    Box(Modifier.width(380.dp).height(800.dp)) {
                        ExploreContent(
                            state = bookState(searchAllByDefault = true),
                            onSelectType = {},
                            onRefresh = {},
                            onTilesShown = { _, _, _ -> },
                            onSubjectClick = {},
                            onOpenSearch = { criteria, title, openFilters ->
                                opened += Triple(criteria, title, openFilters)
                            },
                            onOpenShelfSearch = { _, _, _ -> },
                            onOpenCalendar = {},
                            arrangeActions = NoArrangeActions,
                        )
                    }
                }
            }
        }

        // 1. 顶部搜索框：提示语对应「全部」，点开后 subjectType 为 null
        compose.onNodeWithTag("explore_search_bar")
            .assertIsDisplayed()
            .assert(hasText("搜索动画、书籍、游戏…"))
            .performClick()
        assertEquals(
            Triple(SearchCriteria(subjectType = null), null, false),
            opened.removeLast(),
        )

        // 2. 固定入口「全部筛选」仍带当前分类并展开筛选面板
        compose.onNode(hasAnyAncestor(hasTestTag("explore_entries_row")) and hasText("全部筛选"))
            .performClick()
        assertEquals(
            Triple(SearchCriteria(subjectType = SubjectType.BOOK), null, true),
            opened.removeLast(),
        )

        // 3. 货架标题（排行榜）箭头仍带当前分类与原条件
        compose.onNodeWithTag("explore_list_${SubjectType.BOOK.name}")
            .performScrollToKey("works_${rankingShelfId}_${SubjectType.BOOK.name}")
        compose.onNode(
            hasAnyAncestor(hasTestTag("explore_shelf_$rankingShelfId")) and hasTestTag("section_header_arrow"),
        ).performClick()
        assertEquals(
            Triple(SearchCriteria(subjectType = SubjectType.BOOK, sort = SearchSort.RANK), "排行榜", false),
            opened.removeLast(),
        )
    }
}
