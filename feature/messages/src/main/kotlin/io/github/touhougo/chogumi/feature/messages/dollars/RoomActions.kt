package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.github.touhougo.chogumi.core.common.bbcode.SmileyCatalog
import io.github.touhougo.chogumi.core.common.bbcode.copyTextOf
import io.github.touhougo.chogumi.core.common.bbcode.smileyTextOf
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.COMMON_REACTIONS
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.reader.ReactionMenuAction
import io.github.touhougo.chogumi.core.reader.ReactionPicker
import io.github.touhougo.chogumi.core.reader.ReactionPickerState
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.rememberTextCopier
import io.github.touhougo.chogumi.core.ui.composables.ConfirmDialog

/** 聊天室只提供动作和组件的表情码。菜单、贴贴排列和选中态都由楼层共用的 [ReactionPicker] 画。 */
@Composable
internal fun RoomActions(
    picker: ReactionPickerState,
    row: DollarsMessage,
    state: DollarsState,
    event: (ChatEvent) -> Unit,
    react: ((String) -> Unit)?,
    onReply: (DollarsMessage) -> Unit,
    onMention: (DollarsMessage) -> Unit,
    onAuthorize: () -> Unit,
) {
    val copy = rememberTextCopier()
    val other = row.uid > 0 && !row.mine
    val saved = row.key in state.notes.saved
    var blocking by remember(row.key) { mutableStateOf(false) }
    var withdrawing by remember(row.key) { mutableStateOf(false) }
    val current = row.reactions[state.viewer]?.code
    val message = buildList {
        if (react != null) {
            add(ReactionMenuAction(stringResource(R.string.reply), R.drawable.reply_24) { onReply(row) })
        }
        if (other) {
            add(ReactionMenuAction(stringResource(R.string.dollars_mention, row.name), R.drawable.alternate_email_24) { onMention(row) })
        }
        add(ReactionMenuAction(stringResource(R.string.dollars_copy), R.drawable.content_copy_24) { copy(copyTextOf(row.content)) })
        add(ReactionMenuAction(
            stringResource(if (saved) R.string.dollars_unsave else R.string.dollars_saved),
            if (saved) R.drawable.bookmark_filled_24 else R.drawable.bookmark_24,
        ) {
            event(ChatEvent.Edit { it.copy(saved = if (saved) it.saved - row.key else it.saved + row.key) })
        })
    }
    val person = if (state.canManage(row)) listOf(
        ReactionMenuAction(stringResource(R.string.dollars_edit), R.drawable.edit_24) {
            if (state.authorized) event(ChatEvent.BeginEdit(row)) else onAuthorize()
        },
        ReactionMenuAction(stringResource(R.string.dollars_withdraw), R.drawable.undo_24) {
            if (state.authorized) withdrawing = true else onAuthorize()
        },
    ) else if (other) listOf(
        ReactionMenuAction(stringResource(R.string.dollars_block), R.drawable.block_24) { blocking = true },
    ) else emptyList()
    ReactionPicker(
        state = picker,
        palette = COMMON_REACTIONS,
        selected = current?.let(SmileyCatalog::reactionOfCode),
        onPick = react?.let { toggle ->
            { value ->
                // 再点已选项交出 null。组件以原码切换，取消时也要把同一个字符串发回去。
                val code = if (value == null) current else SmileyCatalog.codeOfReaction(value)?.let(::smileyTextOf)
                code?.let(toggle)
            }
        },
        actionGroups = listOf(message, person),
    )
    if (withdrawing) {
        ConfirmDialog(
            target = row,
            title = stringResource(R.string.dollars_withdraw_title),
            text = stringResource(R.string.dollars_withdraw_detail),
            confirmLabel = stringResource(R.string.dollars_withdraw),
            confirmEnabled = state.canManage(row) && state.authorized && !state.working,
            destructive = true,
            icon = R.drawable.undo_24,
            onDismiss = { withdrawing = false },
            onConfirm = { event(ChatEvent.Revise(it, null)) },
        )
    }
    if (blocking) {
        ConfirmDialog(
            target = row,
            title = stringResource(R.string.dollars_block_title, row.name),
            text = stringResource(R.string.dollars_block_detail),
            confirmLabel = stringResource(R.string.confirm),
            destructive = true,
            icon = R.drawable.block_24,
            onDismiss = {
                blocking = false
                picker.openForAnchor()
            },
            onConfirm = { author ->
                picker.close()
                event(ChatEvent.Edit { notes ->
                    val reply = notes.reply?.takeUnless { state.history.valueOrNull()?.resolve(it)?.uid == author.uid }
                    notes.copy(blocked = notes.blocked + author.uid, reply = reply)
                })
            },
        )
    }
}
