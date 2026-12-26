package io.github.touhougo.chogumi.feature.settings

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.touhougo.chogumi.core.model.CommentSortPreference
import io.github.touhougo.chogumi.core.model.CoverQuality
import io.github.touhougo.chogumi.core.model.ExperienceMode
import io.github.touhougo.chogumi.core.model.ReadingTextSize
import io.github.touhougo.chogumi.core.model.RefreshRate
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.ThemeMode
import io.github.touhougo.chogumi.core.model.ToWatchLimit
import io.github.touhougo.chogumi.core.model.appFeatures
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.navigation.SettingsSection
import io.github.touhougo.chogumi.core.ui.composables.ConnectedChoiceGroup
import io.github.touhougo.chogumi.core.ui.composables.labelOrAllRes
import io.github.touhougo.chogumi.core.ui.composables.labelRes
import io.github.touhougo.chogumi.core.ui.composables.subjectTypeTabsOf
import io.github.touhougo.chogumi.core.ui.theme.screenModes
import org.koin.compose.viewmodel.koinViewModel

/**
 * 外观、首页/进度/探索、评分与社区三个分类页：同一个 [PreferenceSettingsViewModel]，[groups] 是这一页排哪几组。
 * 分类与它的组只在 [SettingsPageScreen] 里对应一次。
 */
@Composable
internal fun PreferenceSettingsScreen(
    section: SettingsSection,
    onBack: () -> Unit,
    groups: @Composable (PreferenceSettingsUiState, PreferenceSettingsActions) -> List<SettingsGroup>,
    modifier: Modifier = Modifier,
) {
    val viewModel: PreferenceSettingsViewModel = koinViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val rows = groups(uiState, viewModel)
    SettingsListPage(
        title = stringResource(section.title),
        failures = viewModel.failures,
        onBack = onBack,
        modifier = modifier,
    ) { settingsGroups(rows) }
}

/**
 * 外观：主题、配色、应用图标一组；界面大小、阅读字号、刷新率（这块屏只有一种刷新率时没有这一行）、封面画质一组；
 * 简单返回动画自成一组。
 */
@Composable
internal fun appearanceGroups(state: PreferenceSettingsUiState, actions: PreferenceSettingsActions): List<SettingsGroup> {
    val context = LocalContext.current
    val screen = remember(context) { context.screenModes() }
    val refreshRates = remember(screen) { RefreshRate.optionsFor(screen) }
    return listOf(
        SettingsGroup(
            key = "theme",
            title = null,
            rows = listOf<SettingsRow>(
                { index, count -> ThemeModeRow(index, count, state.themeMode, actions::onThemeModeChange) },
            ) + themeColorRows(state.themePreferences, actions::onThemePreferencesChange) + listOf<SettingsRow>(
                { index, count -> AppIconRow(index, count, state.appIcon, actions::onAppIconChange) },
            ),
        ),
        SettingsGroup(
            key = "size",
            title = null,
            rows = listOf<SettingsRow>(
                { index, count -> DisplayScaleRow(index, count, state.displayScale, actions::onDisplayScaleChange) },
                { index, count ->
                    ReadingTextSizeRow(index, count, state.readingTextSize, actions::onReadingTextSizeChange)
                },
            ) + if (refreshRates.size > 1) {
                listOf<SettingsRow>({ index, count ->
                    RefreshRateRow(
                        index, count, refreshRates, RefreshRate.effective(state.refreshRate, screen),
                        actions::onRefreshRateChange,
                    )
                })
            } else {
                emptyList()
            } + listOf<SettingsRow>(
                { index, count -> CoverQualityRow(index, count, state.coverQuality, actions::onCoverQualityChange) },
            ),
        ),
        SettingsGroup(
            key = "motion",
            title = null,
            rows = listOf<SettingsRow>(
                { index, count -> SimpleBackRow(index, count, state.simpleBack, actions::onSimpleBackChange) },
            ),
        ),
    )
}

