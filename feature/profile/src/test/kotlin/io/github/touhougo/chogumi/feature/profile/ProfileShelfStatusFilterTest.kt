package io.github.touhougo.chogumi.feature.profile

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.common.paging.PagedList
import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.model.CollectionType
import io.github.touhougo.chogumi.core.model.RelatedCharacterBo
import io.github.touhougo.chogumi.core.model.SubjectBo
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.UserCollectionBo
import io.github.touhougo.chogumi.core.ui.composables.ContentGrid
import io.github.touhougo.chogumi.core.ui.composables.GridCell
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 个人主页收藏 tab 的状态筛选行（网格首行：左侧静默真实总数 + 右侧无边框文字下拉）：
 * 覆盖默认全部状态、切状态与按条目域换动词、空态/失败态保留入口可切回、加载中不伪造 0、
 * 切「角色与人物」收起下拉、以及 380dp 1.1x 字号下的单行几何约束。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-w380dp-h800dp")
class ProfileShelfStatusFilterTest {

    @get:Rule
    val compose = createComposeRule()

    private fun subjectItem(
        id: Int,
        subjectType: SubjectType,
        status: CollectionType,
        title: String = "作品$id",
    ): UserCollectionBo = UserCollectionBo(
        subjectId = id,
        subjectType = subjectType,
        type = status,
        subject = SubjectBo(
            id = id,
            type = subjectType,
            name = title,
            nameCn = title,
        ),
    )

    @Test
    fun `条目域默认显示全部状态与真实总数_展开菜单含全部状态和五态动词并可切换`() {
        val picked = mutableListOf<CollectionType?>()
        var shelf by mutableStateOf(
            ShelfState(
                category = ShelfCategory.SubjectDomain(SubjectType.ANIME),
                status = null,
                subjects = Load.Ready(
                    listOf(
                        subjectItem(1, SubjectType.ANIME, CollectionType.DONE, "葬送的芙莉莲"),
                        subjectItem(2, SubjectType.ANIME, CollectionType.DOING, "迷宫饭"),
                    ),
                ),
            ),
        )

        compose.setContent {
            ChogumiTheme {
                ContentGrid(cell = GridCell.Poster, modifier = Modifier.fillMaxSize()) {
                    shelfItems(
                        state = shelf,
                        isSelf = true,
                        onStatusChange = { next ->
                            picked += next
                            shelf = shelf.copy(
                                status = next,
                                subjects = Load.Ready(
                                    if (next == CollectionType.DONE) listOf(subjectItem(1, SubjectType.ANIME, CollectionType.DONE, "葬送的芙莉莲"))
                                    else listOf(
                                        subjectItem(1, SubjectType.ANIME, CollectionType.DONE, "葬送的芙莉莲"),
                                        subjectItem(2, SubjectType.ANIME, CollectionType.DOING, "迷宫饭"),
                                    ),
                                ),
                            )
                        },
                        onCharacterPersonTabChange = {},
                        onSubjectClick = {},
                        onCharacterClick = {},
                        onPersonClick = {},
                        onLoadMore = {},
                        onRefresh = {},
                        endText = null,
                    )
                }
            }
        }

        compose.onNodeWithText("共 2 部").assertIsDisplayed()
        compose.onNodeWithTag(SHELF_STATUS_TRIGGER_TAG).assertIsDisplayed()
        compose.onNodeWithText("全部状态").assertIsDisplayed()

        compose.onNodeWithTag(SHELF_STATUS_TRIGGER_TAG).performClick()
        compose.waitForIdle()
        listOf("想看", "看过", "在看", "搁置", "抛弃").forEach { label ->
            compose.onNodeWithText(label).assertIsDisplayed()
        }

        compose.onNodeWithText("看过").performClick()
        compose.waitForIdle()

        assertEquals(listOf<CollectionType?>(CollectionType.DONE), picked)
        compose.onNodeWithText("共 1 部").assertIsDisplayed()
        compose.onNodeWithText("看过").assertIsDisplayed()
        compose.onNodeWithText("葬送的芙莉莲").assertIsDisplayed()
        compose.onNodeWithText("迷宫饭").assertDoesNotExist()
    }

