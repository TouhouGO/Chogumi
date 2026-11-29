package io.github.touhougo.chogumi.feature.settings

import android.app.Application
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.data.repository.DisplayScaleRepository
import io.github.touhougo.chogumi.core.data.repository.PreferencesRepository
import io.github.touhougo.chogumi.core.data.repository.TestResources
import io.github.touhougo.chogumi.core.data.repository.WAIT_BUDGET_MS
import io.github.touhougo.chogumi.core.model.AppIcon
import io.github.touhougo.chogumi.core.model.CommentSortPreference
import io.github.touhougo.chogumi.core.model.DisplayScale
import io.github.touhougo.chogumi.core.model.ExperienceMode
import io.github.touhougo.chogumi.core.ui.common.navigation.SettingsSection
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinIsolatedContext
import org.koin.core.KoinApplication
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 设置 › 评分与社区：社区分组下的评论排序四档单选写回偏好，专注模式下随社区开关一起置灰并保留原值。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-sw411dp-w411dp-h891dp")
class RatingsCommunitySettingsTest {

    @get:Rule(order = 0)
    val resources = TestResources()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private fun newPreferences(): PreferencesRepository {
        val dir = resources.directory("ratings-community-prefs")
        val dataStore = PreferenceDataStoreFactory.create(scope = resources.scope) {
            File(dir, "prefs.preferences_pb")
        }
        return PreferencesRepository(dataStore)
    }

    private fun awaitUi(condition: () -> Boolean) {
        compose.waitUntil(WAIT_BUDGET_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    }

    private fun mountScreen(preferences: PreferencesRepository): KoinApplication {
        val koin = koinApplication {
            modules(
                module {
                    single { preferences }
                    single { DisplayScaleRepository(DisplayScale.SYSTEM) {} }
                    single<AppIcons> {
                        object : AppIcons {
                            override suspend fun current(): AppIcon = AppIcon.DEFAULT
                            override suspend fun select(icon: AppIcon) = Unit
                        }
                    }
                    viewModelOf(::PreferenceSettingsViewModel)
                },
            )
        }
        compose.setContent {
            KoinIsolatedContext(koin) {
                ChogumiTheme {
                    PreferenceSettingsScreen(
                        section = SettingsSection.RATINGS_COMMUNITY,
                        onBack = {},
                        groups = ::ratingsCommunityGroups,
                    )
                }
            }
        }
        return koin
    }

    @Test
    fun `评分与社区页显示评论排序四档并把选择写入偏好`() {
        val preferences = newPreferences()
        val observedSort = AtomicReference(CommentSortPreference.DEFAULT)
        resources.scope.launch { preferences.commentSortPreference.collect { observedSort.set(it) } }
        val koin = mountScreen(preferences)
        try {
            compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasText("评论排序"))
            compose.onNodeWithText("评论排序").assertExists()
            listOf("楼层顺序", "最热", "最新", "记忆上次").forEach { option ->
                compose.onNode(hasText(option) and hasClickAction()).assertExists().assertIsEnabled()
            }
            compose.onNode(hasText("楼层顺序") and hasClickAction()).assertIsSelected()

            compose.onNode(hasText("记忆上次") and hasClickAction()).performClick()
            awaitUi { observedSort.get() == CommentSortPreference.REMEMBER }
            compose.waitForIdle()
            compose.onNode(hasText("记忆上次") and hasClickAction()).assertIsSelected()
            assertEquals(CommentSortPreference.REMEMBER, observedSort.get())
        } finally {
            koin.close()
        }
    }

