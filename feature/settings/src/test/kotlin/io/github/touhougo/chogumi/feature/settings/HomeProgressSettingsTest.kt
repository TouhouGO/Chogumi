package io.github.touhougo.chogumi.feature.settings

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.data.repository.DisplayScaleRepository
import io.github.touhougo.chogumi.core.data.repository.PreferencesRepository
import io.github.touhougo.chogumi.core.data.repository.TestResources
import io.github.touhougo.chogumi.core.data.repository.WAIT_BUDGET_MS
import io.github.touhougo.chogumi.core.model.AppIcon
import io.github.touhougo.chogumi.core.model.DisplayScale
import io.github.touhougo.chogumi.core.ui.common.navigation.SettingsSection
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.launch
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

/** 设置 › 首页、进度与探索：探索页搜索范围与继续浏览开关默认关闭，切换后写回本地偏好。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-sw380dp-w380dp-h800dp")
class HomeProgressSettingsTest {

    @get:Rule(order = 0)
    val resources = TestResources()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private fun newPreferences(): PreferencesRepository {
        val dir = resources.directory("home-progress-prefs")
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
                        section = SettingsSection.HOME_PROGRESS,
                        onBack = {},
                        groups = ::homeProgressGroups,
                    )
                }
            }
        }
        return koin
    }

    @Test
    fun 自定义模块继续浏览默认关闭_点按写回偏好且不改变搜索范围() {
        val preferences = newPreferences()
        val observed = AtomicReference<Boolean?>(null)
        resources.scope.launch { preferences.exploreResume.collect { observed.set(it) } }
        val koin = mountScreen(preferences)
        try {
            val toggle = compose.onNode(hasText("自定义模块继续浏览") and isToggleable())
            awaitUi { observed.get() == false }
            toggle.performScrollTo().assertIsOff()
            toggle.performClick()
            awaitUi { observed.get() == true }
            toggle.assertIsOn()
            compose.onNode(hasText("探索页搜索默认进入「全部」") and isToggleable()).assertIsOff()
            toggle.performClick()
            awaitUi { observed.get() == false }
            toggle.assertIsOff()
        } finally {
            koin.close()
        }
    }

    @Test
    fun `首页进度与探索页显示探索搜索默认进入全部开关_默认关闭并写回偏好`() {
        val preferences = newPreferences()
        val observed = AtomicReference(false)
        resources.scope.launch { preferences.exploreSearchAll.collect { observed.set(it) } }
        val koin = mountScreen(preferences)
        try {
            compose.onNodeWithText("首页、进度与探索").assertExists()
            compose.onNodeWithText("点探索页顶部搜索框时不限定当前分类，可看搜索历史并跨分类搜索").assertExists()
            val switchNode = compose.onNode(hasText("探索页搜索默认进入「全部」") and isToggleable())
            switchNode.assertExists().assertIsOff()

            switchNode.performClick()
            awaitUi { observed.get() }
            compose.waitForIdle()
            switchNode.assertIsOn()
            assertEquals(true, observed.get())

            switchNode.performClick()
            awaitUi { !observed.get() }
            compose.waitForIdle()
            switchNode.assertIsOff()
            assertEquals(false, observed.get())
        } finally {
            koin.close()
        }
    }
}
