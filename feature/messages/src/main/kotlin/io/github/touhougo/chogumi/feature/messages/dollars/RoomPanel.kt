package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.common.bbcode.copyTextOf
import io.github.touhougo.chogumi.core.data.repository.RoomNotes
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.rememberTextCopier
import io.github.touhougo.chogumi.core.ui.composables.EmptyLine
import io.github.touhougo.chogumi.core.ui.composables.FormTextField
import io.github.touhougo.chogumi.core.ui.composables.SecretTextField
import io.github.touhougo.chogumi.core.ui.composables.SelectableChip
import io.github.touhougo.chogumi.core.ui.composables.PageModalSheet
import io.github.touhougo.chogumi.core.ui.composables.SheetTitleRow

@Composable
internal fun RoomPanel(
    panel: Panel,
    state: DollarsState,
    rows: List<DollarsMessage>,
    selected: DollarsMessage?,
    media: RoomMedia,
    snackbar: SnackbarHostState,
    event: (ChatEvent) -> Unit,
    open: (Panel?) -> Unit,
    onJump: (DollarsMessage) -> Unit,
    onMention: (DollarsMessage) -> Unit,
    onReply: (DollarsMessage) -> Unit,
) {
    val copy = rememberTextCopier()
    var query by remember(panel) { mutableStateOf("") }
    var filter by remember(panel) { mutableIntStateOf(when (panel) { Panel.Saved -> 2; Panel.Media -> 3; else -> 0 }) }
    val notes = state.notes
    fun edit(change: (RoomNotes) -> RoomNotes) = event(ChatEvent.Edit(change))
    fun dismiss() {
        if (panel == Panel.Consent && notes.enhanced == null) edit { it.copy(enhanced = false) }
        open(null)
    }
    PageModalSheet(onDismiss = ::dismiss, fullHeight = panel == Panel.Search, growsWithContent = true, snackbar = snackbar) {
        val title = when (panel) {
            Panel.Consent -> stringResource(R.string.dollars_connect)
            Panel.Authorize -> stringResource(R.string.dollars_authorize)
            Panel.Options -> stringResource(R.string.dollars_settings)
            Panel.Attach -> stringResource(R.string.dollars_add)
            Panel.Blocked -> stringResource(R.string.dollars_blocked)
            Panel.Actions -> selected?.name.orEmpty()
            else -> stringResource(R.string.dollars_search)
        }
        SheetTitleRow(title = title)
        if (panel == Panel.Search || panel == Panel.Media || panel == Panel.Saved) {
            val history = state.history.valueOrNull() ?: return@PageModalSheet
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                FormTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
                    placeholder = stringResource(R.string.dollars_search_hint))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(stringResource(R.string.all), stringResource(R.string.dollars_mentions), stringResource(R.string.dollars_saved_filter), stringResource(R.string.dollars_media)).forEachIndexed { index, name ->
                        SelectableChip(selected = filter == index, onClick = { filter = index }, label = name)
                    }
                }
                val hits = rows.asReversed().filter {
                    val matches = when (filter) {
                        1 -> it.addressedTo(state.viewer, history)
                        2 -> it.key in notes.saved
                        3 -> it.media && !it.masked
                        else -> true
                    }
                    matches && (it.name.contains(query, true) || it.preview.contains(query, true) || !it.masked && it.content.contains(query, true))
                }
                LazyColumn(Modifier.heightIn(max = 560.dp)) {
                    if (hits.isEmpty()) item { EmptyLine(stringResource(R.string.dollars_no_matches)) }
                    items(hits, key = { it.key }) { row ->
                        Column(Modifier.fillMaxWidth().clickable { onJump(row) }.padding(vertical = 12.dp)) {
                            Text(row.name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            Text(row.preview, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        HorizontalDivider()
                    }
                    if (state.connected && !history.oldestReached && rows.size < 2_000) {
                        item { TextButton(onClick = { event(ChatEvent.Older) }, enabled = !state.working) { Text(stringResource(R.string.dollars_load_older)) } }
                    }
                }
            }
            return@PageModalSheet
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (panel) {
                Panel.Consent -> {
                    Text(stringResource(R.string.dollars_public_notice))
                    Text(stringResource(R.string.dollars_service_notice))
                    Button(onClick = { edit { it.copy(enhanced = true) }; open(null) }) { Text(stringResource(R.string.dollars_connect)) }
                    TextButton(onClick = { edit { it.copy(enhanced = false) }; open(null) }) { Text(stringResource(R.string.dollars_basic)) }
                }
                Panel.Authorize -> {
                    Text(stringResource(R.string.dollars_token_hint))
                    SecretTextField(value = query, onValueChange = { query = it }, label = stringResource(R.string.dollars_token),
                        showLabel = stringResource(R.string.dollars_show_token), hideLabel = stringResource(R.string.dollars_hide_token))
                    Button(enabled = query.isNotBlank() && !state.working, onClick = { event(ChatEvent.Login(query)); open(null) }) { Text(stringResource(R.string.dollars_verify)) }
                }
                Panel.Options -> {
                    Text(if (state.connected) stringResource(R.string.dollars_connected) else stringResource(R.string.dollars_using_site))
                    TextButton(onClick = { open(Panel.Consent) }) { Text(stringResource(R.string.dollars_privacy)) }
                    if (state.connected) {
                        TextButton(onClick = { if (state.authorized) event(ChatEvent.Logout) else open(Panel.Authorize) }) {
                            Text(if (state.authorized) stringResource(R.string.dollars_disconnect) else stringResource(R.string.dollars_grant))
                        }
                    }
                    HorizontalDivider()
                    Text(stringResource(R.string.dollars_alerts))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(stringResource(R.string.all), stringResource(R.string.dollars_direct), stringResource(R.string.dollars_muted)).forEachIndexed { i, title ->
                            SelectableChip(selected = notes.alerts == i, onClick = { edit { it.copy(alerts = i) } }, label = title)
                        }
                    }
                    TextButton(onClick = { open(Panel.Saved) }) { Text(stringResource(R.string.dollars_my_saved)) }
                    TextButton(onClick = { open(Panel.Media) }) { Text(stringResource(R.string.dollars_media_title)) }
                    TextButton(onClick = { open(Panel.Blocked) }) { Text(stringResource(R.string.dollars_blocked_count, notes.blocked.size)) }
                }
                Panel.Blocked -> {
                    if (notes.blocked.isEmpty()) EmptyLine(stringResource(R.string.dollars_none_blocked))
                    notes.blocked.forEach { id ->
                        val user = state.history.valueOrNull()?.messages?.firstOrNull { it.uid == id }
                        TextButton(onClick = { edit { it.copy(blocked = it.blocked - id) } }) { Text(stringResource(R.string.dollars_unblock, user?.name.orEmpty(), id)) }
                    }
                }
                Panel.Attach -> {
                    Text(stringResource(R.string.dollars_upload_notice))
                    TextButton(onClick = { open(null); media.choosePhoto() }, enabled = state.connected) { Text(stringResource(R.string.dollars_choose_image)) }
                    TextButton(onClick = { open(null); media.startVoice() }, enabled = state.connected) { Text(stringResource(R.string.dollars_record)) }
                    TextButton(onClick = { edit { it.copy(masked = !it.masked) }; open(null) }) {
                        Text(if (notes.masked) stringResource(R.string.dollars_unmask) else stringResource(R.string.dollars_mask))
                    }
                    if (!state.connected) TextButton(onClick = { open(Panel.Consent) }) { Text(stringResource(R.string.dollars_connect_media)) }
                }
                Panel.Actions -> selected?.let { row ->
                    Text(row.preview, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val id = row.roomId
                    if (id != null && state.connected) {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            listOf("❤️", "👍", "😂", "✨", "👀", "😮").forEach { emoji ->
                                TextButton(onClick = {
                                    if (!state.authorized) open(Panel.Authorize)
                                    else { event(ChatEvent.Reaction(id, emoji)); open(null) }
                                }) { Text(emoji, style = MaterialTheme.typography.titleLarge) }
                            }
                        }
                        TextButton(onClick = { onReply(row) }) { Text(stringResource(R.string.reply)) }
                    }
                    if (row.uid > 0 && !row.mine) TextButton(onClick = { onMention(row) }) { Text(stringResource(R.string.dollars_mention, row.name)) }
                    TextButton(onClick = { copy(copyTextOf(row.content)); open(null) }) { Text(stringResource(R.string.dollars_copy)) }
                    val saved = row.key in notes.saved
                    TextButton(onClick = {
                        edit { it.copy(saved = if (saved) it.saved - row.key else it.saved + row.key) }
                        open(null)
                    }) { Text(if (saved) stringResource(R.string.dollars_unsave) else stringResource(R.string.dollars_saved)) }
                    if (row.uid > 0 && !row.mine) TextButton(onClick = {
                        edit { it.copy(blocked = it.blocked + row.uid, reply = it.reply.takeUnless { _ -> row.roomId == it.reply }) }
                        open(null)
                    }) { Text(stringResource(R.string.dollars_block)) }
                }
            }
        }
    }
}