    @Test
    fun `专注模式开启时评论排序四档置灰且保留已选偏好`() {
        val preferences = newPreferences()
        runBlocking { preferences.setCommentSortPreference(CommentSortPreference.LATEST) }
        val observedMode = AtomicReference(ExperienceMode.FULL)
        val observedSort = AtomicReference(CommentSortPreference.DEFAULT)
        resources.scope.launch { preferences.experienceMode.collect { observedMode.set(it) } }
        resources.scope.launch { preferences.commentSortPreference.collect { observedSort.set(it) } }
        val koin = mountScreen(preferences)
        try {
            compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasText("评论排序"))
            awaitUi { observedSort.get() == CommentSortPreference.LATEST }
            compose.waitForIdle()
            compose.onNode(hasText("最新") and hasClickAction()).assertIsSelected()

            compose.onNode(hasText("专注模式") and isToggleable()).performClick()
            awaitUi { observedMode.get() == ExperienceMode.FOCUS }
            compose.waitForIdle()

            listOf("楼层顺序", "最热", "最新", "记忆上次").forEach { option ->
                compose.onNode(hasText(option) and hasClickAction()).assertIsNotEnabled()
            }
            assertEquals(CommentSortPreference.LATEST, observedSort.get())
        } finally {
            koin.close()
        }
    }

    @Test
    fun `评分与社区页拆分为公共评分_我的评分_社区三组且两个封面评分开关互不干扰`() {
        val preferences = newPreferences()
        val observedPublicRatings = AtomicReference(true)
        val observedPublicCover = AtomicReference(true)
        val observedPersonalCover = AtomicReference(true)
        val observedMode = AtomicReference(ExperienceMode.FULL)
        resources.scope.launch { preferences.showPublicRatings.collect { observedPublicRatings.set(it) } }
        resources.scope.launch { preferences.showCoverScores.collect { observedPublicCover.set(it) } }
        resources.scope.launch { preferences.showPersonalCoverScores.collect { observedPersonalCover.set(it) } }
        resources.scope.launch { preferences.experienceMode.collect { observedMode.set(it) } }

        val koin = mountScreen(preferences)
        try {
            compose.onNodeWithText("公共评分").assertExists()
            compose.onNodeWithText("我的评分").assertExists()
            compose.onNodeWithText("评分").assertDoesNotExist()
            compose.onNodeWithText("个人主页收藏、进度页按评分排序时").assertExists()

            compose.onNodeWithTag(PublicCoverScoresSwitchTag).assertExists().assertIsEnabled().assertIsOn()
            compose.onNodeWithTag(PersonalCoverScoresSwitchTag).assertExists().assertIsEnabled().assertIsOn()

            // 关闭公共评分：公共封面评分置灰，我的评分下的封面显示评分保持可点且已开
            compose.onNode(hasText("显示公共评分") and isToggleable()).performClick()
            awaitUi { !observedPublicRatings.get() }
            compose.waitForIdle()
            compose.onNodeWithTag(PublicCoverScoresSwitchTag).assertIsNotEnabled()
            compose.onNodeWithTag(PersonalCoverScoresSwitchTag).assertIsEnabled().assertIsOn()

            // 开启专注模式：我的评分下的封面显示评分仍保持可点
            compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasText("专注模式"))
            compose.onNode(hasText("专注模式") and isToggleable()).performClick()
            awaitUi { observedMode.get() == ExperienceMode.FOCUS }
            compose.waitForIdle()
            compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasText("我的评分"))
            compose.onNodeWithTag(PersonalCoverScoresSwitchTag).assertIsEnabled().assertIsOn()

            // 单独关闭我的评分下的封面显示评分：只写 showPersonalCoverScores，不动公共 showCoverScores
            compose.onNodeWithTag(PersonalCoverScoresSwitchTag).performClick()
            awaitUi { !observedPersonalCover.get() }
            compose.waitForIdle()
            compose.onNodeWithTag(PersonalCoverScoresSwitchTag).assertIsOff()
            assertEquals(true, observedPublicCover.get())
            assertEquals(false, observedPersonalCover.get())
        } finally {
            koin.close()
        }
    }

    @Test
    fun `评分与社区分组标题暴露无障碍标题语义`() {
        val koin = mountScreen(newPreferences())
        try {
            val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
            compose.onNodeWithText("公共评分").assert(isHeading)
            compose.onNodeWithText("我的评分").assert(isHeading)
            compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasText("社区"))
            compose.onNodeWithText("社区").assert(isHeading)
        } finally {
            koin.close()
        }
    }

    @Test
    fun `两个同名封面评分开关暴露分组归属读屏文本且保留副行说明`() {
        val koin = mountScreen(newPreferences())
        try {
            val publicConfig = compose.onNodeWithTag(PublicCoverScoresSwitchTag).fetchSemanticsNode().config
            val personalConfig = compose.onNodeWithTag(PersonalCoverScoresSwitchTag).fetchSemanticsNode().config

            assertFalse(SemanticsProperties.ContentDescription in publicConfig)
            assertFalse(SemanticsProperties.ContentDescription in personalConfig)
            assertEquals(
                listOf("公共评分，封面显示评分"),
                publicConfig[SemanticsProperties.Text].map { it.text },
            )
            assertEquals(
                listOf("我的评分，封面显示评分", "个人主页收藏、进度页按评分排序时"),
                personalConfig[SemanticsProperties.Text].map { it.text },
            )
        } finally {
            koin.close()
        }
    }
}
