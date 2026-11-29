package io.github.touhougo.chogumi.feature.settings

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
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
}
