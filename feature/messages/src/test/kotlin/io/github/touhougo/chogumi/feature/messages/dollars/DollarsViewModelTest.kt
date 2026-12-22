package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.lifecycle.viewModelScope
import io.github.touhougo.chogumi.core.data.repository.DollarsRoom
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
