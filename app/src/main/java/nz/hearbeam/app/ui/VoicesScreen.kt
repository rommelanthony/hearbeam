package nz.hearbeam.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date

/** Saved voice profiles (consenting people HearBeam should recognise). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoicesScreen(vm: MainViewModel) {
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val task by vm.task.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<Uri?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pending = it }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Voice profiles") },
                navigationIcon = { IconButton(onClick = { vm.go(Screen.Home) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        snackbarHost = { MessageHost(vm) },
    ) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize()) {
            Text(
                "HearBeam labels these people automatically when it finds speakers. Profiles are voice fingerprints " +
                    "kept only on this phone. Add someone from a recording (Speakers > ⋮ > Save voice profile) or from a " +
                    "short audio sample of just their voice.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(onClick = { picker.launch(arrayOf("audio/*")) }, enabled = task == null, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Icon(Icons.Default.FileOpen, null); Spacer(Modifier.width(8.dp)); Text("Add from a voice sample")
            }
            task?.let { TaskCard(it, onCancel = vm::cancelTask) }
            Spacer(Modifier.height(16.dp))
            if (profiles.isEmpty()) Text("No voice profiles yet.")
            profiles.forEach { p ->
                Card(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.titleMedium)
                            Text("Added " + DateFormat.getDateInstance().format(Date(p.createdAt)), style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { deleting = p.id }) { Icon(Icons.Default.Delete, "Delete ${p.name}") }
                    }
                }
            }
        }
    }
    pending?.let { uri ->
        var name by remember { mutableStateOf("") }
        var consent by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { pending = null }, title = { Text("Who is this?") },
            text = {
                Column {
                    Text("Use at least 5 seconds of only this person talking.")
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(consent, { consent = it }); Text("This person agreed to have their voice saved")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.importVoiceSample(uri, name.trim()); pending = null }, enabled = consent && name.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
    }
    deleting?.let { id ->
        AlertDialog(
            onDismissRequest = { deleting = null }, title = { Text("Delete voice profile?") },
            text = { Text("Existing recordings keep their names; new recordings won't recognise this voice.") },
            confirmButton = { TextButton(onClick = { vm.deleteProfile(id); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}
