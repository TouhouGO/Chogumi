package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.composables.ChoiceGroupStyle
import io.github.touhougo.chogumi.core.ui.composables.ConnectedChoiceGroup
import io.github.touhougo.chogumi.core.ui.composables.SegmentedItem
import io.github.touhougo.chogumi.core.ui.composables.SheetSectionTitle
import io.github.touhougo.chogumi.core.ui.theme.raisedContainer

private class Option(
    @DrawableRes val icon: Int,
    val label: String,
    val page: Panel,
    val detail: String? = null,
    val enabled: Boolean = true,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OptionGroup(options: List<Option>, open: (Panel) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        options.forEachIndexed { index, option ->
            SegmentedItem(
                index, options.size, onClick = { open(option.page) },
                enabled = option.enabled,
                modifier = Modifier.fillMaxWidth(),
                containerColor = MaterialTheme.colorScheme.raisedContainer,
                leadingContent = {
                    val color = if (option.enabled) MaterialTheme.colorScheme.primary else LocalContentColor.current
                    Icon(painterResource(option.icon), null, tint = color)
                },
                supportingContent = option.detail?.let { { Text(it) } },
                trailingContent = { Icon(painterResource(R.drawable.chevron_right_24), null) },
            ) { Text(option.label) }
        }
    }
}

@Composable
internal fun RoomSettings(state: DollarsState, onAlert: (Int) -> Unit, onShare: (Boolean) -> Unit, open: (Panel) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        OptionGroup(
            listOf(
                Option(R.drawable.bookmark_24, stringResource(R.string.dollars_my_saved), Panel.Saved, enabled = state.canSearch),
                Option(R.drawable.image_24, stringResource(R.string.dollars_media_title), Panel.Media, enabled = state.canSearch),
                Option(R.drawable.block_24, stringResource(R.string.dollars_blocked_count, state.notes.blocked.size), Panel.Blocked),
            ), open,
        )
        Column {
            SheetSectionTitle(stringResource(R.string.dollars_alerts), Modifier.padding(bottom = 8.dp))
            val labels = listOf(R.string.all, R.string.dollars_direct, R.string.dollars_muted)
            ConnectedChoiceGroup(
                options = labels.indices.toList(), selected = state.notes.alerts,
                label = { stringResource(labels[it]) }, onSelect = onAlert,
                style = ChoiceGroupStyle.STATUS,
                icon = { level, selected ->
                    when (level) {
                        0 -> if (selected) R.drawable.notifications_filled_24 else R.drawable.notifications_24
                        1 -> R.drawable.alternate_email_24
                        else -> R.drawable.notifications_off_24
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        val status = when {
            state.connected -> R.string.dollars_connected
            state.notes.enhanced == true -> R.string.dollars_offline
            else -> R.string.dollars_using_site
        }
        val options = buildList {
            add(Option(R.drawable.shield_24, stringResource(R.string.dollars_privacy), Panel.Consent, stringResource(status)))
            if (state.notes.enhanced == true || state.authorized) {
                add(Option(R.drawable.key_24, stringResource(R.string.dollars_reaction_access), Panel.Authorize,
                    stringResource(if (state.authorized) R.string.dollars_authorized else R.string.dollars_grant)))
            }
        }
        OptionGroup(options, open)
        if (state.notes.enhanced == true) {
            val share = state.notes.sharePresence
            ListItem(
                checked = share,
                onCheckedChange = onShare,
                leadingContent = { Icon(painterResource(if (share) R.drawable.visibility_24 else R.drawable.visibility_off_24), null) },
                trailingContent = { Switch(checked = share, onCheckedChange = null) },
                supportingContent = {
                    Text(stringResource(when {
                        !share -> R.string.dollars_share_off
                        state.online == null -> R.string.dollars_share_wait
                        else -> R.string.dollars_share_on
                    }))
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.raisedContainer),
            ) { Text(stringResource(R.string.dollars_share_presence)) }
        }
    }
}
