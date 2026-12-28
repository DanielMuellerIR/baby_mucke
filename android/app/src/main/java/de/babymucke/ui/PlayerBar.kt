package de.babymucke.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.babymucke.Playback
import de.babymucke.R
import de.babymucke.RadioUi
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerBar(state: RadioUi, compact: Boolean, onToggle: () -> Unit) {
    val colors = LocalMidiColors.current
    val playing = state.playback == Playback.PLAYING
    val loading = state.playback == Playback.LOADING
    val active = playing || loading
    val (statusText, statusColor) = when (state.playback) {
        Playback.READY -> R.string.status_ready to colors.secondary
        Playback.LOADING -> R.string.status_loading to colors.cyan
        Playback.PLAYING -> R.string.status_playing to colors.green
        Playback.STOPPED -> R.string.status_stopped to colors.secondary
        Playback.ERROR -> R.string.status_stream_error to colors.red
    }
    val stationName = state.current?.name ?: stringResource(R.string.select_station)
    val status = stringResource(statusText)
    val statusSemantics = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    val verticalPadding = if (compact) 0.dp else 10.dp

    MidiDivider()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface.copy(alpha = 0.8f))
            .padding(start = 8.dp, end = 14.dp, top = verticalPadding, bottom = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MidiIconButton(
            icon = if (active) Icons.Filled.Stop else Icons.Filled.PlayArrow,
            label = stringResource(if (active) R.string.playback_stop else R.string.playback_start),
            onClick = onToggle,
            enabled = state.playerReady && (active || state.current != null || state.stations.any { it.enabled }),
            active = active,
            playback = true,
            tint = if (playing) colors.green else colors.cyan,
        )
        if (compact) {
            MidiText(
                text = stationName,
                size = 14.sp,
                weight = FontWeight.Bold,
                monospace = true,
                maxLines = 1,
                modifier = Modifier.weight(2f),
            )
            StatusChip(
                text = status,
                color = statusColor,
                modifier = Modifier.weight(1f, fill = false).then(statusSemantics),
                maxLines = 1,
            )
        } else {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MidiText(
                        text = stationName,
                        size = 18.sp,
                        weight = FontWeight.Bold,
                        monospace = true,
                        maxLines = 1,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (loading) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    }
                }

                if (state.title.isNotBlank()) {
                    MidiText(
                        text = state.title,
                        size = 13.sp,
                        color = colors.amber,
                        weight = FontWeight.Medium,
                        maxLines = 2,
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    StatusChip(text = status, color = statusColor, modifier = statusSemantics)
                    state.startedAt?.let { startedAt ->
                        val context = LocalContext.current
                        val time = remember(context, startedAt) {
                            DateFormat.getTimeFormat(context).format(Date(startedAt))
                        }
                        StatusChip(text = time, color = colors.pink)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusChip(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) {
    val shape = RoundedCornerShape(6.dp)
    MidiText(
        text = text,
        size = 11.sp,
        color = color,
        weight = FontWeight.Bold,
        monospace = true,
        maxLines = maxLines,
        modifier = modifier
            .background(color.copy(alpha = 0.12f), shape)
            .border(1.dp, color.copy(alpha = 0.55f), shape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}
