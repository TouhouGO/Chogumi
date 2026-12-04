package io.github.touhougo.chogumi.feature.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.model.CollectionEditing
import io.github.touhougo.chogumi.core.model.CollectionEdits
import io.github.touhougo.chogumi.core.model.CollectionMarkFailure
import io.github.touhougo.chogumi.core.model.CollectionMarker
import io.github.touhougo.chogumi.core.model.CollectionMarks
import io.github.touhougo.chogumi.core.model.CollectionSaveResult
import io.github.touhougo.chogumi.core.model.CollectionType
import io.github.touhougo.chogumi.core.model.CollectionWork
import io.github.touhougo.chogumi.core.model.MarkOrigin
import io.github.touhougo.chogumi.core.model.SubjectBo
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.UserCollectionBo
import io.github.touhougo.chogumi.core.ui.collection.PosterMarkController
import io.github.touhougo.chogumi.core.ui.collection.PosterMarkHost
import io.github.touhougo.chogumi.core.ui.collection.PosterMarkState
import io.github.touhougo.chogumi.core.ui.common.LocalPersonalCoverScores
import io.github.touhougo.chogumi.core.ui.composables.ContentGrid
import io.github.touhougo.chogumi.core.ui.composables.GridCell
import io.github.touhougo.chogumi.core.ui.testing.VisualCapture
import io.github.touhougo.chogumi.core.ui.testing.saveScreenshot
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 个人主页收藏网格封面个人评分角标在三档宽度、浅深两色及本人/他人主页下的截图。 */
@VisualCapture
@RunWith(AndroidJUnit4::class)
class ProfileShelfCoverScoreCapture {

    @get:Rule
    val compose = createComposeRule()

    private var dark by mutableStateOf(false)
    private var isSelf by mutableStateOf(true)

    @Test
    fun `448dp浅深色`() = capture(width = 448, height = 560, fontScale = 1f, prefix = "448")

    @Test
    fun `380dp字号一点一倍浅深色`() = capture(width = 380, height = 560, fontScale = 1.1f, prefix = "380-font1.1")

    @Test
    fun `800dp浅深色`() = capture(width = 800, height = 460, fontScale = 1f, prefix = "800")

    private fun capture(width: Int, height: Int, fontScale: Float, prefix: String) {
        val items = listOf(
            shelfSubject(1, "葬送的芙莉莲", CollectionType.DONE, myRate = 10, publicScore = 8.9),
            shelfSubject(2, "孤独摇滚！", CollectionType.DONE, myRate = 9, publicScore = 8.4),
            shelfSubject(3, "吹响悠风号 第三季", CollectionType.DOING, myRate = 8, publicScore = 7.8),
            shelfSubject(4, "迷宫饭", CollectionType.WISH, myRate = 0, publicScore = 8.6),
        )
        val shelf = ShelfState(
            category = ShelfCategory.SubjectDomain(SubjectType.ANIME),
            subjects = Load.Ready(items, fromCache = false),
        )
        val marker = StaticShelfMarker(
            CollectionMarks(
                types = mapOf(
                    1 to CollectionType.DONE,
                    2 to CollectionType.DONE,
                    3 to CollectionType.DOING,
                    4 to CollectionType.WISH,
                ),
            ),
        )
        compose.setContent {
            val density = LocalDensity.current
            val screenWidth = LocalConfiguration.current.screenWidthDp
            val fittedDensity = Density(
                density = density.density * screenWidth / width,
                fontScale = fontScale,
            )
            val scope = rememberCoroutineScope()
            CompositionLocalProvider(
                LocalDensity provides fittedDensity,
                LocalPersonalCoverScores provides true,
            ) {
                ChogumiTheme(darkTheme = dark) {
                    Surface(
                        modifier = Modifier.width(width.dp).height(height.dp).testTag(CAPTURE_TAG),
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        val markState = remember { mutableStateOf(PosterMarkState()) }
                        val controller = remember {
                            PosterMarkController(
                                scope,
                                { markState.value },
                                { change -> markState.value = change(markState.value) },
                                FailureNotices(),
                                marker,
                                IdleShelfEditing,
                                MutableStateFlow(LocalDate.of(2026, 11, 29)),
                            )
                        }
                        Box(Modifier.fillMaxSize()) {
                            PosterMarkHost(
                                state = markState.value,
                                controller = controller,
                                isLoggedIn = true,
                                onLogin = {},
                                snackbar = remember { SnackbarHostState() },
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                ContentGrid(
                                    cell = GridCell.Poster,
                                    modifier = Modifier.fillMaxSize(),
                                    top = 12.dp,
                                    rowSpacing = 14.dp,
                                ) {
                                    shelfItems(
                                        state = shelf,
                                        isSelf = isSelf,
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
            }
        }

        for ((ownerLabel, self) in listOf("self" to true, "other" to false)) {
            for (night in listOf(false, true)) {
                compose.runOnIdle {
                    isSelf = self
                    dark = night
                }
                compose.waitForIdle()
                val bitmap = compose.onNodeWithTag(CAPTURE_TAG).captureToImage().asAndroidBitmap()
                saveScreenshot(FOLDER, "$prefix-$ownerLabel-${if (night) "dark" else "light"}", bitmap)
            }
        }
    }

    private fun shelfSubject(
        id: Int,
        title: String,
        type: CollectionType,
        myRate: Int,
        publicScore: Double,
    ): UserCollectionBo = UserCollectionBo(
        subjectId = id,
        subjectType = SubjectType.ANIME,
        type = type,
        rate = myRate,
        subject = SubjectBo(
            id = id,
            type = SubjectType.ANIME,
            name = title,
            nameCn = title,
            ratingScore = publicScore,
        ),
    )

    private companion object {
        const val CAPTURE_TAG = "profile-shelf-cover-score-capture"
        const val FOLDER = "profile-shelf-cover-score"
    }
}

private class StaticShelfMarker(initial: CollectionMarks) : CollectionMarker {
    override val marks = MutableStateFlow(initial)
    override val failures: Flow<CollectionMarkFailure> = emptyFlow()
    override fun mark(origin: MarkOrigin, subjectId: Int, type: CollectionType) = Unit
    override fun undo(subjectId: Int) = Unit
}

private object IdleShelfEditing : CollectionEditing {
    override fun observeWork(subjectId: Int): Flow<Load<CollectionWork>> = emptyFlow()
    override suspend fun remove(subjectId: Int): Outcome<Unit> = error("截图不经收藏面板移除")
    override suspend fun save(work: CollectionWork, edits: CollectionEdits): CollectionSaveResult =
        error("截图不经收藏面板保存")
}
