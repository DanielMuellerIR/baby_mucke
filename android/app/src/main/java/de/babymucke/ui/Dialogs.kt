package de.babymucke.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import de.babymucke.Appearance
import de.babymucke.R
import de.babymucke.UiError
import de.babymucke.data.MAX_NAME_LENGTH
import de.babymucke.data.MAX_URL_LENGTH
import de.babymucke.data.Station
import de.babymucke.data.isPlayable

internal data class StationDraft(val station: Station, val isNew: Boolean) {
    companion object {
        fun new() = StationDraft(Station(name = "", url = ""), isNew = true)

        // Der Bearbeitungspuffer samt ID bleibt bei einer Drehung erhalten.
        val saver = listSaver<StationDraft?, Any>(
            save = { draft ->
                if (draft == null || draft.station.name.length > MAX_NAME_LENGTH ||
                    draft.station.url.length > MAX_URL_LENGTH
                ) emptyList() else with(draft.station) {
                    listOf(id, name, url, enabled, favorite, draft.isNew)
                }
            },
            restore = { fields ->
                StationDraft(
                    station = Station(
                        id = fields[0] as String,
                        name = fields[1] as String,
                        url = fields[2] as String,
                        enabled = fields[3] as Boolean,
                        favorite = fields[4] as Boolean,
                    ),
                    isNew = fields[5] as Boolean,
                )
            },
        )
    }
}

@Composable
internal fun StationEditor(
    draft: StationDraft,
    saving: Boolean,
    onChange: (StationDraft) -> Unit,
    onDismiss: () -> Unit,
    onSave: (Station) -> Unit,
    onDelete: () -> Unit,
) {
    val station = draft.station
    val name = station.name.trim()
    val url = station.url.trim()
    var nameOverflow by remember(station.id) { mutableStateOf(false) }
    var urlOverflow by remember(station.id) { mutableStateOf(false) }
    val nameTooLong = nameOverflow || station.name.length > MAX_NAME_LENGTH
    val urlTooLong = urlOverflow || station.url.length > MAX_URL_LENGTH
    val validUrl = url.length <= MAX_URL_LENGTH && isPlayable(url)
    val invalidUrl = url.isNotEmpty() && !validUrl

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(if (draft.isNew) R.string.add_station else R.string.edit_station)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = station.name,
                    onValueChange = {
                        nameOverflow = it.length > MAX_NAME_LENGTH
                        if (!nameOverflow || it.length < station.name.length) {
                            onChange(draft.copy(station = station.copy(name = it)))
                        }
                    },
                    isError = nameTooLong,
                    supportingText = if (nameTooLong) {
                        { Text(stringResource(R.string.field_limit, MAX_NAME_LENGTH)) }
                    } else null,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.station_name)) },
                    singleLine = true,
                    enabled = !saving,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                    ),
                )
                OutlinedTextField(
                    value = station.url,
                    onValueChange = {
                        urlOverflow = it.length > MAX_URL_LENGTH
                        if (!urlOverflow || it.length < station.url.length) {
                            onChange(draft.copy(station = station.copy(url = it)))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.station_url)) },
                    singleLine = true,
                    enabled = !saving,
                    isError = invalidUrl || urlTooLong,
                    supportingText = if (urlTooLong) {
                        { Text(stringResource(R.string.field_limit, MAX_URL_LENGTH)) }
                    } else if (invalidUrl) {
                        { Text(stringResource(R.string.invalid_url)) }
                    } else null,
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(
                            value = station.enabled,
                            enabled = !saving,
                            role = Role.Switch,
                            onValueChange = { onChange(draft.copy(station = station.copy(enabled = it))) },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.station_enabled),
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Switch(checked = station.enabled, onCheckedChange = null, enabled = !saving)
                }
                if (!draft.isNew) {
                    TextButton(
                        onClick = onDelete,
                        enabled = !saving,
                        colors = ButtonDefaults.textButtonColors(contentColor = LocalMidiColors.current.red),
                    ) {
                        Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.delete), Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(station.copy(name = name, url = url)) },
                enabled = !saving && name.length in 1..MAX_NAME_LENGTH && validUrl,
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
internal fun SettingsDialog(
    current: Appearance,
    onChoose: (Appearance) -> Unit,
    onPrivacy: () -> Unit,
    onLegalNotice: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalMidiColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(R.string.appearance_heading),
                    color = colors.secondary,
                    style = MaterialTheme.typography.titleSmall,
                )
                Column(Modifier.selectableGroup().padding(vertical = 8.dp)) {
                    Appearance.entries.forEach { mode ->
                        val (label, icon) = when (mode) {
                            Appearance.SYSTEM -> R.string.appearance_auto to Icons.Outlined.BrightnessAuto
                            Appearance.LIGHT -> R.string.appearance_light to Icons.Outlined.LightMode
                            Appearance.DARK -> R.string.appearance_dark to Icons.Outlined.DarkMode
                        }
                        val selected = current == mode
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(selected, role = Role.RadioButton, onClick = { onChoose(mode) }),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(icon, contentDescription = null, tint = colors.cyan, modifier = Modifier.size(20.dp))
                            Text(stringResource(label), Modifier.weight(1f))
                            RadioButton(selected = selected, onClick = null)
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.appearance_hint),
                    color = colors.secondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = onPrivacy) { Text(stringResource(R.string.privacy)) }
                TextButton(onClick = onLegalNotice) { Text(stringResource(R.string.legal_notice)) }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.done)) }
        },
    )
}

@Composable
internal fun ImportConfirmation(onDecision: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onDecision(false) },
        title = { Text(stringResource(R.string.import_stations_title)) },
        text = { Text(stringResource(R.string.confirm_import)) },
        confirmButton = {
            TextButton(
                onClick = { onDecision(true) },
                colors = ButtonDefaults.textButtonColors(contentColor = LocalMidiColors.current.red),
            ) {
                Text(stringResource(R.string.replace))
            }
        },
        dismissButton = {
            TextButton(onClick = { onDecision(false) }) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
internal fun ErrorDialog(error: UiError, onDismiss: () -> Unit, onRetry: () -> Unit) {
    val message = when (error) {
        UiError.LOAD -> R.string.error_loading
        UiError.STATIONS -> R.string.error_stations
        UiError.HISTORY -> R.string.error_history
        UiError.IMPORT -> R.string.error_import
        UiError.EXPORT -> R.string.error_export
        UiError.OPEN_LINK -> R.string.error_open_link
        UiError.PLAYER -> R.string.error_player
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.error_title)) },
        text = { Text(stringResource(message)) },
        confirmButton = {
            if (error == UiError.LOAD) TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
            else TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = {
            if (error == UiError.LOAD) TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
internal fun ImportProgress(onCancel: () -> Unit) {
    val visible by produceState(false) {
        delay(400)
        value = true
    }
    if (visible) AlertDialog(
        properties = DialogProperties(dismissOnClickOutside = false),
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.importing_stations)) },
        text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
        confirmButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        },
    )
}
