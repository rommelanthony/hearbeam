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
import nz.hearbeam.app.data.VoiceProfile
import nz.hearbeam.app.speaker.SpeakerAnalysis
import nz.hearbeam.app.speaker.SpeakerAnalyzer
import nz.hearbeam.app.speaker.TrackMixer
import nz.hearbeam.app.speaker.normalize
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

sealed interface Screen {
    data object Home : Screen
    data object Record : Screen
    data class Detail(val id: String) : Screen
    data object Voices : Screen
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

    val profiles: StateFlow<List<VoiceProfile>> = repo.profiles
    private val _analysis = MutableStateFlow<Pair<String, SpeakerAnalysis?>?>(null)
    /** Speaker analysis of the recording open in Detail (id to analysis, or null analysis if none yet). */
    val analysis: StateFlow<Pair<String, SpeakerAnalysis?>?> = _analysis
    var speakerCount = MutableStateFlow(-1)
    var separateOverlaps = MutableStateFlow(true)

    fun loadAnalysis(id: String) {
        val rec = repo.get(id) ?: return
        _analysis.value = id to SpeakerAnalysis.load(rec.speakersJson)
    }

    private fun updateAnalysis(id: String, f: (SpeakerAnalysis) -> SpeakerAnalysis) {
        val rec = repo.get(id) ?: return
        val cur = _analysis.value?.takeIf { it.first == id }?.second ?: return
        val next = f(cur)
        next.save(rec.speakersJson)
        _analysis.value = id to next
    }

    /** Playable versions of a recording for the player. */
    fun playerSources(rec: Recording): Map<String, File> {
        val m = linkedMapOf(ABPlayer.ORIGINAL to rec.original)
        if (rec.hasEnhanced) m[ABPlayer.ENHANCED] = rec.enhanced
        val a = _analysis.value?.takeIf { it.first == rec.id }?.second
        if (a != null) {
            if (a.mixUpToDate && rec.selectedMix.exists()) m[ABPlayer.SELECTED] = rec.selectedMix
            a.speakers.forEach { m[ABPlayer.speaker(it.index)] = rec.speakerTrack(it.index) }
        }
        return m
    }

    fun analyzeSpeakers(id: String) {
        if (job?.isActive == true) return toast("Please wait for the current task to finish")
        val rec = repo.get(id) ?: return
        val opts = SpeakerAnalyzer.Options(speakerCount.value, separateOverlaps.value)
        val ctx = getApplication<Application>()
        job = viewModelScope.launch {
            _task.value = Task("Finding speakers", id, 0f)
            val started = System.nanoTime()
            try {
                player.release()
                val result = withContext(Dispatchers.Default) {
                    SpeakerAnalyzer(ctx).analyze(rec, opts, repo.profiles.value,
                        onProgress = { label, p -> _task.update { it?.copy(label = label, progress = p) } },
                        isCancelled = { !isActive })
                }
                result.save(rec.speakersJson)
                rec.selectedMix.delete()
                _analysis.value = id to result
                renderMixNow(rec, result)
                val secs = (System.nanoTime() - started) / 1e9
                toast("Found ${result.speakers.size} speaker(s) in %.0f s".format(secs))
            } catch (e: CancellationException) {
                toast("Cancelled"); throw e
            } catch (e: Throwable) {
                toast("Speaker detection failed: ${e.message}")
            } finally {
                _task.value = null
                repo.get(id)?.let { player.load(playerSources(it), if (_analysis.value?.second != null) ABPlayer.SELECTED else ABPlayer.ENHANCED) }
            }
        }
    }

    fun setKeep(id: String, index: Int, keep: Boolean) = updateAnalysis(id) { a ->
        a.copy(speakers = a.speakers.map { if (it.index == index) it.copy(keep = keep) else it })
    }

    fun setVolume(id: String, index: Int, volume: Float) = updateAnalysis(id) { a ->
        a.copy(speakers = a.speakers.map { if (it.index == index) it.copy(volume = volume) else it })
    }

    fun renameSpeaker(id: String, index: Int, name: String) = updateAnalysis(id) { a ->
        a.copy(speakers = a.speakers.map { if (it.index == index) it.copy(label = name.trim().ifEmpty { it.label }) else it })
    }

