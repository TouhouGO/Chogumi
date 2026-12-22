package io.github.touhougo.chogumi.feature.messages

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.github.touhougo.chogumi.core.common.draft.ComposerDraft
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.reader.ComposerFields
import io.github.touhougo.chogumi.core.reader.ComposerSheet
import io.github.touhougo.chogumi.core.reader.ComposerState
import io.github.touhougo.chogumi.core.reader.ComposerTitle
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.LoginGate
import io.github.touhougo.chogumi.core.ui.theme.ChogumiDimens
import io.github.touhougo.chogumi.feature.messages.chat.ChatInput
import kotlinx.coroutines.flow.drop

/** 折叠与展开只切换编辑界面，正文、主题、选区、草稿归属与发送回执共用一份。 */
@Composable
internal fun PmInput(
    peer: String,
    target: PmReplyTarget,
    latest: Int?,
    state: ComposerState<PmReplyTarget>,
    failures: FailureNotices,
    expanded: Boolean,
    onExpand: (Boolean) -> Unit,
    gate: LoginGate,
    onLatest: () -> Unit,
    onChange: (ComposerDraft) -> Unit,
    onSent: () -> Unit,
    onSend: (ComposerDraft) -> Unit,
) {
    if (state.sent && !expanded) {
        LaunchedEffect(Unit) { onSent() }
        return
    }
    val title = rememberTextFieldState(state.title)
    val body = rememberTextFieldState(state.text)
    val changed by rememberUpdatedState(onChange)
    LaunchedEffect(body, title) {
        snapshotFlow { ComposerDraft(title.text.toString(), body.text.toString()) }.drop(1).collect { changed(it) }
    }
    if (expanded) {
        ComposerSheet(
            title = stringResource(if (target.threadId == null) R.string.pm_write_to else R.string.composer_reply_floor, peer),
            sending = state.sending,
            sent = state.sent,
            failures = failures,
            onDismiss = { onExpand(false) },
            onSend = gate.guard { draft: ComposerDraft, _: String -> onSend(draft) },
            fields = ComposerFields(title, body),
            onChange = onChange,
            verify = false,
            quote = target.quote,
            maxLength = PM_MAX_LENGTH,
            titleField = ComposerTitle.OPTIONAL,
        )
        return
    }
    androidx.compose.foundation.layout.Column {
        val previous = target.threadId != latest
        if (previous || title.text.isNotBlank()) {
            Row(Modifier.padding(horizontal = ChogumiDimens.ScreenPadding), verticalAlignment = Alignment.CenterVertically) {
                val label = if (title.text.isNotBlank()) {
                    stringResource(R.string.pm_new_subject, title.text.toString())
                } else {
                    stringResource(R.string.pm_reply_thread, target.quote?.author.orEmpty())
                }
                Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (previous) {
                    IconButton(onClick = { gate.run(onLatest) }, enabled = !state.sending) {
                        Icon(painterResource(R.drawable.close_24), stringResource(R.string.pm_latest_thread))
                    }
                }
            }
        }
        ChatInput(
            body = body,
            hint = stringResource(R.string.pm_message_hint),
            enabled = !state.sending,
            send = gate.guard { onSend(ComposerDraft(title.text.toString().trim(), body.text.toString())) },
            maxLength = PM_MAX_LENGTH,
            trailing = {
                IconButton(onClick = { onExpand(true) }, enabled = !state.sending) {
                    Icon(painterResource(R.drawable.open_in_full_24), stringResource(R.string.pm_expand_editor))
                }
            },
        )
    }
}

private const val PM_MAX_LENGTH = 1000
