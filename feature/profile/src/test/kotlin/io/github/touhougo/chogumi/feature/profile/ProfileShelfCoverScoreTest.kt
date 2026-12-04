package io.github.touhougo.chogumi.feature.profile

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.data.mark.StillCollectionEditing
import io.github.touhougo.chogumi.core.data.repository.WAIT_BUDGET_MS
import io.github.touhougo.chogumi.core.data.repository.cancelAndAwait
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.model.CollectionMarkFailure
import io.github.touhougo.chogumi.core.model.CollectionMarker
import io.github.touhougo.chogumi.core.model.CollectionMarks
import io.github.touhougo.chogumi.core.model.CollectionType
import io.github.touhougo.chogumi.core.model.ExperienceMode
import io.github.touhougo.chogumi.core.model.MarkOrigin
import io.github.touhougo.chogumi.core.model.PendingMark
import io.github.touhougo.chogumi.core.model.SubjectBo
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.UserCollectionBo
import io.github.touhougo.chogumi.core.model.appFeatures
import io.github.touhougo.chogumi.core.model.commitClockNanos
import io.github.touhougo.chogumi.core.ui.collection.PosterMarkController
import io.github.touhougo.chogumi.core.ui.collection.PosterMarkHost
import io.github.touhougo.chogumi.core.ui.collection.PosterMarkState
import io.github.touhougo.chogumi.core.ui.common.LocalAppFeatures
import io.github.touhougo.chogumi.core.ui.common.LocalPersonalCoverScores
import io.github.touhougo.chogumi.core.ui.composables.ContentGrid
import io.github.touhougo.chogumi.core.ui.composables.GridCell
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import java.time.LocalDate
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 个人主页收藏网格的封面个人评分角标：自己的主页按 [LocalPersonalCoverScores] 画已打分作品的整数分，
 * 他人主页不画封面分以免混淆归属，长按出现底部待提交胶囊时自动淡出让位。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-w448dp-h996dp")
class ProfileShelfCoverScoreTest {

    @get:Rule
    val compose = createComposeRule()

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val marker = PendingCapableMarker()

