package nz.hearbeam.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nz.hearbeam.app.record.RecordingService
import nz.hearbeam.app.ui.DetailScreen
import nz.hearbeam.app.ui.HearBeamTheme
import nz.hearbeam.app.ui.HomeScreen
import nz.hearbeam.app.ui.MainViewModel
import nz.hearbeam.app.ui.RecordScreen
import nz.hearbeam.app.ui.Screen
import nz.hearbeam.app.ui.VoicesScreen

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.RECORD_AUDIO] == true) vm.go(Screen.Record)
        else vm.toast("HearBeam needs microphone access to record")
    }

    private val pickAudio = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.import(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HearBeamTheme {
                val screen = vm.screen.collectAsStateWithLifecycle().value
                val rec = RecordingService.state.collectAsStateWithLifecycle().value
                BackHandler(enabled = screen != Screen.Home) { vm.go(Screen.Home) }
                when (screen) {
                    Screen.Home -> HomeScreen(
                        vm = vm, recordingActive = rec.active,
                        onRecord = ::openRecorder,
                        onImport = { pickAudio.launch(arrayOf("audio/*", "video/*")) },
                    )
                    Screen.Record -> RecordScreen(vm = vm, state = rec)
                    is Screen.Detail -> DetailScreen(vm = vm, id = screen.id)
                    Screen.Voices -> VoicesScreen(vm = vm)
                }
            }
        }
    }

    private fun openRecorder() {
        val needed = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            vm.go(Screen.Record)
        } else {
            permissions.launch(needed.toTypedArray())
        }
    }
}
