package nz.hearbeam.app.ui

import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Plays one of several versions of a recording (original, enhanced, selected speakers, a single
 * speaker) and switches between them at the same position.
 */
class ABPlayer {
    data class State(
        val playing: Boolean = false,
        val positionMs: Int = 0,
        val durationMs: Int = 0,
        val source: String = ORIGINAL,
    ) {
        val enhanced: Boolean get() = source == ENHANCED
    }

    private var player: MediaPlayer? = null
    private var sources: Map<String, File> = emptyMap()
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    fun load(original: File, enhanced: File?, useEnhanced: Boolean) {
        val m = mutableMapOf(ORIGINAL to original)
        if (enhanced != null && enhanced.exists()) m[ENHANCED] = enhanced
        load(m, if (useEnhanced && ENHANCED in m) ENHANCED else ORIGINAL)
    }

    fun load(sources: Map<String, File>, initial: String) {
        this.sources = sources.filterValues { it.exists() }
        val key = if (initial in this.sources) initial else ORIGINAL
        this.sources[key]?.let { open(key, it, 0, false) }
    }

    fun has(key: String) = key in sources

    private fun open(key: String, file: File, positionMs: Int, play: Boolean) {
        player?.release()
        val p = MediaPlayer()
        p.setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        )
        p.setDataSource(file.absolutePath)
        p.prepare()
        p.seekTo(positionMs.coerceAtMost(p.duration))
        p.setOnCompletionListener { _state.value = _state.value.copy(playing = false, positionMs = 0); it.seekTo(0) }
        if (play) p.start()
        player = p
        _state.value = State(play, positionMs, p.duration, key)
    }

    fun select(key: String) {
        val f = sources[key] ?: return
        if (_state.value.source == key && player != null) return
        val pos = player?.currentPosition ?: 0
        open(key, f, pos, player?.isPlaying == true)
    }

    fun setEnhanced(on: Boolean) = select(if (on) ENHANCED else ORIGINAL)

    fun toggle() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.start()
        _state.value = _state.value.copy(playing = p.isPlaying)
    }

    fun seek(ms: Int) {
        player?.seekTo(ms); _state.value = _state.value.copy(positionMs = ms)
    }

    fun tick() {
        val p = player ?: return
        if (p.isPlaying) _state.value = _state.value.copy(positionMs = p.currentPosition)
    }

    fun release() {
        player?.release(); player = null
        _state.value = State()
    }

    companion object {
        const val ORIGINAL = "original"
        const val ENHANCED = "enhanced"
        const val SELECTED = "selected"
        fun speaker(i: Int) = "speaker:$i"
    }
}
