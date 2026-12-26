package io.github.touhougo.chogumi.feature.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.model.AppIcon
import io.github.touhougo.chogumi.core.model.CommentSortPreference
import io.github.touhougo.chogumi.core.model.CoverQuality
import io.github.touhougo.chogumi.core.model.ExperienceMode
import io.github.touhougo.chogumi.core.model.ReadingTextSize
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.ThemeMode
import io.github.touhougo.chogumi.core.model.ThemePreferences
import io.github.touhougo.chogumi.core.ui.common.navigation.SettingsSection
import io.github.touhougo.chogumi.core.ui.testing.PageSheetTestHost
import io.github.touhougo.chogumi.core.ui.testing.VisualCapture
import io.github.touhougo.chogumi.core.ui.testing.saveScreenshot
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 设置 › 评分与社区页「公共评分 / 我的评分 / 社区」三组在三档宽度、浅深两色与默认/独立可用态下的截图。 */
@VisualCapture
@RunWith(AndroidJUnit4::class)
class RatingsCommunityScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private var dark by mutableStateOf(false)
    private var uiState by mutableStateOf(PreferenceSettingsUiState())

    @Test
    fun `448dp浅深色`() = capture(width = 448, height = 920, fontScale = 1f, prefix = "448")

    @Test
    fun `380dp字号一点一倍浅深色`() = capture(width = 380, height = 960, fontScale = 1.1f, prefix = "380-font1.1")

    @Test
    fun `800dp浅深色`() = capture(width = 800, height = 820, fontScale = 1f, prefix = "800")

    private fun capture(width: Int, height: Int, fontScale: Float, prefix: String) {
        val failures = FailureNotices()
        compose.setContent {
            val density = LocalDensity.current
            val screenWidth = LocalConfiguration.current.screenWidthDp
            val fittedDensity = Density(
                density = density.density * screenWidth / width,
                fontScale = fontScale,
            )
            CompositionLocalProvider(LocalDensity provides fittedDensity) {
                ChogumiTheme(darkTheme = dark) {
                    Box(Modifier.width(width.dp).height(height.dp).testTag(CAPTURE_TAG)) {
                        PageSheetTestHost {
                            val rows = ratingsCommunityGroups(uiState, NoOpPreferenceSettingsActions)
                            SettingsListPage(
                                title = stringResource(SettingsSection.RATINGS_COMMUNITY.title),
                                failures = failures,
                                onBack = {},
                            ) { settingsGroups(rows) }
                        }
                    }
                }
            }
        }
        val states = listOf(
            "default" to PreferenceSettingsUiState(),
            "focus-public-off" to PreferenceSettingsUiState(
                experienceMode = ExperienceMode.FOCUS,
                showDollars = true,
                showPublicRatings = false,
                showPersonalCoverScores = true,
            ),
        )
        for ((stateName, targetState) in states) {
            for (night in listOf(false, true)) {
                compose.runOnIdle {
                    uiState = targetState
                    dark = night
                }
                compose.waitForIdle()
                val bitmap = compose.onNodeWithTag(CAPTURE_TAG).captureToImage().asAndroidBitmap()
                saveScreenshot(FOLDER, "$prefix-$stateName-${if (night) "dark" else "light"}", bitmap)
            }
        }
    }

    private companion object {
        const val CAPTURE_TAG = "settings-ratings-community-capture"
        const val FOLDER = "settings-ratings-community"
    }
}

private object NoOpPreferenceSettingsActions : PreferenceSettingsActions {
    override fun onThemeModeChange(value: ThemeMode) = Unit
    override fun onExperienceModeChange(value: ExperienceMode) = Unit
    override fun onShowFriendMarksChange(value: Boolean) = Unit
    override fun onShowDollarsChange(value: Boolean) = Unit
    override fun onCommentSortPreferenceChange(value: CommentSortPreference) = Unit
    override fun onShowPublicRatingsChange(value: Boolean) = Unit
    override fun onShowCoverScoresChange(value: Boolean) = Unit
    override fun onShowPersonalCoverScoresChange(value: Boolean) = Unit
    override fun onToWatchLimitChange(value: Int) = Unit
    override fun onProgressDefaultTypeChange(value: SubjectType?) = Unit
    override fun onExploreSearchAllChange(value: Boolean) = Unit
    override fun onExploreResumeChange(value: Boolean) = Unit
    override fun onReadingTextSizeChange(value: ReadingTextSize) = Unit
    override fun onCoverQualityChange(value: CoverQuality) = Unit
    override fun onSimpleBackChange(value: Boolean) = Unit
    override fun onThemePreferencesChange(value: ThemePreferences) = Unit
    override fun onDisplayScaleChange(value: Int) = Unit
    override fun onRefreshRateChange(value: Int) = Unit
    override fun onAppIconChange(value: AppIcon) = Unit
}
