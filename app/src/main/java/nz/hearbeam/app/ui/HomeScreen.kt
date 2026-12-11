package nz.hearbeam.app.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nz.hearbeam.app.BuildConfig
import nz.hearbeam.app.data.Source
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: MainViewModel, recordingActive: Boolean, onRecord: () -> Unit, onImport: () -> Unit) {
    val items by vm.recordings.collectAsStateWithLifecycle()
    val task by vm.task.collectAsStateWithLifecycle()
    var about by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("HearBeam") },
                actions = {
                    IconButton(onClick = { vm.go(Screen.Voices) }) { Icon(Icons.Default.RecordVoiceOver, "Voice profiles") }
                    IconButton(onClick = { about = true }) { Icon(Icons.Default.Info, "About and licences") }
                },
            )
        },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp).fillMaxSize()) {
            if (recordingActive) {
                RecordingBanner(onClick = onRecord)
                Spacer(Modifier.height(12.dp))
            }
            Button(
                onClick = onRecord,
                modifier = Modifier.fillMaxWidth().height(72.dp),
                colors = ButtonDefaults.buttonColors(containerColor = RecordRed),
            ) {
                Icon(Icons.Default.Mic, null, Modifier.size(28.dp)); Spacer(Modifier.width(12.dp))
                Text(if (recordingActive) "Back to recording" else "Record conversation", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(onClick = onImport, enabled = task == null, modifier = Modifier.fillMaxWidth().height(64.dp)) {
                Icon(Icons.Default.FileOpen, null); Spacer(Modifier.width(12.dp))
                Text("Import audio file", style = MaterialTheme.typography.titleMedium)
            }
            task?.let { TaskCard(it, onCancel = vm::cancelTask) }
            Spacer(Modifier.height(20.dp))
            Text("Saved recordings", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            if (items.isEmpty()) {
                Text(
                    "Nothing yet. Record a conversation or import a file, then HearBeam removes background noise on your phone.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(items, key = { it.id }) { r ->
                    Card(Modifier.fillMaxWidth().clickable { vm.go(Screen.Detail(r.id)) }) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${formatMs(r.durationMs)} · ${if (r.source == Source.RECORDED) "Recorded" else "Imported"} · " +
                                        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(r.createdAt)),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            if (r.speakersJson.exists()) Icon(Icons.Default.RecordVoiceOver, "Speakers found", tint = MaterialTheme.colorScheme.primary)
                            if (r.hasEnhanced) Icon(Icons.Default.AutoAwesome, "Enhanced", tint = MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
            }
        }
    }
    if (about) AboutDialog { about = false }
}

@Composable
fun AboutDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val text = remember { ctx.assets.open("licenses.txt").bufferedReader().readText() }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("HearBeam ${BuildConfig.VERSION_NAME}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "All processing happens on this phone. Recordings stay in the app's private storage " +
                        "until you export or share them.\n\nNoise removal can't recover speech the microphone " +
                        "didn't capture. Always get consent before recording people.\n",
                )
                Text(text, style = MaterialTheme.typography.bodySmall)
            }
        },
    )
}
