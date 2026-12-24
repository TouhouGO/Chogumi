package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.common.bbcode.copyTextOf
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.rememberTextCopier
import io.github.touhougo.chogumi.core.ui.composables.ConfirmDialog
import io.github.touhougo.chogumi.core.ui.composables.PressArea
import io.github.touhougo.chogumi.core.ui.composables.SheetTitleRow
import io.github.touhougo.chogumi.core.ui.theme.raisedContainer

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RoomActions(
    row: DollarsMessage,
    state: DollarsState,
    event: (ChatEvent) -> Unit,
    open: (Panel?) -> Unit,
    onReply: (DollarsMessage) -> Unit,
    onMention: (DollarsMessage) -> Unit,
) {
    val copy = rememberTextCopier()
    val colors = MaterialTheme.colorScheme
    val other = row.uid > 0 && !row.mine
    val roomId = row.roomId?.takeIf { state.connected }
    var blocking by remember(row.key) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
        SheetTitleRow(
            title = {
                Box(Modifier.clearAndSetSemantics {}) { RoomPortrait(row) }
                Column(Modifier.weight(1f)) {
                    Text(row.name, style = MaterialTheme.typography.titleSmallEmphasized, color = row.authorInk(),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(row.preview, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            trailing = {
                IconButton(onClick = { open(null) }) { Icon(painterResource(R.drawable.close_24), stringResource(R.string.dollars_close_actions)) }
            },
        )
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (roomId != null) {
                QuickReactions(row.reactions[state.viewer]) { emoji ->
                    if (!state.authorized) open(Panel.Authorize)
                    else {
                        event(ChatEvent.Reaction(roomId, emoji))
                        open(null)
                    }
                }
            }
            Column(Modifier.background(colors.raisedContainer, MaterialTheme.shapes.large)) {
                if (roomId != null) {
                    ActionRow(R.drawable.reply_24, stringResource(R.string.reply), colors.primary) { onReply(row) }
                }
                if (other) {
                    ActionRow(R.drawable.alternate_email_24, stringResource(R.string.dollars_mention, row.name)) { onMention(row) }
                }
                ActionRow(R.drawable.content_copy_24, stringResource(R.string.dollars_copy)) {
                    copy(copyTextOf(row.content))
                    open(null)
                }
                val saved = row.key in state.notes.saved
                ActionRow(
                    if (saved) R.drawable.bookmark_filled_24 else R.drawable.bookmark_24,
                    stringResource(if (saved) R.string.dollars_unsave else R.string.dollars_saved),
                ) {
                    event(ChatEvent.Edit { it.copy(saved = if (saved) it.saved - row.key else it.saved + row.key) })
                    open(null)
                }
            }
            if (other) {
                ActionRow(R.drawable.block_24, stringResource(R.string.dollars_block), colors.error) { blocking = true }
            }
        }
    }
    if (blocking) {
        ConfirmDialog(
            target = row,
            title = stringResource(R.string.dollars_block_title, row.name),
            text = stringResource(R.string.dollars_block_detail),
            confirmLabel = stringResource(R.string.confirm),
            destructive = true,
            icon = R.drawable.block_24,
            onDismiss = { blocking = false },
            onConfirm = { author ->
                event(ChatEvent.Edit { notes ->
                    val reply = notes.reply?.takeUnless { state.history.valueOrNull()?.resolve(it)?.uid == author.uid }
                    notes.copy(blocked = notes.blocked + author.uid, reply = reply)
                })
                open(null)
            },
        )
    }
}

@Composable
private fun ActionRow(@DrawableRes icon: Int, label: String, color: Color = MaterialTheme.colorScheme.onSurface, action: () -> Unit) {
    PressArea(onClick = action, shape = MaterialTheme.shapes.large, role = Role.Button, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(painterResource(icon), contentDescription = null, tint = color)
            Text(label, color = color, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun QuickReactions(current: String?, react: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().background(colors.raisedContainer, CircleShape)
            .horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        for (emoji in listOf("❤️", "👍", "😂", "✨", "👀", "😮")) {
            val label = stringResource(R.string.dollars_react, emoji)
            val selected = current == emoji
            PressArea(
                checked = selected, onCheckedChange = { react(emoji) }, shape = CircleShape,
                color = if (selected) colors.primaryContainer else Color.Transparent,
                contentColor = colors.onSurface,
            ) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Text(emoji, Modifier.clearAndSetSemantics { contentDescription = label }, style = MaterialTheme.typography.titleLarge)
                }
            }
        }
    }
}