    @After
    fun tearDown() {
        val future = CompletableFuture.runAsync { cancelAndAwait(listOf(scope)) }
        while (!future.isDone) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.yield()
        }
        future.get(WAIT_BUDGET_MS, TimeUnit.MILLISECONDS)
    }

    private fun collectionItem(id: Int, title: String, myRate: Int, publicScore: Double): UserCollectionBo =
        UserCollectionBo(
            subjectId = id,
            subjectType = SubjectType.ANIME,
            type = CollectionType.DONE,
            rate = myRate,
            subject = SubjectBo(
                id = id,
                type = SubjectType.ANIME,
                name = title,
                nameCn = title,
                ratingScore = publicScore,
            ),
        )

    @Test
    fun `自己的主页收藏显示已打分作品的个人评分角标_未打分不显示_关掉个人封面评分开关后隐藏`() {
        var showPersonal by mutableStateOf(true)
        val focusPublicOff = appFeatures(
            mode = ExperienceMode.FOCUS,
            showPublicRatings = false,
            showCoverScores = false,
            showFriendMarks = false,
        )
        val shelf = ShelfState(
            category = ShelfCategory.SubjectDomain(SubjectType.ANIME),
            subjects = Load.Ready(
                listOf(
                    collectionItem(101, "已打分动画", myRate = 9, publicScore = 7.3),
                    collectionItem(102, "未打分动画", myRate = 0, publicScore = 8.8),
                ),
                fromCache = false,
            ),
        )
        marker.marks.value = CollectionMarks(types = mapOf(101 to CollectionType.DONE, 102 to CollectionType.DONE))

        compose.setContent {
            ChogumiTheme {
                CompositionLocalProvider(
                    LocalAppFeatures provides focusPublicOff,
                    LocalPersonalCoverScores provides showPersonal,
                ) {
                    val markState = remember { mutableStateOf(PosterMarkState()) }
                    val controller = remember {
                        PosterMarkController(
                            scope,
                            { markState.value },
                            { change -> markState.value = change(markState.value) },
                            FailureNotices(),
                            marker,
                            StillCollectionEditing(),
                            MutableStateFlow(LocalDate.of(2026, 11, 29)),
                        )
                    }
                    PosterMarkHost(
                        state = markState.value,
                        controller = controller,
                        isLoggedIn = true,
                        onLogin = {},
                        snackbar = remember { SnackbarHostState() },
                        modifier = Modifier.fillMaxSize(),
                    ) {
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
        }
        compose.waitForIdle()

        compose.onNodeWithText("★ 9", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("★ 7.3", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("★ 8.8", useUnmergedTree = true).assertDoesNotExist()
        compose.onAllNodesWithTag("subject_score_badge", useUnmergedTree = true).assertCountEquals(1)

        compose.runOnIdle { showPersonal = false }
        compose.waitForIdle()
        compose.onNodeWithText("★ 9", useUnmergedTree = true).assertDoesNotExist()
        compose.onAllNodesWithTag("subject_score_badge", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `他人主页收藏不显示封面个人评分角标`() {
        val shelf = ShelfState(
            category = ShelfCategory.SubjectDomain(SubjectType.ANIME),
            subjects = Load.Ready(
                listOf(collectionItem(101, "他人收藏动画", myRate = 9, publicScore = 8.5)),
                fromCache = false,
            ),
        )
        compose.setContent {
            ChogumiTheme {
                CompositionLocalProvider(LocalPersonalCoverScores provides true) {
                    val markState = remember { mutableStateOf(PosterMarkState()) }
                    val controller = remember {
                        PosterMarkController(
                            scope,
                            { markState.value },
                            { change -> markState.value = change(markState.value) },
                            FailureNotices(),
                            marker,
                            StillCollectionEditing(),
                            MutableStateFlow(LocalDate.of(2026, 11, 29)),
                        )
                    }
                    PosterMarkHost(
                        state = markState.value,
                        controller = controller,
                        isLoggedIn = true,
                        onLogin = {},
                        snackbar = remember { SnackbarHostState() },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        ContentGrid(cell = GridCell.Poster, modifier = Modifier.fillMaxSize()) {
                            shelfItems(
                                state = shelf,
                                isSelf = false,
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
        }
        compose.waitForIdle()

        compose.onNodeWithText("他人收藏动画").assertIsDisplayed()
        compose.onNodeWithText("★ 9", useUnmergedTree = true).assertDoesNotExist()
        compose.onAllNodesWithTag("subject_score_badge", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `长按收藏封面出现底部待提交胶囊时个人评分角标淡出让位_撤销后恢复`() {
        val shelf = ShelfState(
            category = ShelfCategory.SubjectDomain(SubjectType.ANIME),
            subjects = Load.Ready(
                listOf(collectionItem(101, "长按测试动画", myRate = 9, publicScore = 8.1)),
                fromCache = false,
            ),
        )
        marker.marks.value = CollectionMarks(types = mapOf(101 to CollectionType.DOING))

        compose.setContent {
            ChogumiTheme {
                CompositionLocalProvider(LocalPersonalCoverScores provides true) {
                    val markState = remember { mutableStateOf(PosterMarkState()) }
                    val controller = remember {
                        PosterMarkController(
                            scope,
                            { markState.value },
                            { change -> markState.value = change(markState.value) },
                            FailureNotices(),
                            marker,
                            StillCollectionEditing(),
                            MutableStateFlow(LocalDate.of(2026, 11, 29)),
                        )
                    }
                    PosterMarkHost(
                        state = markState.value,
                        controller = controller,
                        isLoggedIn = true,
                        onLogin = {},
                        snackbar = remember { SnackbarHostState() },
                        modifier = Modifier.fillMaxSize(),
                    ) {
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
        }
        compose.waitForIdle()
        compose.onNodeWithTag("subject_score_badge", useUnmergedTree = true).assertIsDisplayed()

        // 长按卡片朝正上一滑标为看过，进入待提交胶囊窗口，右下评分角标淡出让位
        compose.onNodeWithText("长按测试动画").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveBy(Offset(0f, -150f))
            moveBy(Offset(0f, -150f))
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("subject_score_badge", useUnmergedTree = true).assertDoesNotExist()

        compose.onNodeWithContentDescription("撤销标为看过").assertIsDisplayed().performTouchInput { click() }
        compose.waitForIdle()
        compose.onNodeWithTag("subject_score_badge", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("★ 9", useUnmergedTree = true).assertIsDisplayed()
    }
}

private class PendingCapableMarker : CollectionMarker {
    override val marks = MutableStateFlow(CollectionMarks())
    override val failures: Flow<CollectionMarkFailure> = emptyFlow()

    override fun mark(origin: MarkOrigin, subjectId: Int, type: CollectionType) {
        marks.value = marks.value.copy(pending = PendingMark(subjectId, type, commitClockNanos()))
    }

    override fun undo(subjectId: Int) {
        if (marks.value.pending?.subjectId == subjectId) {
            marks.value = marks.value.copy(pending = null)
        }
    }
}