    /** Re-renders selected.wav from the kept speakers and their volumes. */
    fun renderMix(id: String) {
        if (job?.isActive == true) return toast("Please wait for the current task to finish")
        val rec = repo.get(id) ?: return
        val a = _analysis.value?.takeIf { it.first == id }?.second ?: return
        job = viewModelScope.launch {
            _task.value = Task("Mixing selected speakers", id, 0f)
            try {
                player.release()
                renderMixNow(rec, a)
                toast("Mix updated")
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { toast("Mix failed: ${e.message}")
            } finally {
                _task.value = null
                player.load(playerSources(rec), ABPlayer.SELECTED)
            }
        }
    }

    private suspend fun renderMixNow(rec: Recording, a: SpeakerAnalysis) {
        val kept = a.speakers.filter { it.keep }.map { rec.speakerTrack(it.index) to it.volume }
        withContext(Dispatchers.Default) {
            if (kept.isEmpty()) {
                rec.selectedMix.delete()
            } else {
                TrackMixer.mix(kept, rec.selectedMix, onProgress = { p -> _task.update { it?.copy(progress = p) } })
            }
        }
        val next = a.copy(mixSignature = if (kept.isEmpty()) null else a.selectionSignature())
        next.save(rec.speakersJson)
        _analysis.value = rec.id to next
    }

    /** Folds speaker [from] into speaker [into] (when the AI split one person into two). */
    fun mergeSpeakers(id: String, into: Int, from: Int) {
        if (job?.isActive == true) return toast("Please wait for the current task to finish")
        val rec = repo.get(id) ?: return
        val a = _analysis.value?.takeIf { it.first == id }?.second ?: return
        job = viewModelScope.launch {
            _task.value = Task("Merging speakers", id, 0f)
            try {
                player.release()
                withContext(Dispatchers.Default) {
                    val tmp = File(rec.dir, "merge.wav")
                    TrackMixer.mix(listOf(rec.speakerTrack(into) to 1f, rec.speakerTrack(from) to 1f), tmp)
                    rec.speakerTrack(into).delete(); tmp.renameTo(rec.speakerTrack(into)); rec.speakerTrack(from).delete()
                }
                val src = a.speakers.first { it.index == from }
                val merged = a.copy(
                    speakers = a.speakers.filter { it.index != from }.map { s ->
                        if (s.index != into) s else s.copy(
                            talkMs = s.talkMs + src.talkMs,
                            embedding = s.embedding ?: src.embedding,
                            warnings = s.warnings.filterNot { it.startsWith("Very little") },
                        )
                    },
                    segments = a.segments.map { if (it.speaker == from) it.copy(speaker = into) else it },
                    overlaps = a.overlaps.map { o -> o.copy(speakers = o.speakers.map { if (it == from) into else it }.distinct()) },
                    mixSignature = null,
                )
                merged.save(rec.speakersJson)
                _analysis.value = id to merged
                renderMixNow(rec, merged)
                toast("Speakers merged")
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { toast("Merge failed: ${e.message}")
            } finally {
                _task.value = null
                player.load(playerSources(rec), ABPlayer.SELECTED)
            }
        }
    }

    /** Saves a detected speaker's voice as a profile. The UI confirms the person consented. */
    fun saveVoiceProfile(id: String, index: Int, name: String) {
        val a = _analysis.value?.takeIf { it.first == id }?.second ?: return
        val s = a.speakers.firstOrNull { it.index == index } ?: return
        val e = s.embedding ?: return toast("Not enough clear speech from this person to save their voice")
        val p = repo.addProfile(name, e)
        updateAnalysis(id) { an -> an.copy(speakers = an.speakers.map { if (it.index == index) it.copy(label = p.name, profileId = p.id) else it }) }
        toast("Saved voice profile for ${p.name}")
    }

    /** Enrols a voice profile from an audio file of that person (with their consent). */
    fun importVoiceSample(uri: Uri, name: String) {
        if (job?.isActive == true) return toast("Please wait for the current task to finish")
        val ctx = getApplication<Application>()
        job = viewModelScope.launch {
            _task.value = Task("Learning voice", null, 0f)
            val tmp = File(ctx.cacheDir, "voice_sample.wav")
            try {
                val e = withContext(Dispatchers.Default) {
                    AudioImporter.import(ctx, uri, tmp, onProgress = { p -> _task.update { it?.copy(progress = p * 0.8f) } })
                    SpeakerAnalyzer(ctx).embedFile(tmp)
                }
                repo.addProfile(name, normalize(e))
                toast("Saved voice profile for $name")
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { toast("Couldn't learn voice: ${e.message}")
            } finally { tmp.delete(); _task.value = null }
        }
    }

    fun deleteProfile(id: String) = repo.deleteProfile(id)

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
                repo.get(id)?.let { player.load(playerSources(it), ABPlayer.ENHANCED) }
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

    fun shareIntent(rec: Recording, enhanced: Boolean): Intent =
        shareFile(if (enhanced) rec.enhanced else rec.original, exportName(rec, enhanced))

    fun shareFile(src: File, name: String): Intent {
        val ctx = getApplication<Application>()
        val dir = File(ctx.cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val f = File(dir, name)
        src.copyTo(f, overwrite = true)
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("audio/wav").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Share audio",
        )
    }

    fun exportName(rec: Recording, enhanced: Boolean): String = exportName(rec, if (enhanced) "enhanced" else "original")

    fun exportName(rec: Recording, suffix: String): String {
        val base = rec.title.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().replace(' ', '_').ifEmpty { "recording" }
        val s = suffix.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().replace(' ', '_')
        return "${base}_$s.wav"
    }

    private fun displayName(uri: Uri): String? = runCatching {
        getApplication<Application>().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0).substringBeforeLast('.') else null }
    }.getOrNull()

    override fun onCleared() { player.release() }
}