/** 首页、进度与探索：首页待看数量、进度页默认分类、探索页搜索范围与自定义模块的浏览位置。 */
@Composable
internal fun homeProgressGroups(state: PreferenceSettingsUiState, actions: PreferenceSettingsActions): List<SettingsGroup> = listOf(
    SettingsGroup(
        key = "home",
        title = null,
        rows = listOf<SettingsRow>(
            { index, count -> ToWatchLimitRow(index, count, state.toWatchLimit, actions::onToWatchLimitChange) },
            { index, count ->
                ProgressDefaultTypeRow(index, count, state.progressDefaultType, actions::onProgressDefaultTypeChange)
            },
            { index, count ->
                ExploreSearchAllRow(index, count, state.exploreSearchAll, actions::onExploreSearchAllChange)
            },
            { index, count ->
                SwitchRow(
                    index = index,
                    count = count,
                    title = stringResource(R.string.settings_explore_resume),
                    checked = state.exploreResume,
                    onCheckedChange = actions::onExploreResumeChange,
                    details = { Text(stringResource(R.string.settings_explore_resume_details)) },
                )
            },
        ),
    ),
)

/**
 * 评分与社区：公共评分、我的评分、社区三组。互相置灰的项（公共封面评分跟着公共评分，好友标识与评论排序跟着专注模式）在同一组；
 * 子项能不能点读 [appFeatures] 里它所属的那一项，不在这里再判一次模式。「我的评分」下的封面评分与公共评分、专注模式独立，始终可点。
 */
@Composable
internal fun ratingsCommunityGroups(state: PreferenceSettingsUiState, actions: PreferenceSettingsActions): List<SettingsGroup> {
    val features = appFeatures(state.experienceMode, state.showPublicRatings, state.showCoverScores, state.showFriendMarks, state.showDollars)
    return listOf(
        SettingsGroup(
            key = "public_ratings",
            title = stringResource(R.string.settings_public_ratings_group),
            rows = listOf<SettingsRow>(
                { index, count ->
                    PublicRatingsRow(index, count, state.showPublicRatings, actions::onShowPublicRatingsChange)
                },
                { index, count ->
                    CoverScoresRow(
                        index, count, state.showCoverScores, features.publicRatings, actions::onShowCoverScoresChange,
                    )
                },
            ),
        ),
        SettingsGroup(
            key = "my_ratings",
            title = stringResource(R.string.settings_my_ratings_group),
            rows = listOf<SettingsRow>(
                { index, count ->
                    PersonalCoverScoresRow(
                        index, count, state.showPersonalCoverScores, actions::onShowPersonalCoverScoresChange,
                    )
                },
            ),
        ),
        SettingsGroup(
            key = "community",
            title = stringResource(R.string.settings_community),
            rows = listOf<SettingsRow>(
                { index, count ->
                    ExperienceModeRow(index, count, state.experienceMode, actions::onExperienceModeChange)
                },
                { index, count ->
                    FriendMarksRow(
                        index, count, state.showFriendMarks, features.community,
                        actions::onShowFriendMarksChange,
                    )
                },
                { index, count ->
                    SwitchRow(
                        index = index,
                        count = count,
                        title = stringResource(R.string.settings_show_dollars),
                        checked = state.showDollars,
                        onCheckedChange = actions::onShowDollarsChange,
                        enabled = features.community,
                    )
                },
                { index, count ->
                    CommentSortRow(
                        index, count, state.commentSortPreference, features.community,
                        actions::onCommentSortPreferenceChange,
                    )
                },
            ),
        ),
    )
}

@Composable
private fun ThemeModeRow(index: Int, count: Int, mode: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    ChoiceRow(
        index = index,
        count = count,
        title = stringResource(R.string.settings_theme),
        options = ThemeMode.entries,
        selected = mode,
        label = { option ->
            stringResource(
                when (option) {
                    ThemeMode.FOLLOW_SYSTEM -> R.string.theme_follow_system
                    ThemeMode.LIGHT -> R.string.theme_light
                    ThemeMode.DARK -> R.string.theme_dark
                },
            )
        },
        onSelect = onSelect,
    )
}

/**
 * 体验模式开关（完整 / 专注）。「专注模式」四个字说不出打开后少了什么，标题下一行写明隐藏的东西
 * （与 core:model `AppFeatures.community` 一致），两种状态都显示。
 */
@Composable
private fun ExperienceModeRow(index: Int, count: Int, mode: ExperienceMode, onCheckedChange: (ExperienceMode) -> Unit) {
    SwitchRow(
        index = index,
        count = count,
        title = stringResource(R.string.settings_experience_mode),
        checked = mode == ExperienceMode.FOCUS,
        onCheckedChange = { onCheckedChange(if (it) ExperienceMode.FOCUS else ExperienceMode.FULL) },
        details = { Text(stringResource(R.string.settings_experience_mode_details)) },
    )
}

