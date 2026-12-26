package io.github.touhougo.chogumi.feature.explore

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.model.ExploreShelf
import io.github.touhougo.chogumi.core.model.SearchCriteria
import io.github.touhougo.chogumi.core.model.SearchFilters
import io.github.touhougo.chogumi.core.model.ShelfKey
import io.github.touhougo.chogumi.core.model.ShelfVisit
import io.github.touhougo.chogumi.core.model.SubjectBo
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.TagFilter
import io.github.touhougo.chogumi.core.model.WorkShelfEntry
import io.github.touhougo.chogumi.core.model.WorkShelfSource
import io.github.touhougo.chogumi.core.model.defaultShelfLayout
import io.github.touhougo.chogumi.core.model.exploreEntriesFor
import io.github.touhougo.chogumi.core.model.exploreShelvesFor
import io.github.touhougo.chogumi.core.model.pinned
import io.github.touhougo.chogumi.core.model.presetKey
import io.github.touhougo.chogumi.core.model.presetShelfEntry
import io.github.touhougo.chogumi.core.model.shelfPresetOf
import io.github.touhougo.chogumi.core.model.withShelfName
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 「长按任一货架标题进入整理」：动画页默认版面上的每一条货架（近期热门、各样式的作品货架、各画法的方块货架与刻度尺），
 * 标题都带着「整理货架」这个长按动作，长按一次就进一次整理。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh")
class ExploreShelfHeaderTest {

    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 10, 15)
    private val anime = SubjectType.ANIME

    @Test
    fun 每一条货架的标题_长按都进整理() {
        val shelves = exploreShelvesFor(anime, today, defaultShelfLayout(anime))
        var entered = 0
        val actions = object : ArrangeListActions by NoArrangeActions {
            override fun enter() {
                entered++
            }
        }
        compose.setContent {
            ChogumiTheme {
                ExploreContent(
                    state = stateWith(shelves),
                    onSelectType = {},
                    onRefresh = {},
                    onTilesShown = { _, _, _ -> },
                    onSubjectClick = {},
                    onOpenSearch = { _, _, _ -> },
                    onOpenShelfSearch = { _, _, _ -> },
                    onOpenCalendar = {},
                    arrangeActions = actions,
                )
            }
        }
        val list = compose.onNodeWithTag("explore_list_${anime.name}")
        val arrangeLabel = "整理模块"

        shelves.forEachIndexed { index, shelf ->
            val (key, tag) = when (shelf) {
                is ExploreShelf.Trending -> "trending_$anime" to "explore_shelf_trending"
                is ExploreShelf.Works -> "works_${shelf.id}_$anime" to "explore_shelf_${shelf.id}"
                is ExploreShelf.Tiles -> "tiles_${shelf.id}_$anime" to "explore_shelf_${shelf.id}"
            }
            list.performScrollToKey(key)
            compose.onNode(hasAnyAncestor(hasTestTag(tag)) and longClickLabelled(arrangeLabel))
                .performSemanticsAction(SemanticsActions.OnLongClick)
            assertEquals("「${shelf.id}」的标题", index + 1, entered)
        }
    }

    @Test
    fun 自建模块改名后仍能继续浏览_原箭头独立() {
        val seed = SearchCriteria(subjectType = anime, filters = SearchFilters(tags = listOf(TagFilter.Public("科幻"))))
        val stored = defaultShelfLayout(anime).pinned(anime, seed, "科幻动画")
        val custom = stored.filterIsInstance<WorkShelfEntry>().single { it.source is WorkShelfSource.Custom }
        assertBrowsing(custom, seed)
    }

    @Test
    fun 预设模块改名后仍能继续浏览_原箭头独立() {
        val preset = checkNotNull(shelfPresetOf(anime, "科幻"))
        assertBrowsing(presetShelfEntry(preset), preset.criteria)
    }

    private fun assertBrowsing(entry: WorkShelfEntry, seed: SearchCriteria) {
        val key = ShelfKey(anime, entry.id, seed.presetKey())
        val shelves = exploreShelvesFor(anime, today, listOf(entry).withShelfName(entry.id, "想看的科幻"))
        val visits = mutableListOf<ShelfVisit>()
        val searches = mutableListOf<SearchCriteria>()
        val state = mutableStateOf(stateWith(shelves))
        compose.setContent {
            ChogumiTheme {
                ExploreContent(
                    state = state.value,
                    onSelectType = {},
                    onRefresh = {},
                    onTilesShown = { _, _, _ -> },
                    onSubjectClick = {},
                    onOpenSearch = { criteria, _, _ -> searches += criteria },
                    onOpenShelfSearch = { _, _, visit -> visits += visit },
                    onOpenCalendar = {},
                    arrangeActions = NoArrangeActions,
                )
            }
        }
        compose.onNodeWithTag("explore_list_ANIME").performScrollToKey("works_${entry.id}_ANIME")
        val header = hasAnyAncestor(hasTestTag("explore_shelf_${entry.id}"))
        compose.onNodeWithText("继续浏览").assertDoesNotExist()
        compose.onNode(header and hasTestTag("section_header_arrow")).performClick()
        assertEquals(listOf(seed), searches)
        assertEquals(emptyList<ShelfVisit>(), visits)
        compose.runOnIdle { state.value = state.value.copy(resumable = emptySet()) }
        compose.onNodeWithText("继续浏览").assertDoesNotExist()
        compose.onNode(header and hasTestTag("section_header_arrow")).performClick()
        assertEquals(listOf(ShelfVisit(entry.id, false)), visits)
        compose.runOnIdle { state.value = state.value.copy(resumable = setOf(key.copy(preset = "其他条件"))) }
        compose.onNodeWithText("继续浏览").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(resumable = setOf(key)) }
        compose.onAllNodesWithText("继续浏览").assertCountEquals(1)
        compose.onNodeWithText("继续浏览").performClick()
        compose.onNode(header and hasTestTag("section_header_arrow")).performClick()
        assertEquals(
            listOf(ShelfVisit(entry.id, false), ShelfVisit(entry.id, true), ShelfVisit(entry.id, false)),
            visits,
        )
        compose.runOnIdle { state.value = state.value.copy(resumable = null) }
        compose.onNodeWithText("继续浏览").assertDoesNotExist()
    }

    private fun longClickLabelled(label: String) = SemanticsMatcher("长按动作「$label」") {
        it.config.getOrNull(SemanticsActions.OnLongClick)?.label == label
    }

    /** 每条按词取的货架都有 6 部作品。 */
    private fun stateWith(shelves: List<ExploreShelf>): ExploreUiState {
        val works = { seed: Int -> (1..6).map { SubjectBo(id = seed + it, type = anime, name = "作品$it", nameCn = "作品$it") } }
        val layout = ExploreLayout(entries = exploreEntriesFor(anime, today), shelves = shelves)
        val content = ExploreTypeContent(
            shelves = shelves.associate { shelf -> shelf.id to Load.Ready(works(shelf.id.hashCode())) },
        )
        return ExploreUiState(today = today, layouts = mapOf(anime to layout), contents = mapOf(anime to content))
    }
}
