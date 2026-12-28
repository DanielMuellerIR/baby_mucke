package de.babymucke.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.babymucke.R
import de.babymucke.RadioActions
import de.babymucke.RadioUi
import de.babymucke.UiError

@Composable
fun RadioScreen(state: RadioUi, actions: RadioActions) {
    BlackMidiTheme(state.appearance) { isDark ->
        val colors = LocalMidiColors.current
        var editing by rememberSaveable { mutableStateOf(false) }
        var showingHistory by rememberSaveable { mutableStateOf(false) }
        var showingSettings by rememberSaveable { mutableStateOf(false) }
        var draft by rememberSaveable(stateSaver = StationDraft.saver) {
            mutableStateOf<StationDraft?>(null)
        }
        var pendingWriteVersion by rememberSaveable { mutableStateOf<Long?>(null) }
        var selectedSongId by rememberSaveable { mutableStateOf<Long?>(null) }
        var lastNewestId by rememberSaveable { mutableStateOf<Long?>(null) }
        val stationScroll = rememberLazyListState()
        val historyScroll = rememberLazyListState()

        LaunchedEffect(state.stationWriteVersion, state.error) {
            val submittedAt = pendingWriteVersion ?: return@LaunchedEffect
            if (state.stationWriteVersion > submittedAt) {
                draft = null
                pendingWriteVersion = null
            } else if (state.error == UiError.STATIONS) {
                pendingWriteVersion = null
            }
        }

        LaunchedEffect(state.history, state.historyLoaded) {
            if (!state.historyLoaded) return@LaunchedEffect
            val newestId = state.history.lastOrNull()?.id
            val previousNewestId = lastNewestId
            // Neue Einträge erhalten höhere IDs, auch wenn ein kurzer Eintrag gleichzeitig entfällt.
            val appended = newestId != null && (previousNewestId == null || newestId > previousNewestId)
            if (appended || state.history.none { it.id == selectedSongId }) {
                selectedSongId = newestId
            }
            if (appended) {
                historyScroll.requestScrollToItem(state.history.lastIndex)
            }
            lastNewestId = newestId
        }

        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            MidiBackdrop(isDark, Modifier.fillMaxSize())
            BoxWithConstraints(
                Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .widthIn(max = 840.dp)
                    .fillMaxSize(),
            ) {
                val compactHeight = maxHeight < 260.dp
                val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 1.7f)
                val split = maxWidth >= 360.dp * fontScale
                val stationWidth = (maxWidth * 0.38f).coerceAtLeast(144.dp)

                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        if (split || !showingHistory) {
                            StationPane(
                                state = state,
                                editing = editing,
                                compactHeight = compactHeight,
                                scroll = stationScroll,
                                onToggleEdit = {
                                    editing = !editing
                                    if (editing && compactHeight) stationScroll.requestScrollToItem(0)
                                },
                                onAdd = { draft = StationDraft.new() },
                                onStation = { station ->
                                    if (editing) draft = StationDraft(station, isNew = false)
                                    else actions.play(station)
                                },
                                onImport = actions::pickImport,
                                onExport = actions::exportStations,
                                headerTitle = {
                                    if (split) PaneTitle(stringResource(R.string.stations_heading))
                                    else CompactTabs(showingHistory, onChange = { showingHistory = it })
                                },
                                modifier = if (split) Modifier.width(stationWidth) else Modifier.weight(1f),
                            )
                        }

                        if (split) {
                            Box(Modifier.fillMaxHeight().width(1.dp).background(colors.line))
                        }

                        if (split || showingHistory) {
                            HistoryPane(
                                history = state.history,
                                loaded = state.historyLoaded,
                                selectedSongId = selectedSongId,
                                compactHeight = compactHeight,
                                scroll = historyScroll,
                                onSelect = { selectedSongId = it },
                                onSettings = { showingSettings = true },
                                actions = actions,
                                headerTitle = {
                                    if (split) PaneTitle(stringResource(R.string.history_heading))
                                    else CompactTabs(showingHistory, onChange = { showingHistory = it })
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    PlayerBar(state, compact = compactHeight, onToggle = actions::toggle)
                }
            }
        }

        draft?.let { currentDraft ->
            StationEditor(
                draft = currentDraft,
                saving = state.saving,
                onChange = { draft = it },
                onDismiss = {
                    draft = null
                    pendingWriteVersion = null
                },
                onSave = { station ->
                    pendingWriteVersion = state.stationWriteVersion
                    actions.save(station)
                },
                onDelete = {
                    pendingWriteVersion = state.stationWriteVersion
                    actions.delete(currentDraft.station)
                },
            )
        }
        if (showingSettings) {
            SettingsDialog(
                current = state.appearance,
                onChoose = actions::setAppearance,
                onPrivacy = actions::openPrivacy,
                onLegalNotice = actions::openLegalNotice,
                onDismiss = { showingSettings = false },
            )
        }
        if (state.importPending) {
            ImportConfirmation(onDecision = actions::confirmImport)
        }
        if (state.importing) ImportProgress(onCancel = actions::cancelImport)
        state.error?.let { ErrorDialog(it, onDismiss = actions::dismissError, onRetry = actions::retryLoading) }
    }
}

@Composable
private fun PaneTitle(title: String) {
    MidiText(
        text = title,
        size = 12.sp,
        color = LocalMidiColors.current.secondary,
        weight = FontWeight.Bold,
        monospace = true,
        maxLines = 1,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun CompactTabs(showingHistory: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup()) {
        CompactTab(
            label = stringResource(R.string.stations_heading),
            selected = !showingHistory,
            onSelect = { onChange(false) },
            modifier = Modifier.weight(1f),
        )
        CompactTab(
            label = stringResource(R.string.history_heading),
            selected = showingHistory,
            onSelect = { onChange(true) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun CompactTab(label: String, selected: Boolean, onSelect: () -> Unit, modifier: Modifier) {
    val colors = LocalMidiColors.current
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .drawBehind {
                if (selected) {
                    val line = 2.dp.toPx()
                    val y = size.height - line / 2f
                    drawLine(colors.cyan, Offset(0f, y), Offset(size.width, y), line)
                }
            }
            .selectable(selected, role = Role.Tab, onClick = onSelect)
            .padding(horizontal = 4.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) colors.cyan else colors.secondary,
            textAlign = TextAlign.Center,
            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.Bold),
        )
    }
}
