package io.github.touhougo.chogumi.feature.progress

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import io.github.touhougo.chogumi.core.model.CollectionType
import io.github.touhougo.chogumi.core.model.ContentDomains
import io.github.touhougo.chogumi.core.model.EpisodeBo
import io.github.touhougo.chogumi.core.model.EpisodeStatus
import io.github.touhougo.chogumi.core.model.ExperienceMode
import io.github.touhougo.chogumi.core.model.ProgressOrder
import io.github.touhougo.chogumi.core.model.ProgressSort
import io.github.touhougo.chogumi.core.model.SubjectBo
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.UserCollectionBo
import io.github.touhougo.chogumi.core.model.appFeatures
import io.github.touhougo.chogumi.core.model.sortProgress
import io.github.touhougo.chogumi.core.ui.common.LocalAppFeatures
import io.github.touhougo.chogumi.core.ui.common.LocalPersonalCoverScores
import io.github.touhougo.chogumi.core.ui.testing.PageSheetTestHost
import io.github.touhougo.chogumi.core.ui.testing.VisualCapture
import io.github.touhougo.chogumi.core.ui.testing.saveScreenshot
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import io.github.touhougo.chogumi.core.ui.theme.LocalWindowWidthSizeClass
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 进度页按个人评分、公共评分与最近更新三档排序在三档宽度及浅深两色下的截图。 */
@VisualCapture
@RunWith(AndroidJUnit4::class)
class ProgressCoverScoreCapture {

    @get:Rule
    val compose = createComposeRule()

    private var dark by mutableStateOf(false)
    private var sort by mutableStateOf(ProgressSort.MY_RATING)

    @Test
    fun `448dp浅深色`() = capture(
        width = 448,
        height = 760,
        fontScale = 1f,
        sizeClass = WindowWidthSizeClass.Compact,
        prefix = "448",
    )

    @Test
    fun `380dp字号一点一倍浅深色`() = capture(
        width = 380,
        height = 780,
        fontScale = 1.1f,
        sizeClass = WindowWidthSizeClass.Compact,
        prefix = "380-font1.1",
    )

    @Test
    fun `800dp浅深色`() = capture(
        width = 800,
        height = 620,
        fontScale = 1f,
        sizeClass = WindowWidthSizeClass.Medium,
        prefix = "800",
    )

    private fun capture(
        width: Int,
        height: Int,
        fontScale: Float,
        sizeClass: WindowWidthSizeClass,
        prefix: String,
    ) {
        val today = LocalDate.of(2026, 11, 29)
        val rawItems = listOf(
            progressItem(1, "葬送的芙莉莲", watched = 16, total = 28, myRate = 10, publicScore = 8.9),
            progressItem(2, "孤独摇滚！", watched = 8, total = 12, myRate = 9, publicScore = 8.4),
            progressItem(3, "迷宫饭", watched = 5, total = 24, myRate = 0, publicScore = 8.6),
        )
        val episodesMap = rawItems.associate { item ->
            val total = item.subject?.eps ?: 12
            item.subjectId to (1..total).map { ep ->
                EpisodeBo(
                    id = item.subjectId * 100 + ep,
                    subjectId = item.subjectId,
                    type = 0,
                    name = "EP $ep",
                    nameCn = "第 $ep 话",
                    sort = ep.toDouble(),
                    airdate = "2026-10-${(ep % 28 + 1).toString().padStart(2, '0')}",
                )
            }
        }
        val watchStates = rawItems.associate { item ->
            val eps = episodesMap.getValue(item.subjectId)
            item.subjectId to eps.take(item.epStatus).associate { it.id to EpisodeStatus.DONE }
        }
        val animePage = PROGRESS_TYPES.indexOf(SubjectType.ANIME)
        val failures = FailureNotices()
        val features = appFeatures(
            mode = ExperienceMode.FULL,
            showPublicRatings = true,
            showCoverScores = true,
            showFriendMarks = true,
        )

        compose.setContent {
            val density = LocalDensity.current
            val screenWidth = LocalConfiguration.current.screenWidthDp
            val fittedDensity = Density(
                density = density.density * screenWidth / width,
                fontScale = fontScale,
            )
            val order = ProgressOrder(sort)
            val sorted = sortProgress(rawItems, order, today, emptyMap(), episodesMap)
            val pages = PROGRESS_TYPES.mapIndexed { idx, _ -> if (idx == animePage) sorted else emptyList() }
            val uiState = ProgressUiState(
                order = order,
                publicRatings = true,
                selectedSubjectType = animePage,
                opened = true,
                pages = pages,
                watchStates = watchStates,
                episodesMap = episodesMap,
                syncedTypes = ContentDomains.toSet(),
                isLoading = false,
                today = today,
            )
            CompositionLocalProvider(
                LocalDensity provides fittedDensity,
                LocalWindowWidthSizeClass provides sizeClass,
                LocalAppFeatures provides features,
                LocalPersonalCoverScores provides true,
            ) {
                ChogumiTheme(darkTheme = dark) {
                    Surface(
                        modifier = Modifier.width(width.dp).height(height.dp).testTag(CAPTURE_TAG),
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        Box {
                            PageSheetTestHost {
                                ProgressContent(
                                    state = uiState,
                                    failures = failures,
                                    onSubjectClick = {},
                                    onQueryChange = {},
                                    onOpenFilters = {},
                                    onCloseFilters = {},
                                    onToggleCategory = {},
                                    onToggleTag = {},
                                    onClearFilters = {},
                                    onSelectSort = {},
                                    onSelectDirection = {},
                                    onSelectSubjectType = {},
                                    onSelectStatus = {},
                                    onRefresh = {},
                                    onOpenCollectionSheet = {},
                                    onRetryCollectionEpisodes = {},
                                    onSaveCollection = {},
                                    onRemoveCollection = {},
                                    onCloseCollectionSheet = {},
                                    onEpButtonTap = {},
                                    onMarkDone = {},
                                )
                            }
                        }
                    }
                }
            }
        }

        val sorts = listOf(
            "my-rating" to ProgressSort.MY_RATING,
            "public-rating" to ProgressSort.PUBLIC_RATING,
            "latest-aired" to ProgressSort.LATEST_AIRED,
        )
        for ((sortLabel, targetSort) in sorts) {
            for (night in listOf(false, true)) {
                compose.runOnIdle {
                    sort = targetSort
                    dark = night
                }
                compose.waitForIdle()
                val bitmap = compose.onNodeWithTag(CAPTURE_TAG).captureToImage().asAndroidBitmap()
                saveScreenshot(FOLDER, "$prefix-$sortLabel-${if (night) "dark" else "light"}", bitmap)
            }
        }
    }

    private fun progressItem(
        id: Int,
        title: String,
        watched: Int,
        total: Int,
        myRate: Int,
        publicScore: Double,
    ): UserCollectionBo = UserCollectionBo(
        subjectId = id,
        subjectType = SubjectType.ANIME,
        type = CollectionType.DOING,
        epStatus = watched,
        rate = myRate,
        subject = SubjectBo(
            id = id,
            type = SubjectType.ANIME,
            name = title,
            nameCn = title,
            eps = total,
            ratingScore = publicScore,
        ),
    )

    private companion object {
        const val CAPTURE_TAG = "progress-cover-score-capture"
        const val FOLDER = "progress-cover-score"
    }
}
