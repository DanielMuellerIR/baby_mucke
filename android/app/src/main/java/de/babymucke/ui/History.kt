package de.babymucke.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.babymucke.HistoryRange
import de.babymucke.R
import de.babymucke.RadioActions
import de.babymucke.data.Song
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun HistoryPane(
    history: List<Song>,
    loaded: Boolean,
    selectedSongId: Long?,
    compactHeight: Boolean,
    scroll: LazyListState,
    onSelect: (Long) -> Unit,
    onSettings: () -> Unit,
    actions: RadioActions,
    headerTitle: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalMidiColors.current
    val selected = history.firstOrNull { it.id == selectedSongId }
    Column(modifier.fillMaxHeight().background(colors.panel)) {
        MidiSectionHeader(title = headerTitle) {
            MidiIconButton(Icons.Outlined.Settings, stringResource(R.string.settings), onSettings)
            HistoryMenu(enabled = history.isNotEmpty(), onClear = actions::clearHistory)
        }

        // Den wiederhergestellten Scrollindex erst an der geladenen Liste messen.
        if (!loaded) return@Column
        LazyColumn(
            state = scroll,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(top = 6.dp, bottom = if (compactHeight) 0.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (history.isEmpty()) {
                item {
                    MidiText(
                        text = stringResource(R.string.no_history),
                        size = 12.sp,
                        color = colors.secondary,
                        weight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 17.dp, vertical = 10.dp),
                    )
                }
            }
            items(history, key = { it.id }) { song ->
                HistoryRow(song, isSelected = song.id == selectedSongId, onSelect = { onSelect(song.id) })
                if (compactHeight && song.id == selectedSongId) HistoryActions(song, actions)
            }
        }

        if (!compactHeight) HistoryActions(selected, actions)
    }
}

@Composable
private fun HistoryMenu(enabled: Boolean, onClear: (HistoryRange) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Box {
        MidiIconButton(
            icon = Icons.Outlined.MoreHoriz,
            label = stringResource(R.string.history_options),
            onClick = { expanded = true },
            enabled = enabled,
        )
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            HistoryRange.entries.forEach { range ->
                if (range == HistoryRange.ALL) MidiDivider()
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(range.label),
                            color = if (range == HistoryRange.ALL) LocalMidiColors.current.red
                            else LocalMidiColors.current.text,
                        )
                    },
                    onClick = {
                        expanded = false
                        onClear(range)
                    },
                )
            }
        }
    }
}

@get:StringRes
private val HistoryRange.label: Int
    get() = when (this) {
        HistoryRange.DAY -> R.string.clear_history_day
        HistoryRange.THREE_DAYS -> R.string.clear_history_three_days
        HistoryRange.WEEK -> R.string.clear_history_week
        HistoryRange.MONTH -> R.string.clear_history_month
        HistoryRange.ALL -> R.string.clear_history_all
    }

@Composable
private fun HistoryRow(song: Song, isSelected: Boolean, onSelect: () -> Unit) {
    val colors = LocalMidiColors.current
    val zone = ZoneId.systemDefault()
    val start = historyTime.format(Instant.ofEpochMilli(song.start).atZone(zone))
    val end = song.end?.let { historyTime.format(Instant.ofEpochMilli(it).atZone(zone)) }.orEmpty()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 7.dp)
            .selectionChrome(isSelected, colors.pink, colors.raised)
            .selectable(selected = isSelected, role = Role.Button, onClick = onSelect)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        MidiText(
            text = "$start–$end",
            size = 11.sp,
            color = colors.cyan,
            monospace = true,
            weight = FontWeight.Bold,
            maxLines = 1,
        )
        MidiText(
            text = song.raw,
            size = 13.sp,
            weight = FontWeight.SemiBold,
            maxLines = 2,
        )
        MidiText(
            text = song.station,
            size = 11.sp,
            color = colors.secondary,
            weight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

private val historyTime = DateTimeFormatter.ofPattern("HH:mm")

@Composable
private fun HistoryActions(selected: Song?, actions: RadioActions) {
    MidiDivider()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        val buttonWidth = (maxWidth - 12.dp) / 3f
        val scaledWidth = buttonWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
        // Bei knapper Breite bleiben die Beschriftungen erhalten.
        val showIcons = scaledWidth >= 67.dp
        val appleMusic = stringResource(R.string.apple_music)
        val shortApple = showIcons && scaledWidth < 86.dp
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HistoryAction(
                label = if (shortApple) stringResource(R.string.apple_music_short) else appleMusic,
                accessibilityLabel = appleMusic,
                icon = if (showIcons) Icons.Filled.Search else null,
                enabled = selected != null,
                modifier = Modifier.weight(1f).fillMaxHeight(),
                onClick = { selected?.let(actions::openApple) },
            )
            HistoryAction(
                label = stringResource(R.string.spotify),
                icon = if (showIcons) Icons.Filled.Search else null,
                enabled = selected != null,
                modifier = Modifier.weight(1f).fillMaxHeight(),
                onClick = { selected?.let(actions::openSpotify) },
            )
            HistoryAction(
                label = stringResource(R.string.delete),
                icon = if (showIcons) Icons.Outlined.Delete else null,
                enabled = selected != null,
                modifier = Modifier.weight(1f).fillMaxHeight(),
                onClick = { selected?.let { actions.deleteSong(it.id) } },
            )
        }
    }
}

@Composable
private fun HistoryAction(
    label: String,
    icon: ImageVector?,
    enabled: Boolean,
    modifier: Modifier,
    accessibilityLabel: String = label,
    onClick: () -> Unit,
) {
    val colors = LocalMidiColors.current
    val shape = RoundedCornerShape(7.dp)
    val color = if (enabled) colors.text else colors.dim
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp)
            .background(colors.raised.copy(alpha = 0.88f), shape)
            .border(1.dp, if (enabled) color.copy(alpha = 0.55f) else colors.line, shape)
            .padding(horizontal = 3.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        }
        Text(
            text = label,
            modifier = if (accessibilityLabel == label) Modifier else Modifier.clearAndSetSemantics {
                contentDescription = accessibilityLabel
            },
            color = color,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold, lineHeight = 12.sp),
        )
    }
}
