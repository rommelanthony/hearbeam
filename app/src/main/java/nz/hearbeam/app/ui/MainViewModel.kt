package nz.hearbeam.app.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nz.hearbeam.app.HearBeamApp
import nz.hearbeam.app.audio.AudioImporter
import nz.hearbeam.app.audio.EngineType
import nz.hearbeam.app.audio.Enhancer
import nz.hearbeam.app.audio.ReductionLevel
import nz.hearbeam.app.audio.createEngine
import nz.hearbeam.app.data.Recording
import nz.hearbeam.app.data.Source
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

sealed interface Screen {
    data object Home : Screen
    data object Record : Screen
    data class Detail(val id: String) : Screen
}

/** A long-running import or enhancement, shown with a progress bar. */
data class Task(val label: String, val recordingId: String?, val progress: Float)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as HearBeamApp).repository
    val recordings: StateFlow<List<Recording>> = repo.items

    private val _screen = MutableStateFlow<Screen>(Screen.Home)
    val screen: StateFlow<Screen> = _screen

    private val _task = MutableStateFlow<Task?>(null)
    val task: StateFlow<Task?> = _task

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    var engine = MutableStateFlow(EngineType.DEEP_FILTER)
    var level = MutableStateFlow(ReductionLevel.HIGH)

    val player = ABPlayer()
    private var job: Job? = null

    fun go(s: Screen) {
        if (s !is Screen.Detail) player.release()
        _screen.value = s
    }

    fun toast(msg: String?) { _message.value = msg }

    fun import(uri: Uri) {
        if (job?.isActive == true) return toast("Please wait for the current task to finish")
        val ctx = getApplication<Application>()
        job = viewModelScope.launch {
            val (id, dir) = repo.newDir()
            _task.value = Task("Importing audio", null, 0f)
            try {
                val ms = withContext(Dispatchers.Default) {
                    AudioImporter.import(ctx, uri, File(dir, "original.wav"),
                        onProgress = { p -> _task.update { it?.copy(progress = p) } },
                        isCancelled = { !isActive })
                }
                repo.insert(id, displayName(uri) ?: "Imported audio", ms, Source.IMPORTED)
                _screen.value = Screen.Detail(id)
                enhance(id, chained = true)
            } catch (e: CancellationException) {
                dir.deleteRecursively(); throw e
            } catch (e: Throwable) {
                dir.deleteRecursively()
                toast("Couldn't import: ${e.message}")
            } finally {
                if (_task.value?.label == "Importing audio") _task.value = null
            }
        }
    }

    fun enhance(id: String, chained: Boolean = false) {
        if (!chained && job?.isActive == true) return toast("Please wait for the current task to finish")
        val rec = repo.get(id) ?: return
        val type = engine.value
        val lvl = level.value
        val ctx = getApplication<Application>()
        val run: suspend () -> Unit = {
            _task.value = Task("Removing noise (${type.label})", id, 0f)
            val started = System.nanoTime()
            try {
                player.release()
                withContext(Dispatchers.Default) {
                    createEngine(ctx, type, lvl).use { eng ->
                        val active = kotlin.coroutines.coroutineContext
                        Enhancer.enhance(eng, rec.original, rec.enhanced,
                            onProgress = { p -> _task.update { it?.copy(progress = p) } },
                            isCancelled = { !active.isActive })
                    }
                }
                repo.setEnhanced(id, type.label, lvl.label)
                val secs = (System.nanoTime() - started) / 1e9
                toast("Noise removed in %.1f s (%.1fx real time)".format(secs, rec.durationMs / 1000.0 / secs))
                repo.get(id)?.let { player.load(it.original, it.enhanced, useEnhanced = true) }
            } catch (e: CancellationException) {
                toast("Cancelled"); throw e
            } catch (e: Throwable) {
                toast("Noise removal failed: ${e.message}")
            } finally {
                _task.value = null
            }
        }
        job = viewModelScope.launch { run() }
    }

    fun cancelTask() { job?.cancel() }

    fun rename(id: String, title: String) = repo.rename(id, title.trim().ifEmpty { "Untitled" })

    fun delete(id: String) {
        player.release()
        repo.delete(id)
        _screen.value = Screen.Home
    }

    fun exportTo(file: File, uri: Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                ctx.contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            }.onSuccess { toast("Exported") }.onFailure { toast("Export failed: ${it.message}") }
        }
    }

    fun shareIntent(rec: Recording, enhanced: Boolean): Intent {
        val ctx = getApplication<Application>()
        val dir = File(ctx.cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val f = File(dir, exportName(rec, enhanced))
        (if (enhanced) rec.enhanced else rec.original).copyTo(f, overwrite = true)
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("audio/wav").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Share audio",
        )
    }

    fun exportName(rec: Recording, enhanced: Boolean): String {
        val base = rec.title.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().replace(' ', '_').ifEmpty { "recording" }
        return base + (if (enhanced) "_enhanced" else "_original") + ".wav"
    }

    private fun displayName(uri: Uri): String? = runCatching {
        getApplication<Application>().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0).substringBeforeLast('.') else null }
    }.getOrNull()

    override fun onCleared() { player.release() }
}
