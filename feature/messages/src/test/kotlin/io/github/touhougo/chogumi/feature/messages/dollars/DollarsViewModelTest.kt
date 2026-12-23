package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.lifecycle.viewModelScope
import io.github.touhougo.chogumi.core.data.repository.DollarsRoom
import io.github.touhougo.chogumi.core.data.repository.RoomNotes
import io.github.touhougo.chogumi.core.data.repository.TestMain
import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.DollarsHistory
import io.github.touhougo.chogumi.core.model.DollarsMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class DollarsViewModelTest {
    @Test
    fun 恢复翻阅位置不影响未读且草稿保留提及对象() {
        val rows = listOf(message("前", 1), message("后", 2), message("新", 3))
        val notes = RoomNotes(read = rows[1].key, anchor = rows[0].key, draft = "@用户 ", mentions = mapOf("用户" to 42))
        val restored = RoomNotes.decode(notes.encode())
        assertEquals(notes, restored)
        assertEquals(0, restored.resumeIndex(rows))
        assertEquals(2, restored.copy(anchor = "expired").resumeIndex(rows))
        assertEquals(1, restored.copy(anchor = null, read = rows[0].key).resumeIndex(rows))
    }

    private fun message(text: String, stamp: Long, mine: Boolean = true) =
        DollarsMessage("reused", if (mine) 42 else 7, "昵称", null, stamp, text, mine)

    @Test
    fun overlapPreservesDistinctSameSecondMessagesAndBoundedHistory() {
        val old = message("旧", 100)
        val previous = DollarsHistory().merge(listOf(old))
        val next = previous.merge(listOf(old, message("新", 100), message("旧", 100, false)))
        assertEquals(99L, next.since)
        assertEquals(listOf("旧", "新", "旧"), next.messages.map { it.body })
        assertTrue(next.confirms(previous, "新"))
        assertFalse(next.confirms(previous, "旧"))
        val many = next.merge((101L..601).reversed().map { message("同文", it) })
        assertEquals(500, many.messages.size)
        assertEquals(102L, many.messages.first().timestamp)
        assertEquals(600L, many.since)
    }

    @Test
    fun timeoutAndDoubleTapPostOnceAndOnlyConfirmNewOwnMessage() = runBlocking {
        val main = TestMain()
        main.install()
        var reads = 0
        var posts = 0
        val room = object : DollarsRoom {
            override val viewer = 42
            override suspend fun collection(subjectId: Int) = Outcome.Success(null)
            override suspend fun notes() = Outcome.Success(RoomNotes())
            override suspend fun save(notes: RoomNotes) = Outcome.Success(Unit)
            override suspend fun sync(history: DollarsHistory, older: Boolean, refresh: Boolean) = error("未开启组件")
            override suspend fun authorize(token: String) = error("未授权")
            override fun disconnect() = Unit
            override suspend fun react(id: Long, emoji: String) = error("未授权")
            override suspend fun voice(address: String) = error("未请求语音")
            override suspend fun upload(bytes: ByteArray, audio: Boolean) = error("未授权")

            override suspend fun read(previous: DollarsHistory): Outcome<DollarsHistory> {
                reads++
                return Outcome.Success(previous.merge(listOf(message("正文", 100L + reads))))
            }

            override suspend fun post(message: String): Outcome<Unit> {
                posts++
                return Outcome.Failed(Failure.Timeout)
            }
        }
        val model = DollarsViewModel(room)
        try {
            withTimeout(5_000) {
                withContext(main.dispatcher) {
                    model.watch()
                    assertEquals(0, reads)
                    model.handle(ChatEvent.Edit { it.copy(enhanced = false) })
                }
                val watch = launch(main.dispatcher) { model.watch() }
                model.uiState.first { it.history.valueOrNull() != null }
                watch.cancelAndJoin()
                withContext(main.dispatcher) {
                    model.send("正文")
                    model.send("正文")
                }
                model.uiState.first { it.sent == 1 && !it.sending }
                assertEquals(1, posts)
                assertEquals(2, reads)
            }
        } finally {
            main.uninstall(listOf(model.viewModelScope))
        }
    }
}
