package de.babymucke.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.babymucke.Playback
import de.babymucke.R
import de.babymucke.RadioUi
import de.babymucke.data.Station

@Composable
internal fun StationPane(
    state: RadioUi,
    editing: Boolean,
    compactHeight: Boolean,
    scroll: LazyListState,
    onToggleEdit: () -> Unit,
    onAdd: () -> Unit,
    onStation: (Station) -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    headerTitle: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalMidiColors.current
    val stations = if (editing) state.stations else state.stations.filter { it.enabled }
    val editingActions: @Composable () -> Unit = {
        StationEditingActions(
            enabled = !state.saving,
            canExport = stations.isNotEmpty() && !state.exporting,
            onAdd = onAdd,
            onImport = onImport,
            onExport = onExport,
        )
    }

    Column(modifier.fillMaxHeight().background(colors.panel)) {
        MidiSectionHeader(title = headerTitle) {
            MidiIconButton(
                icon = if (editing) Icons.Filled.Check else Icons.Filled.Edit,
                label = stringResource(if (editing) R.string.edit_done else R.string.edit_stations),
                filled = editing,
                enabled = !state.saving,
                onClick = onToggleEdit,
            )
        }

        if (editing && !compactHeight) editingActions()

        LazyColumn(
            state = scroll,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(top = 6.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (editing && compactHeight) {
                item(key = "editing_actions", content = { editingActions() })
            }
            if (stations.isEmpty()) {
                item {
                    MidiText(
                        text = stringResource(R.string.no_stations),
                        size = 12.sp,
                        color = colors.secondary,
                        weight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
            items(stations, key = { it.id }) { station ->
                val current = state.current?.id == station.id
                StationRow(station, current, editing, enabled = if (editing) !state.saving else state.playerReady, title = state.title) {
                    val playing = state.playback == Playback.PLAYING || state.playback == Playback.LOADING
                    if (editing || !current || !playing) onStation(station)
                }
            }
        }
    }
}

@Composable
private fun StationEditingActions(
    enabled: Boolean,
    canExport: Boolean,
    onAdd: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        MidiIconButton(Icons.Filled.Add, stringResource(R.string.add_station), onAdd, enabled = enabled)
        MidiIconButton(
            Icons.Outlined.FileDownload,
            stringResource(R.string.import_stations),
            onImport,
            enabled = enabled,
        )
        MidiIconButton(
            Icons.Outlined.FileUpload,
            stringResource(R.string.export_stations),
            onExport,
            enabled = enabled && canExport,
        )
    }
    MidiDivider()
}

@Composable
private fun StationRow(
    station: Station,
    current: Boolean,
    editing: Boolean,
    enabled: Boolean,
    title: String,
    onClick: () -> Unit,
) {
    val colors = LocalMidiColors.current
    val interaction = if (editing) {
        Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier.selectable(selected = current, enabled = enabled, role = Role.Button, onClick = onClick)
    }
    val inactive = if (station.enabled) Modifier else {
        val label = stringResource(R.string.station_inactive)
        Modifier.semantics { stateDescription = label }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
            .selectionChrome(current, colors.cyan, colors.raised)
            .then(interaction)
            .then(inactive)
            .heightIn(min = 36.dp)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        MidiText(
            text = station.name,
            size = 13.sp,
            color = if (station.enabled) colors.text else colors.secondary,
            weight = if (current) FontWeight.SemiBold else FontWeight.Normal,
            monospace = true,
            maxLines = 2,
        )
        if (editing || (current && title.isNotBlank())) {
            MidiText(
                text = if (editing) station.url else title,
                size = if (editing) 10.sp else 11.sp,
                color = colors.secondary,
                monospace = editing,
                maxLines = 2,
            )
        }
    }
}
