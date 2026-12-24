package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.composables.ExpandReveal
import io.github.touhougo.chogumi.core.ui.composables.PressArea
import io.github.touhougo.chogumi.core.ui.composables.RollingText
import io.github.touhougo.chogumi.core.ui.theme.ChogumiDimens
import io.github.touhougo.chogumi.core.ui.theme.raisedContainer

/** 阅读动作只占输入区上方的一行。按实际可用宽度收起文字，保留图标、计数和读屏名称。 */
@Composable
private fun ReadingAction(
    modifier: Modifier,
    enabled: Boolean,
    @DrawableRes icon: Int,
    label: String,
    count: Int = 0,
    action: String = label,
    onClick: () -> Unit,
) {
    val color = if (count > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    val style = MaterialTheme.typography.labelLarge
    val measure = rememberTextMeasurer()
    PressArea(onClick.takeIf { enabled }, CircleShape, modifier, role = Role.Button, onClickLabel = action) {
        BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
            val gap = ButtonDefaults.IconSpacing
            val available = constraints.maxWidth - with(LocalDensity.current) { (ButtonDefaults.IconSize + gap + 8.dp).roundToPx() }
            fun fits(text: String) = measure.measure(text, style, maxLines = 1).size.width <= available
            val compact = if (count > 99) "99+" else count.toString()
            val text = when {
                fits(label) -> label
                count > 0 && fits(compact) -> compact
                else -> null
            }
            val description = if (count == 0 || text != label) Modifier.clearAndSetSemantics { contentDescription = label } else Modifier
            Row(description, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
                Icon(painterResource(icon), contentDescription = null,
                    tint = color, modifier = Modifier.size(ButtonDefaults.IconSize))
                if (text != null) RollingText(text, order = count, style = style, color = color)
            }
        }
    }
}

private data class ReadingActions(val mentions: Int, val back: Boolean, val latest: Boolean, val unread: Int) {
    val size get() = listOf(mentions > 0, back, latest).count { it }

    // 提及与最新之间会插入回位。预先给这一组相同的宽度，连点提及仍能命中原按钮。
    val slots get() = if (mentions > 0 && latest) 3 else size
}

@Composable
internal fun RoomNavigation(state: DollarsState, rows: List<DollarsMessage>, reader: RoomReader) {
    val history = state.history.valueOrNull() ?: return
    val unread = remember(rows, state.notes.read) {
        val read = rows.indexOfFirst { it.key == state.notes.read }
        if (read < 0) emptyList() else rows.drop(read + 1).filterNot { it.mine }
    }
    val addressed = remember(unread, history, state.viewer) {
        unread.filter { it.addressedTo(state.viewer, history) }
    }
    val mentions = if (state.notes.alerts == 2 || reader.bottom) emptyList() else addressed.filterNot { reader.visited(it.key) }
    val last = state.notes.outbox.lastOrNull()?.id ?: rows.lastOrNull()?.key
    val actions = ReadingActions(
        mentions = mentions.size, back = reader.depth > 0, latest = !reader.bottom && !reader.returnsToLatest(last),
        unread = if (state.notes.alerts == 0) unread.size else 0,
    )
    val visible = last != null && actions.size > 0
    ExpandReveal(visible) {
        // 收起时让图标、标签和背景一起淡出。旧动作立即停止响应，也不再向读屏报告。
        var previous by remember { mutableStateOf(actions) }
        if (visible) SideEffect { previous = actions }
        val shown = if (visible) actions else previous
        Box(Modifier.fillMaxWidth().padding(horizontal = ChogumiDimens.ScreenPadding, vertical = 4.dp),
            contentAlignment = Alignment.Center) {
            Row(
                Modifier.widthIn(max = 144.dp * shown.slots).fillMaxWidth().heightIn(min = 48.dp)
                    .background(MaterialTheme.colorScheme.raisedContainer, CircleShape)
                    .then(if (visible) Modifier else Modifier.clearAndSetSemantics {}),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (shown.mentions > 0) {
                    ReadingAction(Modifier.weight(1f), visible, R.drawable.alternate_email_24,
                        stringResource(R.string.dollars_mention_count, shown.mentions), shown.mentions,
                        stringResource(R.string.dollars_next_mention)) { mentions.firstOrNull()?.let { reader.nextMention(it.key) } }
                    if (shown.back || shown.latest) VerticalDivider(Modifier.height(18.dp))
                }
                if (shown.back) {
                    ReadingAction(Modifier.weight(1f), visible, R.drawable.undo_24, stringResource(R.string.dollars_return_point),
                        onClick = reader::back)
                    if (shown.latest) VerticalDivider(Modifier.height(18.dp))
                }
                if (shown.latest) {
                    val label = stringResource(R.string.dollars_latest)
                    ReadingAction(Modifier.weight(1f), visible, R.drawable.arrow_downward_24,
                        if (shown.unread > 0) stringResource(R.string.dollars_unread, shown.unread) else label,
                        shown.unread, label, reader::latest)
                }
            }
        }
    }
}
