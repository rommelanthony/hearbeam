package nz.hearbeam.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nz.hearbeam.app.data.Recording
import nz.hearbeam.app.speaker.SpeakerAnalysis
import nz.hearbeam.app.speaker.SpeakerInfo
import java.io.File

val SpeakerColors = listOf(
    Color(0xFF1E88E5), Color(0xFFE53935), Color(0xFF43A047), Color(0xFFFB8C00),
    Color(0xFF8E24AA), Color(0xFF00ACC1), Color(0xFF6D4C41), Color(0xFF546E7A),
)

fun speakerColor(i: Int) = SpeakerColors[i % SpeakerColors.size]

@Composable
fun SpeakersSection(
    vm: MainViewModel, rec: Recording, analysis: SpeakerAnalysis?, busy: Boolean, busyHere: Boolean, playing: String,
    onExport: (File, String) -> Unit, onShare: (File, String) -> Unit,
) {
    val count by vm.speakerCount.collectAsStateWithLifecycle()
    val separate by vm.separateOverlaps.collectAsStateWithLifecycle()
    Text("Speakers", style = MaterialTheme.typography.titleLarge)
    Text(
        "Find who is talking, keep only the people you choose, and turn others down. " +
            "Only use this with people who agreed to be recorded.",
        style = MaterialTheme.typography.bodySmall,
    )
    Spacer(Modifier.height(8.dp))

    if (analysis == null) {
        Text("How many people are talking?", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(-1 to "Auto", 2 to "2", 3 to "3", 4 to "4", 5 to "5").forEach { (n, l) ->
                FilterChip(selected = count == n, onClick = { vm.speakerCount.value = n }, label = { Text(l) }, enabled = !busy)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Separate overlapping voices")
                Text("Slower. Splits moments when two people talk at once.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = separate, onCheckedChange = { vm.separateOverlaps.value = it }, enabled = !busy)
        }
        Spacer(Modifier.height(8.dp))
        if (!busyHere) {
            Button(onClick = { vm.analyzeSpeakers(rec.id) }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(60.dp)) {
                Icon(Icons.Default.PersonSearch, null); Spacer(Modifier.width(8.dp)); Text("Find speakers")
            }
            if (!rec.hasEnhanced) {
                Text("Tip: remove noise first for better speaker detection.", style = MaterialTheme.typography.bodySmall)
            }
        }
        return
    }

    // ---- Results ----
    Timeline(analysis, Modifier.fillMaxWidth().height(28.dp + 14.dp * analysis.speakers.size))
    Spacer(Modifier.height(8.dp))
    val separated = analysis.overlaps.count { it.separated }
    val mixed = analysis.overlaps.size - separated
    if (analysis.overlaps.isNotEmpty()) {
        Text(
            "Overlapping speech: $separated part(s) separated by AI" +
                (if (mixed > 0) ", $mixed kept mixed because the AI wasn't sure who was who" else ""),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Spacer(Modifier.height(8.dp))
    analysis.speakers.forEach { s ->
        SpeakerRow(vm, rec, analysis, s, enabled = !busyHere, playing = playing == ABPlayer.speaker(s.index), onExport, onShare)
        Spacer(Modifier.height(8.dp))
    }
    val kept = analysis.speakers.count { it.keep }
    if (!busyHere) {
        Button(
            onClick = { vm.renderMix(rec.id) },
            enabled = !busy && kept > 0 && !analysis.mixUpToDate,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) {
            Text(
                when {
                    kept == 0 -> "Select at least one speaker"
                    analysis.mixUpToDate -> "Mix is up to date ($kept speaker${if (kept > 1) "s" else ""})"
                    else -> "Update mix of $kept selected speaker${if (kept > 1) "s" else ""}"
                },
            )
        }
    }
    if (analysis.mixUpToDate && rec.selectedMix.exists()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            OutlinedButton(onClick = { onExport(rec.selectedMix, vm.exportName(rec, "selected_speakers")) }, enabled = !busyHere, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.SaveAlt, null); Spacer(Modifier.width(6.dp)); Text("Save mix")
            }
            OutlinedButton(onClick = { onShare(rec.selectedMix, vm.exportName(rec, "selected_speakers")) }, enabled = !busyHere, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.Share, null); Spacer(Modifier.width(6.dp)); Text("Share")
            }
        }
    }
    TextButton(onClick = { vm.analyzeSpeakers(rec.id) }, enabled = !busy) { Text("Run speaker detection again") }
}

@Composable
private fun SpeakerRow(
    vm: MainViewModel, rec: Recording, a: SpeakerAnalysis, s: SpeakerInfo, enabled: Boolean, playing: Boolean,
    onExport: (File, String) -> Unit, onShare: (File, String) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var merging by remember { mutableStateOf(false) }
    var vol by remember(s.index, s.volume) { mutableFloatStateOf(s.volume) }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (playing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = s.keep, onCheckedChange = { vm.setKeep(rec.id, s.index, it) }, enabled = enabled)
                Box(Modifier.size(12.dp).background(speakerColor(s.index), CircleShape))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.label, style = MaterialTheme.typography.titleMedium)
                        if (s.profileId != null) {
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.Default.RecordVoiceOver, "Recognised voice profile", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Text(
                        "Talks ${formatMs(s.talkMs)}" + (s.confidence?.let { " · confidence ${(it * 100).toInt()}%" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                IconButton(onClick = { vm.player.select(ABPlayer.speaker(s.index)); if (!vm.player.state.value.playing) vm.player.toggle() }, enabled = enabled) {
                    Icon(Icons.Default.Headphones, "Listen to ${s.label} only")
                }
                Box {
                    IconButton(onClick = { menu = true }, enabled = enabled) { Icon(Icons.Default.MoreVert, "More for ${s.label}") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menu = false; renaming = true })
                        DropdownMenuItem(
                            text = { Text("Save voice profile") }, leadingIcon = { Icon(Icons.Default.RecordVoiceOver, null) },
                            enabled = s.embedding != null, onClick = { menu = false; saving = true },
                        )
                        if (a.speakers.size > 1) {
                            DropdownMenuItem(text = { Text("Same person as…") }, leadingIcon = { Icon(Icons.Default.CallMerge, null) }, onClick = { menu = false; merging = true })
                        }
                        DropdownMenuItem(
                            text = { Text("Save this speaker's track") }, leadingIcon = { Icon(Icons.Default.SaveAlt, null) },
                            onClick = { menu = false; onExport(rec.speakerTrack(s.index), vm.exportName(rec, s.label)) },
                        )
                        DropdownMenuItem(
                            text = { Text("Share this speaker's track") }, leadingIcon = { Icon(Icons.Default.Share, null) },
                            onClick = { menu = false; onShare(rec.speakerTrack(s.index), vm.exportName(rec, s.label)) },
                        )
                    }
                }
            }
            if (s.keep) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Volume ${(vol * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(96.dp))
                    Slider(
                        value = vol, onValueChange = { vol = it }, onValueChangeFinished = { vm.setVolume(rec.id, s.index, vol) },
                        valueRange = 0.25f..2f, enabled = enabled, modifier = Modifier.weight(1f),
                    )
                }
            }
            s.warnings.forEach { w ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = "Uncertain: $w" }) {
                    Icon(Icons.Default.Warning, null, Modifier.size(16.dp), tint = Color(0xFFF9A825))
                    Spacer(Modifier.width(4.dp))
                    Text(w, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    if (renaming) {
        var text by remember { mutableStateOf(s.label) }
        AlertDialog(
            onDismissRequest = { renaming = false }, title = { Text("Rename speaker") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.renameSpeaker(rec.id, s.index, text); renaming = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (saving) {
        var text by remember { mutableStateOf(if (s.label.startsWith("Speaker ")) "" else s.label) }
        var consent by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { saving = false }, title = { Text("Save voice profile") },
            text = {
                Column {
                    Text("HearBeam will recognise this voice in future recordings. The profile is a voice fingerprint stored only on this phone.")
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(text, { text = it }, label = { Text("Name") }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(consent, { consent = it })
                        Text("This person agreed to have their voice saved")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.saveVoiceProfile(rec.id, s.index, text); saving = false }, enabled = consent && text.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { saving = false }) { Text("Cancel") } },
        )
    }
    if (merging) {
        AlertDialog(
            onDismissRequest = { merging = false }, title = { Text("${s.label} is the same person as…") },
            text = {
                Column {
                    a.speakers.filter { it.index != s.index }.forEach { o ->
                        TextButton(onClick = { merging = false; vm.mergeSpeakers(rec.id, into = o.index, from = s.index) }) {
                            Box(Modifier.size(10.dp).background(speakerColor(o.index), CircleShape)); Spacer(Modifier.width(8.dp)); Text(o.label)
                        }
                    }
                }
            },
            confirmButton = {}, dismissButton = { TextButton(onClick = { merging = false }) { Text("Cancel") } },
        )
    }
}

/** Who-spoke-when bars, one lane per speaker, with overlaps marked underneath. */
@Composable
private fun Timeline(a: SpeakerAnalysis, modifier: Modifier) {
    val dur = a.durationMs.coerceAtLeast(1).toFloat()
    val lanes = a.speakers.map { it.index }
    val outline = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.semantics { contentDescription = "Timeline of who spoke when" }) {
        val laneH = 12.dp.toPx(); val gap = 2.dp.toPx()
        lanes.forEachIndexed { li, idx ->
            val y = li * (laneH + gap)
            drawRect(outline.copy(alpha = 0.3f), Offset(0f, y), Size(size.width, laneH))
            a.segments.filter { it.speaker == idx }.forEach { s ->
                val x0 = s.startMs / dur * size.width; val x1 = s.endMs / dur * size.width
                drawRect(speakerColor(idx), Offset(x0, y), Size((x1 - x0).coerceAtLeast(1f), laneH))
            }
        }
        val y = lanes.size * (laneH + gap) + gap
        a.overlaps.forEach { o ->
            val x0 = o.startMs / dur * size.width; val x1 = o.endMs / dur * size.width
            drawRect(if (o.separated) Color(0xFF43A047) else Color(0xFFF9A825), Offset(x0, y), Size((x1 - x0).coerceAtLeast(2f), laneH / 2))
        }
    }
}
