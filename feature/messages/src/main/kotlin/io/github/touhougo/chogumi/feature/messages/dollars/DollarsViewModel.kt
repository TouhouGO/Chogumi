package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.lifecycle.viewModelScope
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.common.viewmodel.StateViewModel
import io.github.touhougo.chogumi.core.data.repository.DollarsRoom
import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.foundation.RejectReason
import io.github.touhougo.chogumi.core.foundation.mayHaveReachedServer
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.DollarsHistory
import io.github.touhougo.chogumi.core.res.R
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class DollarsState(
    val history: Load<DollarsHistory> = Load.Pending,
    val sending: Boolean = false,
    val sent: Int = 0,
)

internal class DollarsViewModel(private val room: DollarsRoom) : StateViewModel<DollarsState>(DollarsState()) {
    val failures = FailureNotices()
    private val queue = Mutex()

    /** 由页面的 RESUMED 作用域持有。切后台立即取消等待与读请求，只有用户提交的写操作归页面模型。 */
    suspend fun watch() {
        var failed = false
        while (currentCoroutineContext().isActive) {
            val failure = queue.withLock { read() }
            if (failure != null) {
                if (currentState.history is Load.Failed) return
                if (!failed) failures.post(failure)
                if (failure == Failure.SessionChanged || failure == Failure.NotLoggedIn ||
                    failure == Failure.Rejected(RejectReason.WEB_LOGIN_REQUIRED)
                ) return
            }
            failed = failure != null
            delay(if (failed) 10_000 else 1_500)
        }
    }

    private suspend fun read(): Failure? {
        val previous = currentState.history.valueOrNull()
        return when (val result = room.read(previous ?: DollarsHistory())) {
            is Outcome.Success -> {
                updateState { it.copy(history = Load.Ready(result.value)) }
                null
            }
            is Outcome.Failed -> {
                if (previous == null) updateState { it.copy(history = Load.Failed(result.failure)) }
                result.failure
            }
        }
    }

    /** 写和读串行。POST 不重试，只重读，看到新增的本人同文消息才让输入栏清空。 */
    fun send(text: String) {
        if (currentState.sending || text.isBlank() || currentState.history !is Load.Ready) return
        updateState { it.copy(sending = true) }
        viewModelScope.launch {
            val confirmed = queue.withLock {
                val before = currentState.history.valueOrNull() ?: return@withLock false
                val result = room.post(text)
                if (result is Outcome.Failed && !result.failure.mayHaveReachedServer()) {
                    failures.post(result.failure)
                    return@withLock false
                }
                repeat(2) { attempt ->
                    if (attempt > 0) delay(1_500)
                    val failure = read()
                    if (failure == Failure.SessionChanged) return@withLock false
                    if (currentState.history.valueOrNull()?.confirms(before, text) == true) return@withLock true
                }
                failures.post(R.string.composer_send_unsure)
                false
            }
            updateState { it.copy(sending = false, sent = if (confirmed) it.sent + 1 else it.sent) }
        }
    }
}