/**
 * 好友标识开关：名字旁、头像底边的「好友」小牌画不画。小牌属于社区功能，所以紧跟专注模式；
 * 专注模式下本来就不画，这一行置灰（开关值保留，回到完整模式时照旧生效）。
 */
@Composable
private fun FriendMarksRow(
    index: Int,
    count: Int,
    showFriendMarks: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    SwitchRow(
        index = index,
        count = count,
        title = stringResource(R.string.settings_friend_marks),
        checked = showFriendMarks,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
    )
}

/**
 * 评论排序偏好（4 档互斥单选）：进评论区时的初始楼层排序。属于社区功能，专注模式下置灰（偏好值保留，回到完整模式时照旧生效）。
 */
@Composable
private fun CommentSortRow(
    index: Int,
    count: Int,
    preference: CommentSortPreference,
    enabled: Boolean,
    onSelect: (CommentSortPreference) -> Unit,
) {
    ChoiceRow(
        index = index,
        count = count,
        title = stringResource(R.string.settings_comment_sort),
        options = CommentSortPreference.entries,
        selected = preference,
        label = { stringResource(it.labelRes()) },
        onSelect = onSelect,
        enabled = enabled,
    )
}

/** 简单返回动画开关：开着时返回（手势与返回键）不演缩小预览，整页往回滑走，见 `chogumiPredictivePopTransition`。 */
@Composable
private fun SimpleBackRow(index: Int, count: Int, simpleBack: Boolean, onCheckedChange: (Boolean) -> Unit) {
    SwitchRow(
        index = index,
        count = count,
        title = stringResource(R.string.settings_simple_back),
        checked = simpleBack,
        onCheckedChange = onCheckedChange,
    )
}

/** 显示公共评分开关（显示 / 隐藏）。 */
@Composable
private fun PublicRatingsRow(index: Int, count: Int, showPublicRatings: Boolean, onCheckedChange: (Boolean) -> Unit) {
    SwitchRow(
        index = index,
        count = count,
        title = stringResource(R.string.settings_public_ratings),
        checked = showPublicRatings,
        onCheckedChange = onCheckedChange,
    )
}

/**
 * 封面显示评分开关：只管公共评分的封面角标（探索/搜索海报卡、拼盘及进度页按公共评分排序时）。它是公共评分的一处，所以和公共评分放在同一组；
 * 公共评分关掉时本来就不画公共封面分，这一行置灰（开关值保留，公共评分再打开时照旧生效）。
 */
@Composable
private fun CoverScoresRow(
    index: Int,
    count: Int,
    showCoverScores: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val title = stringResource(R.string.settings_cover_scores)
    SwitchRow(
        index = index,
        count = count,
        title = title,
        checked = showCoverScores,
        onCheckedChange = onCheckedChange,
        switchTag = PublicCoverScoresSwitchTag,
        accessibilityTitle = stringResource(
            R.string.settings_grouped_row_label,
            stringResource(R.string.settings_public_ratings_group),
            title,
        ),
        enabled = enabled,
    )
}

/**
 * 个人评分封面角标开关：标题与公共评分组复用「封面显示评分」，副行写明作用范围（个人主页收藏、进度页按评分排序时）；
 * 与公共评分和专注模式独立，始终可点。
 */
@Composable
private fun PersonalCoverScoresRow(
    index: Int,
    count: Int,
    showPersonalCoverScores: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val title = stringResource(R.string.settings_cover_scores)
    SwitchRow(
        index = index,
        count = count,
        title = title,
        checked = showPersonalCoverScores,
        onCheckedChange = onCheckedChange,
        switchTag = PersonalCoverScoresSwitchTag,
        accessibilityTitle = stringResource(
            R.string.settings_grouped_row_label,
            stringResource(R.string.settings_my_ratings_group),
            title,
        ),
        details = { Text(stringResource(R.string.settings_personal_cover_scores_details)) },
    )
}

internal const val PublicCoverScoresSwitchTag = "settings_public_cover_scores_switch"
internal const val PersonalCoverScoresSwitchTag = "settings_personal_cover_scores_switch"

