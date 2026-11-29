package io.github.touhougo.chogumi.shell

import androidx.lifecycle.viewModelScope
import io.github.touhougo.chogumi.core.data.repository.FaultablePreferencesRepository
import io.github.touhougo.chogumi.core.data.repository.NotificationRepository
import io.github.touhougo.chogumi.core.data.repository.TestMain
import io.github.touhougo.chogumi.core.data.repository.TestResources
import io.github.touhougo.chogumi.core.data.repository.awaitUntil
import io.github.touhougo.chogumi.core.data.repository.noWebClient
import io.github.touhougo.chogumi.core.data.repository.testAuthRepository
import io.github.touhougo.chogumi.core.data.repository.testFriendsRepository
import io.github.touhougo.chogumi.core.data.repository.testTokenStore
import io.github.touhougo.chogumi.core.data.repository.testWebSessionRepository
import io.github.touhougo.chogumi.core.foundation.testing.testAppTime
import io.github.touhougo.chogumi.core.model.ExperienceMode
import io.github.touhougo.chogumi.core.network.AuthConfig
import io.github.touhougo.chogumi.core.network.api.NextApi
import io.github.touhougo.chogumi.core.network.api.UserApi
import io.ktor.client.engine.mock.respond
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [ShellViewModel] 恢复会话与偏好后持续将个人评分封面角标偏好映入 [ShellState.personalCoverScores]，与公共评分及专注模式互不干扰。 */
class ShellViewModelTest {

    @Test
    fun `恢复完成后personalCoverScores跟随偏好流更新且不受公共评分与专注模式影响`() = runBlocking {
        val resources = TestResources()
        val main = TestMain()
        main.install()
        var vm: ShellViewModel? = null
        try {
            val tokens = testTokenStore(resources, 7)
            val client = resources.apiClient {
                respond("""{"data":[],"total":0}""", headers = headersOf("Content-Type", "application/json"))
            }
            val prefs = FaultablePreferencesRepository(resources).repository
            val auth = testAuthRepository(
                resources,
                client,
                tokens,
                AuthConfig("fixture", "fixture", "chogumi://oauth/callback"),
                resources.scope,
            )
            val notices = NotificationRepository(
                NextApi(client),
                tokens,
                testWebSessionRepository(tokens, resources.own(noWebClient())),
                prefs,
                resources.scope,
            )
            vm = withContext(main.dispatcher) {
                ShellViewModel(
                    auth,
                    prefs,
                    notices,
                    testFriendsRepository(resources, UserApi(client), tokens),
                    testAppTime(1_791_763_200_000L),
                )
            }
            val shell = requireNotNull(vm)
            awaitUntil("本地会话与偏好恢复完成") { !shell.uiState.value.initializing }
            assertTrue(shell.uiState.value.personalCoverScores)

            prefs.setShowPersonalCoverScores(false)
            prefs.setExperienceMode(ExperienceMode.FOCUS)
            awaitUntil("专注模式与个人封面评分关闭均已反映到 ShellState") {
                !shell.uiState.value.features.community && !shell.uiState.value.personalCoverScores
            }
            assertFalse(shell.uiState.value.features.community)
            assertEquals(false, shell.uiState.value.personalCoverScores)

            prefs.setShowPersonalCoverScores(true)
            prefs.setShowPublicRatings(false)
            awaitUntil("公共评分关闭与个人封面评分开启均已反映到 ShellState") {
                !shell.uiState.value.features.publicRatings && shell.uiState.value.personalCoverScores
            }
            assertFalse(shell.uiState.value.features.coverScores)
            assertTrue(shell.uiState.value.personalCoverScores)
        } finally {
            main.uninstall(listOfNotNull(vm?.viewModelScope))
            resources.close()
        }
    }
}
