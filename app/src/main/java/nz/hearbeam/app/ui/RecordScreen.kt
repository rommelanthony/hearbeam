package nz.hearbeam.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nz.hearbeam.app.record.RecordingService
import nz.hearbeam.app.record.RecordingState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordScreen(vm: MainViewModel, state: RecordingState) {
    val ctx = LocalContext.current
    LaunchedEffect(state.savedId, state.error) {
        state.error?.let { vm.toast(it) }
        state.savedId?.let { id -> RecordingService.consumeSaved(); vm.go(Screen.Detail(id)) }
        if (state.savedId == null && state.error != null) RecordingService.consumeSaved()
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Record") },
                navigationIcon = { IconButton(onClick = { vm.go(Screen.Home) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "Consent reminder: only record people who know and have agreed. Recording others " +
                        "without consent may be illegal where you are.",
                    Modifier.padding(16.dp),
                )
            }
            Spacer(Modifier.height(24.dp))
            if (state.active) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RecDot(18, paused = state.paused); Spacer(Modifier.width(10.dp))
                    Text(
                        if (state.paused) "PAUSED" else "RECORDING",
                        color = if (state.paused) MaterialTheme.colorScheme.outline else RecordRed,
                        fontWeight = FontWeight.Bold, fontSize = 20.sp,
                    )
                }
            }
            Text(formatMs(state.elapsedMs), fontSize = 56.sp, fontWeight = FontWeight.Light)
            Spacer(Modifier.height(12.dp))
            Waveform(state.levels, Modifier.fillMaxWidth().height(120.dp))
            Text(
                when {
                    !state.active -> "Ready"
                    state.clipping -> "Input level: too loud, move the phone away"
                    (state.levels.lastOrNull() ?: 0f) < 0.01f -> "Input level: very quiet"
                    else -> "Input level: good"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.weight(1f))
            if (!state.active) {
                Button(
                    onClick = { RecordingService.send(ctx, RecordingService.ACTION_START) },
                    colors = ButtonDefaults.buttonColors(containerColor = RecordRed),
                    modifier = Modifier.fillMaxWidth().height(80.dp),
                ) {
                    Icon(Icons.Default.FiberManualRecord, null, Modifier.size(32.dp)); Spacer(Modifier.width(10.dp))
                    Text("Start recording", fontSize = 20.sp)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = {
                            RecordingService.send(ctx, if (state.paused) RecordingService.ACTION_RESUME else RecordingService.ACTION_PAUSE)
                        },
                        modifier = Modifier.weight(1f).height(80.dp),
                    ) {
                        Icon(if (state.paused) Icons.Default.PlayArrow else Icons.Default.Pause, null)
                        Spacer(Modifier.width(8.dp)); Text(if (state.paused) "Resume" else "Pause", fontSize = 18.sp)
                    }
                    Button(
                        onClick = { RecordingService.send(ctx, RecordingService.ACTION_STOP) },
                        modifier = Modifier.weight(1f).height(80.dp),
                    ) {
                        Icon(Icons.Default.Stop, null); Spacer(Modifier.width(8.dp)); Text("Stop & save", fontSize = 18.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun Waveform(levels: List<Float>, modifier: Modifier) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        val n = 120
        val w = size.width / n
        val mid = size.height / 2
        levels.takeLast(n).forEachIndexed { i, l ->
            // sqrt for a perceptually friendlier display
            val h = (kotlin.math.sqrt(l.toDouble()).toFloat() * mid).coerceAtLeast(1f)
            val x = (n - levels.takeLast(n).size + i) * w + w / 2
            drawLine(color, Offset(x, mid - h), Offset(x, mid + h), strokeWidth = w * 0.6f)
        }
    }
}