    @Test
    fun `切到书籍与音乐域时状态动词与量词随条目域变化`() {
        var shelf by mutableStateOf(
            ShelfState(
                category = ShelfCategory.SubjectDomain(SubjectType.BOOK),
                status = CollectionType.DONE,
                subjects = Load.Ready(
                    listOf(
                        subjectItem(11, SubjectType.BOOK, CollectionType.DONE, "书一"),
                        subjectItem(12, SubjectType.BOOK, CollectionType.DONE, "书二"),
                    ),
                ),
            ),
        )
        val picked = mutableListOf<CollectionType?>()

        compose.setContent {
            ChogumiTheme {
                ContentGrid(cell = GridCell.Poster, modifier = Modifier.fillMaxSize()) {
                    shelfItems(
                        state = shelf,
                        isSelf = false,
                        onStatusChange = { next ->
                            picked += next
                            shelf = shelf.copy(status = next)
                        },
                        onCharacterPersonTabChange = {},
                        onSubjectClick = {},
                        onCharacterClick = {},
                        onPersonClick = {},
                        onLoadMore = {},
                        onRefresh = {},
                        endText = null,
                    )
                }
            }
        }

        compose.onNodeWithText("共 2 本").assertIsDisplayed()
        compose.onNodeWithText("读过").assertIsDisplayed()

        compose.onNodeWithTag(SHELF_STATUS_TRIGGER_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("想读").assertIsDisplayed()
        compose.onNodeWithText("在读").assertIsDisplayed()
        compose.onNodeWithText("抛弃").assertIsDisplayed()
        compose.onNodeWithText("抛弃").performClick()
        compose.waitForIdle()

        assertEquals(listOf<CollectionType?>(CollectionType.DROPPED), picked)
        compose.onNodeWithText("抛弃").assertIsDisplayed()

        compose.runOnIdle {
            shelf = ShelfState(
                category = ShelfCategory.SubjectDomain(SubjectType.MUSIC),
                status = CollectionType.DONE,
                subjects = Load.Ready(
                    listOf(
                        subjectItem(21, SubjectType.MUSIC, CollectionType.DONE, "专辑一"),
                        subjectItem(22, SubjectType.MUSIC, CollectionType.DONE, "专辑二"),
                        subjectItem(23, SubjectType.MUSIC, CollectionType.DONE, "专辑三"),
                    ),
                ),
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("共 3 张").assertIsDisplayed()
        compose.onNodeWithText("听过").assertIsDisplayed()
    }

    @Test
    fun `筛选空态与加载失败态均保留状态下拉入口且可切回全部状态`() {
        val picked = mutableListOf<CollectionType?>()
        var shelf by mutableStateOf(
            ShelfState(
                category = ShelfCategory.SubjectDomain(SubjectType.ANIME),
                status = CollectionType.DROPPED,
                subjects = Load.Ready(emptyList()),
            ),
        )

        compose.setContent {
            ChogumiTheme {
                ContentGrid(cell = GridCell.Poster, modifier = Modifier.fillMaxSize()) {
                    shelfItems(
                        state = shelf,
                        isSelf = true,
                        onStatusChange = { picked += it },
                        onCharacterPersonTabChange = {},
                        onSubjectClick = {},
                        onCharacterClick = {},
                        onPersonClick = {},
                        onLoadMore = {},
                        onRefresh = {},
                        endText = null,
                    )
                }
            }
        }

        // 空态：保留下拉入口与真实 0 总数，并可切回全部状态
        compose.onNodeWithText("共 0 部").assertIsDisplayed()
        compose.onNodeWithText("还没有「抛弃」的收藏").assertIsDisplayed()
        compose.onNodeWithTag(SHELF_STATUS_TRIGGER_TAG).assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("全部状态").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf<CollectionType?>(null), picked)

        // 失败态：隐藏未知总数（不得伪造 0），但仍保留状态下拉入口可切回全部状态
        compose.runOnIdle {
            shelf = ShelfState(
                category = ShelfCategory.SubjectDomain(SubjectType.ANIME),
                status = CollectionType.DROPPED,
                subjects = Load.Failed(Failure.Offline),
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("重试").assertIsDisplayed()
        compose.onNodeWithText("共 0 部").assertDoesNotExist()
        compose.onNodeWithTag(SHELF_STATUS_TRIGGER_TAG).assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("全部状态").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf<CollectionType?>(null, null), picked)
    }

    @Test
    fun `加载中保留状态下拉入口且不伪造零总数`() {
        val shelf = ShelfState(
            category = ShelfCategory.SubjectDomain(SubjectType.ANIME),
            status = null,
            subjects = Load.Pending,
        )

        compose.setContent {
            ChogumiTheme {
                ContentGrid(cell = GridCell.Poster, modifier = Modifier.fillMaxSize()) {
                    shelfItems(
                        state = shelf,
                        isSelf = true,
                        onStatusChange = {},
                        onCharacterPersonTabChange = {},
                        onSubjectClick = {},
                        onCharacterClick = {},
                        onPersonClick = {},
                        onLoadMore = {},
                        onRefresh = {},
                        endText = null,
                    )
                }
            }
        }

        compose.onNodeWithTag(SHELF_STATUS_TRIGGER_TAG).assertIsDisplayed()
        compose.onNodeWithText("全部状态").assertIsDisplayed()
        compose.onNodeWithText("共 0 部").assertDoesNotExist()
    }

    @Test
    fun `切到角色与人物分类时隐藏状态下拉并显示角色人物分段`() {
        val shelf = ShelfState(
            category = ShelfCategory.CharacterPerson(CharacterPersonTab.CHARACTER),
            status = CollectionType.DONE,
            characters = PagedList(
                items = listOf(RelatedCharacterBo(id = 1, name = "角色甲", summary = "", type = 1, role = null)),
                total = 1,
                isLoading = false,
            ),
        )

        compose.setContent {
            ChogumiTheme {
                ContentGrid(cell = GridCell.Person, modifier = Modifier.fillMaxSize()) {
                    shelfItems(
                        state = shelf,
                        isSelf = true,
                        onStatusChange = {},
                        onCharacterPersonTabChange = {},
                        onSubjectClick = {},
                        onCharacterClick = {},
                        onPersonClick = {},
                        onLoadMore = {},
                        onRefresh = {},
                        endText = null,
                    )
                }
            }
        }

        compose.onNodeWithText("角色").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("人物").assertIsDisplayed()
        compose.onNodeWithTag(SHELF_STATUS_TRIGGER_TAG).assertDoesNotExist()
        compose.onNodeWithText("全部状态").assertDoesNotExist()
    }

    @Test
    fun `窄屏380dp一点一倍字号下总数与状态下拉单行完整显示不重叠不裁切`() {
        val items = (1..128).map { subjectItem(it, SubjectType.ANIME, CollectionType.DONE) }
        val shelf = ShelfState(
            category = ShelfCategory.SubjectDomain(SubjectType.ANIME),
            status = null,
            subjects = Load.Ready(items),
        )

        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.1f)) {
                ChogumiTheme {
                    ContentGrid(cell = GridCell.Poster, modifier = Modifier.fillMaxSize()) {
                        shelfItems(
                            state = shelf,
                            isSelf = true,
                            onStatusChange = {},
                            onCharacterPersonTabChange = {},
                            onSubjectClick = {},
                            onCharacterClick = {},
                            onPersonClick = {},
                            onLoadMore = {},
                            onRefresh = {},
                            endText = null,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val rootBounds = compose.onRoot().getBoundsInRoot()
        val countBounds = compose.onNodeWithText("共 128 部").assertIsDisplayed().getBoundsInRoot()
        val triggerBounds = compose.onNodeWithTag(SHELF_STATUS_TRIGGER_TAG).assertIsDisplayed().getBoundsInRoot()

        assertTrue("总数左缘不得越界：$countBounds vs $rootBounds", countBounds.left >= rootBounds.left)
        assertTrue("触发按钮右缘不得被裁切：$triggerBounds vs $rootBounds", triggerBounds.right <= rootBounds.right)
        assertTrue("总数与下拉按钮不得重叠：$countBounds vs $triggerBounds", countBounds.right <= triggerBounds.left)
    }
}
