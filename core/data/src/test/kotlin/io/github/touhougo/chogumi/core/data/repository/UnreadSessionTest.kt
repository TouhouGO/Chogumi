package io.github.touhougo.chogumi.core.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import io.github.touhougo.chogumi.core.data.token.TokenStore
import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.model.ExperienceMode
import io.github.touhougo.chogumi.core.network.api.NextApi
import io.github.touhougo.chogumi.core.network.testApiClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class UnreadSessionTest {
    private class Harness : AutoCloseable {
        private val dir = Files.createTempDirectory("unread-session").toFile()
        private val storesScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val tokens = PreferenceDataStoreFactory.create(scope = storesScope) { File(dir, "tokens.preferences_pb") }
        private val preferences = PreferenceDataStoreFactory.create(scope = storesScope) { File(dir, "preferences.preferences_pb") }
        val tokenStore = TokenStore(tokens)
        private val faultingWrite = CoroutineName("清已读收尾")
        private val failNextRead = AtomicBoolean()
        val settings = PreferencesRepository(object : DataStore<Preferences> by preferences {
            override val data = flow {
                if (currentCoroutineContext()[CoroutineName] == faultingWrite && failNextRead.getAndSet(false)) {
                    throw IOException("读偏好失败")
                }
                emitAll(preferences.data)
            }
        })
        private val observerDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val observerScope = CoroutineScope(SupervisorJob() + observerDispatcher)
        val requests = ConcurrentRequestRecorder()
        @Volatile var total = 8
        @Volatile var onNotify: suspend () -> Unit = {}
        @Volatile var onClear: suspend () -> Unit = {}
        @Volatile var clearStatus = HttpStatusCode.OK
        private val engine = MockEngine { request ->
            requests.record(request)
            when (request.url.encodedPath) {
                "/p1/notify" -> {
                    val count = total
                    onNotify()
                    respond("""{"data":[],"total":$count}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
                }
                "/p1/clear-notify" -> {
                    onClear()
                    respond("{}", clearStatus, headersOf(HttpHeaders.ContentType, "application/json"))
                }
                else -> error("意外请求")
            }
        }
        private val client = testApiClient(engine)
        val repository = NotificationRepository(NextApi(client), tokenStore, testWebSessionRepository(tokenStore, noWebClient()), settings, observerScope)

        suspend fun clearWithReadFailure(id: Int): Outcome<Unit> = withContext(faultingWrite) {
            onClear = { failNextRead.set(true) }
            val result = repository.markRead(id)
            assertEquals(false, failNextRead.get(), "应在这笔请求返回后触发读故障")
            result
        }

        suspend fun signIn(id: Int) {
            tokenStore.completeSession(tokenStore.beginSession("test-token-$id"), id, "user$id")
        }

        /**
         * 占住观察者的线程，让它错过 [block] 期间的中间拍。占住前确认它已处理之前的任务。
         * 它那一轮什么时候结束只有生产代码知道（锁内还要去 DataStore 读会话与开关）：调用方等 [NotificationRepository.unreadCount]，不等调度队列排空。
         */
        suspend fun whileObserverPaused(block: suspend () -> Unit) {
            val entered = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val blocker = observerScope.launch {
                entered.complete(Unit)
                release.await(10, TimeUnit.SECONDS)
            }
            withTimeout(WAIT_BUDGET_MS) { entered.await() }
            try {
                block()
            } finally {
                release.countDown()
            }
            blocker.join()
        }

        override fun close() {
            client.close()
            engine.close()
            cancelAndAwait(listOf(client, engine, observerScope, storesScope))
            observerDispatcher.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `观察者错过未认证中间拍换号仍清掉前账号未读数`() = runBlocking {
        Harness().use { h ->
            h.signIn(7)
            h.settings.setExperienceMode(ExperienceMode.FULL)
            h.repository.refreshUnreadCount()
            assertEquals(8, h.repository.unreadCount.value)

            h.whileObserverPaused { h.signIn(8) }

            awaitUntil("true到true也已经是另一个会话，未读数清零") { h.repository.unreadCount.value == 0 }
        }
    }

    @Test
    fun `通知在途切专注模式后迟到响应不能恢复未读数`() = runBlocking {
        Harness().use { h ->
            h.signIn(7)
            h.settings.setExperienceMode(ExperienceMode.FULL)
            h.repository.refreshUnreadCount()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.onNotify = { entered.complete(Unit); release.await() }
            val response = async(Dispatchers.IO) { h.repository.getNotifications() }
            withTimeout(WAIT_BUDGET_MS) { entered.await() }
            h.settings.setExperienceMode(ExperienceMode.FOCUS)
            awaitUntil("切到专注模式后未读数清零") { h.repository.unreadCount.value == 0 }
            release.complete(Unit)
            response.await()

            assertEquals(0, h.repository.unreadCount.value, "专注模式不接收在途的旧通知")
        }
    }

    @Test
    fun `清已读失败结束占用后新的刷新仍可发布`() = runBlocking {
        Harness().use { h ->
            h.signIn(7)
            h.settings.setExperienceMode(ExperienceMode.FULL)
            h.repository.refreshUnreadCount()
            h.clearStatus = HttpStatusCode.InternalServerError
            assertEquals(Outcome.Failed(Failure.Http(500)), h.repository.markAllAsRead())
            assertEquals(8, h.repository.unreadCount.value)

            h.total = 3
            h.repository.refreshUnreadCount()
            assertEquals(3, h.repository.unreadCount.value)
        }
    }

    @Test
    fun `清已读请求被取消后释放占用新的读取可发布`() = runBlocking {
        Harness().use { h ->
            h.signIn(7)
            h.settings.setExperienceMode(ExperienceMode.FULL)
            h.repository.refreshUnreadCount()
            val entered = CompletableDeferred<Unit>()
            val never = CompletableDeferred<Unit>()
            h.onClear = { entered.complete(Unit); never.await() }
            val clear = async(Dispatchers.IO) { h.repository.markRead(101) }
            withTimeout(WAIT_BUDGET_MS) { entered.await() }
            clear.cancel()
            clear.join()

            h.total = 4
            h.repository.refreshUnreadCount()
            assertEquals(4, h.repository.unreadCount.value)
        }
    }

    @Test
    fun `清已读成功后旧列表响应不能恢复已清零的数`() = runBlocking {
        Harness().use { h ->
            h.signIn(7)
            h.settings.setExperienceMode(ExperienceMode.FULL)
            h.repository.refreshUnreadCount()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.onNotify = { entered.complete(Unit); release.await() }
            val response = async(Dispatchers.IO) { h.repository.getNotifications() }
            withTimeout(WAIT_BUDGET_MS) { entered.await() }

            assertIs<Outcome.Success<Unit>>(h.repository.markAllAsRead())
            assertEquals(0, h.repository.unreadCount.value)
            release.complete(Unit)
            response.await()

            assertEquals(0, h.repository.unreadCount.value, "清已读后的计数不由旧GET倒退")
        }
    }

    @Test
    fun `清已读成功但收尾偏好读取失败仍返回成功并允许再次刷新`() = runBlocking {
        Harness().use { h ->
            h.signIn(7)
            h.settings.setExperienceMode(ExperienceMode.FULL)
            h.repository.refreshUnreadCount()
            val result = h.clearWithReadFailure(101)
            h.total = 9
            h.repository.refreshUnreadCount()
            assertEquals(9, h.repository.unreadCount.value)
            assertEquals(Outcome.Success(Unit), result)
        }
    }

    @Test
    fun `两笔清已读中一笔收尾失败只释放自身占用`() = runBlocking {
        Harness().use { h ->
            h.signIn(7)
            h.settings.setExperienceMode(ExperienceMode.FULL)
            h.repository.refreshUnreadCount()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.onClear = { entered.complete(Unit); release.await() }
            val first = async { h.repository.markRead(101) }
            withTimeout(WAIT_BUDGET_MS) { entered.await() }
            try {
                assertEquals(Outcome.Success(Unit), h.clearWithReadFailure(102))
                h.total = 9
                h.repository.refreshUnreadCount()
                assertEquals(8, h.repository.unreadCount.value)
            } finally {
                release.complete(Unit)
            }
            assertEquals(Outcome.Success(Unit), first.await())
            h.repository.refreshUnreadCount()
            assertEquals(9, h.repository.unreadCount.value)
        }
    }

    @Test
    fun `换号后旧清已读结束不能释放新账号的写入`() = runBlocking {
        Harness().use { h ->
            h.signIn(7)
            h.settings.setExperienceMode(ExperienceMode.FULL)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            h.onClear = { entered.complete(Unit); release.await() }
            val old = async { h.repository.markRead(101) }
            withTimeout(WAIT_BUDGET_MS) { entered.await() }
            h.signIn(8)
            h.repository.refreshUnreadCount()
            val nextEntered = CompletableDeferred<Unit>()
            val nextRelease = CompletableDeferred<Unit>()
            h.onClear = { nextEntered.complete(Unit); nextRelease.await() }
            val next = async { h.repository.markRead(102) }
            withTimeout(WAIT_BUDGET_MS) { nextEntered.await() }
            release.complete(Unit)
            try {
                assertEquals(Outcome.Failed(Failure.SessionChanged), old.await())
                h.total = 12
                h.repository.refreshUnreadCount()
                assertEquals(8, h.repository.unreadCount.value)
            } finally {
                nextRelease.complete(Unit)
            }
            assertEquals(Outcome.Success(Unit), next.await())
            h.repository.refreshUnreadCount()
            assertEquals(12, h.repository.unreadCount.value)
        }
    }
}