/** 首页「待看」条数（4 档互斥单选，connected button group；放不下时末尾几项收进 overflow 菜单，见 M3 buttons.md）。 */
@Composable
private fun ToWatchLimitRow(index: Int, count: Int, limit: Int, onSelect: (Int) -> Unit) {
    ChoiceRow(
        index = index,
        count = count,
        title = stringResource(R.string.settings_to_watch_limit),
        options = ToWatchLimit.OPTIONS,
        selected = limit,
        label = { it.toString() },
        onSelect = onSelect,
    )
}

/**
 * 进度页启动时打开的分类：选项与进度页分类栏同一份（[subjectTypeTabsOf]），文字也同一份（[labelOrAllRes]）。
 * 「全部」是 null，而连通按钮组拿 null 当「一个都没选」，所以按分类栏里的位置选。
 * 六项放不下时由 [ConnectedChoiceGroup] 把末尾几项收进「更多」菜单（M3 button groups 的 overflow）。
 */
@Composable
private fun ProgressDefaultTypeRow(index: Int, count: Int, type: SubjectType?, onSelect: (SubjectType?) -> Unit) {
    val types = remember { subjectTypeTabsOf(includeAll = true) }
    ChoiceRow(
        index = index,
        count = count,
        title = stringResource(R.string.settings_progress_default_type),
        options = types.indices.toList(),
        selected = types.indexOf(type),
        label = { stringResource(types[it].labelOrAllRes()) },
        onSelect = { onSelect(types[it]) },
    )
}

/** 探索页搜索默认进入「全部」开关：只影响点探索页顶部搜索框的初始范围，入口行与货架不受影响。 */
@Composable
private fun ExploreSearchAllRow(index: Int, count: Int, exploreSearchAll: Boolean, onCheckedChange: (Boolean) -> Unit) {
    SwitchRow(
        index = index,
        count = count,
        title = stringResource(R.string.settings_explore_search_all),
        checked = exploreSearchAll,
        onCheckedChange = onCheckedChange,
        details = { Text(stringResource(R.string.settings_explore_search_all_details)) },
    )
}

/**
 * 刷新率：跟随系统加这块屏有的几档（[options] 来自 [RefreshRate.optionsFor]），[selected] 是存值在这块屏上的那一档。
 * 只有一种刷新率的屏不显示这一行，由调用方判。
 */
@Composable
private fun RefreshRateRow(index: Int, count: Int, options: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    ChoiceRow(
        index = index,
        count = count,
        title = stringResource(R.string.settings_refresh_rate),
        options = options,
        selected = selected,
        label = { option ->
            if (option == RefreshRate.SYSTEM) {
                stringResource(R.string.theme_follow_system)
            } else {
                stringResource(R.string.settings_refresh_rate_hz, option)
            }
        },
        onSelect = onSelect,
    )
}

/** 阅读字号（3 档互斥单选）。档位 → 字阶的映射在 core:ui 的 `ReaderTypography`，这里只写档位名。 */
@Composable
private fun ReadingTextSizeRow(index: Int, count: Int, size: ReadingTextSize, onSelect: (ReadingTextSize) -> Unit) {
    ChoiceRow(
        index = index,
        count = count,
        title = stringResource(R.string.settings_reading_text_size),
        options = ReadingTextSize.entries,
        selected = size,
        label = { option ->
            stringResource(
                when (option) {
                    ReadingTextSize.SMALL -> R.string.settings_reading_text_size_small
                    ReadingTextSize.STANDARD -> R.string.settings_reading_text_size_standard
                    ReadingTextSize.LARGE -> R.string.settings_reading_text_size_large
                },
            )
        },
        onSelect = onSelect,
    )
}

/** 封面画质（3 档互斥单选）。档位 → 取哪张图的规则在 core:ui 的 `coverUrlFor`，这里只写档位名。 */
@Composable
private fun CoverQualityRow(index: Int, count: Int, quality: CoverQuality, onSelect: (CoverQuality) -> Unit) {
    ChoiceRow(
        index = index,
        count = count,
        title = stringResource(R.string.settings_cover_quality),
        options = CoverQuality.entries,
        selected = quality,
        label = { option ->
            stringResource(
                when (option) {
                    CoverQuality.AUTO -> R.string.settings_cover_quality_auto
                    CoverQuality.LARGE -> R.string.settings_cover_quality_large
                    CoverQuality.ORIGINAL -> R.string.settings_cover_quality_original
                },
            )
        },
        onSelect = onSelect,
    )
}
