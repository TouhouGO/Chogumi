package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.common.bbcode.SmileyCatalog
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.model.userDisplayNameOf
import io.github.touhougo.chogumi.core.model.userKeyOrNull
import io.github.touhougo.chogumi.core.reader.SmileyImage
import io.github.touhougo.chogumi.core.reader.reactionChipGestures
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.composables.ContentGrid
import io.github.touhougo.chogumi.core.ui.composables.GridCell
import io.github.touhougo.chogumi.core.ui.composables.PeopleListSheet
import io.github.touhougo.chogumi.core.ui.composables.PersonGridItem
import io.github.touhougo.chogumi.core.ui.composables.ReactionChipFace
import io.github.touhougo.chogumi.core.ui.composables.ReactionChipGeometry
import io.github.touhougo.chogumi.core.ui.composables.RollingText
import io.github.touhougo.chogumi.core.ui.composables.SelectableChip
import io.github.touhougo.chogumi.core.ui.composables.reactionChipContainer
import io.github.touhougo.chogumi.core.ui.composables.reactionChipContent

// 组件以原码分组。也保留昵称缺失的用户和不能映射成站内表情编号的回应。
@Composable
private fun groupsOf(row: DollarsMessage) = remember(row.reactions) { row.reactions.entries.groupBy { it.value.code } }

@Composable
private fun RoomGlyph(emoji: String, size: Dp) {
    val code = SmileyCatalog.detect(emoji)
    if (code != null) SmileyImage(code, size)
    else Text(emoji, style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun RoomReactions(row: DollarsMessage, viewer: Int, react: ((String) -> Unit)?, onShowUsers: (String) -> Unit) {
    val groups = groupsOf(row)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(ReactionChipGeometry.Spacing)) {
        groups.forEach { (emoji, users) ->
            key(emoji) {
                val mine = row.reactions[viewer]?.code == emoji
                ReactionChipFace(
                    container = reactionChipContainer(mine),
                    content = reactionChipContent(mine),
                    rowModifier = Modifier.reactionChipGestures(
                        selected = mine,
                        onToggle = react?.let { toggle -> { toggle(emoji) } },
                        onShowUsers = { onShowUsers(emoji) },
                        usersLabel = stringResource(R.string.reaction_users_open),
                    ),
                ) {
                    RoomGlyph(emoji, ReactionChipGeometry.Smiley)
                    RollingText(users.size.toString(), order = users.size, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
internal fun RoomReactionUsers(
    row: DollarsMessage,
    viewer: Int,
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    onUserClick: (String) -> Unit,
) {
    val groups = groupsOf(row)
    val shown = selected.takeIf { it in groups } ?: groups.keys.firstOrNull() ?: return
    PeopleListSheet(
        title = stringResource(R.string.reaction_users_title),
        contentKey = row.key,
        onDismiss = onDismiss,
        filters = {
            groups.forEach { (code, users) ->
                SelectableChip(
                    label = users.size.toString(), selected = code == shown,
                    labelLeading = { RoomGlyph(code, FilterChipDefaults.IconSize) },
                    onClick = { onSelect(code) },
                )
            }
        },
    ) {
        key(shown) {
            val users = groups.getValue(shown).sortedByDescending { it.key == viewer }
            ContentGrid(cell = GridCell.Person, modifier = Modifier.fillMaxSize(), bottom = 16.dp) {
                items(users, key = { it.key }) { (uid, user) ->
                    val name = userDisplayNameOf(username = "", nickname = user.nickname, uid = uid)
                    PersonGridItem(
                        title = if (uid == viewer) stringResource(R.string.reaction_users_me) else name,
                        imageUrl = user.avatar, userId = uid,
                        onClick = userKeyOrNull(null, uid)?.let { id -> { onUserClick(id) } },
                    )
                }
            }
        }
    }
}
