package nz.hearbeam.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import nz.hearbeam.app.audio.EngineType
import nz.hearbeam.app.audio.ReductionLevel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(vm: MainViewModel, id: String) {
    val items by vm.recordings.collectAsStateWithLifecycle()
    val rec = items.firstOrNull { it.id == id } ?: run { LaunchedEffect(Unit) { vm.go(Screen.Home) }; return }
    val task by vm.task.collectAsStateWithLifecycle()
    val ps by vm.player.state.collectAsStateWithLifecycle()
    val engine by vm.engine.collectAsStateWithLifecycle()
    val level by vm.level.collectAsStateWithLifecycle()
    val analysisPair by vm.analysis.collectAsStateWithLifecycle()
    val analysis = analysisPair?.takeIf { it.first == id }?.second
    val ctx = LocalContext.current
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var exportFile by remember { mutableStateOf<java.io.File?>(null) }
    val busyHere = task?.recordingId == id
    val busy = task != null

    LaunchedEffect(id) { vm.loadAnalysis(id) }
    // (Re)load the player whenever the files change and nothing is processing.
    LaunchedEffect(id, rec.hasEnhanced, busy, analysisPair?.first) {
        if (!busy) {
            val src = vm.playerSources(rec)
            vm.player.load(src, when {
                ABPlayer.SELECTED in src -> ABPlayer.SELECTED
                ABPlayer.ENHANCED in src -> ABPlayer.ENHANCED
                else -> ABPlayer.ORIGINAL
            })
        }
    }
    LaunchedEffect(ps.playing) { while (ps.playing) { vm.player.tick(); delay(200) } }
    DisposableEffect(Unit) { onDispose { vm.player.release() } }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        val f = exportFile
        if (uri != null && f != null) vm.exportTo(f, uri)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(rec.title, maxLines = 1) },
                navigationIcon = { IconButton(onClick = { vm.go(Screen.Home) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { renaming = true }) { Icon(Icons.Default.Edit, "Rename") }
                    IconButton(onClick = { deleting = true }, enabled = !busyHere) { Icon(Icons.Default.Delete, "Delete") }
                },
            )
        },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
            // ---- Compare original vs enhanced ----
            Text("Listen and compare", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                val opts = buildList {
                    add(ABPlayer.ORIGINAL to "Original")
                    if (rec.hasEnhanced) add(ABPlayer.ENHANCED to "Enhanced")
                    if (vm.player.has(ABPlayer.SELECTED) || analysis?.mixUpToDate == true) add(ABPlayer.SELECTED to "Speakers")
                }
                opts.forEachIndexed { i, (key, label) ->
                    SegmentedButton(
                        selected = ps.source == key, onClick = { vm.player.select(key) },
                        shape = SegmentedButtonDefaults.itemShape(i, opts.size), enabled = !busyHere,
                    ) { Text(label) }
                }
            }
            if (ps.source.startsWith("speaker:")) {
                val idx = ps.source.removePrefix("speaker:").toIntOrNull()
                val name = analysis?.speakers?.firstOrNull { it.index == idx }?.label ?: "one speaker"
                Text("Playing only $name", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
            if (rec.hasEnhanced) {
                Text(
                    "Enhanced with ${rec.enhancedEngine}, ${rec.enhancedLevel?.lowercase()} reduction",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                FilledIconButton(onClick = vm.player::toggle, enabled = !busyHere, modifier = Modifier.size(64.dp)) {
                    Icon(if (ps.playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (ps.playing) "Pause" else "Play", Modifier.size(36.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Slider(
                        value = ps.positionMs.toFloat(),
                        onValueChange = { vm.player.seek(it.toInt()) },
                        valueRange = 0f..ps.durationMs.coerceAtLeast(1).toFloat(),
                        enabled = !busyHere,
                    )
                    Text("${formatMs(ps.positionMs.toLong())} / ${formatMs(ps.durationMs.toLong())}", style = MaterialTheme.typography.bodySmall)
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 16.dp))

            // ---- Noise removal ----
            Text("Remove background noise", style = MaterialTheme.typography.titleLarge)
            Text("Runs on this phone. Nothing is uploaded.", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            Text("Noise reduction", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReductionLevel.entries.forEach { l ->
                    FilterChip(selected = level == l, onClick = { vm.level.value = l }, label = { Text(l.label) }, enabled = !busy)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("AI model", style = MaterialTheme.typography.titleSmall)
            EngineType.entries.forEach { e ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = engine == e, onClick = { vm.engine.value = e }, enabled = !busy)
                    Column {
                        Text(e.label)
                        Text(e.detail, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (busyHere) {
                task?.let { TaskCard(it, onCancel = vm::cancelTask) }
            } else {
                Button(onClick = { vm.enhance(id) }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(60.dp)) {
                    Icon(Icons.Default.AutoAwesome, null); Spacer(Modifier.width(8.dp))
                    Text(if (rec.hasEnhanced) "Re-process with these settings" else "Remove noise")
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 16.dp))

            // ---- Speakers (Phase 2) ----
            SpeakersSection(vm, rec, analysis, busy, busyHere, playing = ps.source,
                onExport = { f, name -> exportFile = f; exporter.launch(name) },
                onShare = { f, name -> ctx.startActivity(vm.shareFile(f, name)) })

            HorizontalDivider(Modifier.padding(vertical = 16.dp))

            // ---- Export ----
            Text("Export (WAV)", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            listOf(true, false).forEach { enh ->
                val enabled = !busyHere && (!enh || rec.hasEnhanced)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                    OutlinedButton(
                        onClick = { exportFile = if (enh) rec.enhanced else rec.original; exporter.launch(vm.exportName(rec, enh)) },
                        enabled = enabled, modifier = Modifier.weight(1f),
                    ) { Icon(Icons.Default.SaveAlt, null); Spacer(Modifier.width(6.dp)); Text(if (enh) "Save enhanced" else "Save original") }
                    OutlinedButton(
                        onClick = { ctx.startActivity(vm.shareIntent(rec, enh)) },
                        enabled = enabled, modifier = Modifier.weight(1f),
                    ) { Icon(Icons.Default.Share, null); Spacer(Modifier.width(6.dp)); Text("Share") }
                }
            }
            Text("Length ${formatMs(rec.durationMs)} · 48 kHz mono", style = MaterialTheme.typography.bodySmall)
        }
    }

    if (renaming) {
        var text by remember { mutableStateOf(rec.title) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.rename(id, text); renaming = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete recording?") },
            text = { Text("This deletes the original and enhanced audio from this phone.") },
            confirmButton = { TextButton(onClick = { deleting = false; vm.delete(id) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}
