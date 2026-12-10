package nz.hearbeam.app.ui

import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** Plays the original or enhanced file and switches between them at the same position. */
class ABPlayer {
    data class State(
        val playing: Boolean = false,
        val positionMs: Int = 0,
        val durationMs: Int = 0,
        val enhanced: Boolean = false,
    )

    private var player: MediaPlayer? = null
    private var original: File? = null
    private var enhanced: File? = null
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    fun load(original: File, enhanced: File?, useEnhanced: Boolean) {
        this.original = original
        this.enhanced = enhanced?.takeIf { it.exists() }
        open(if (useEnhanced && this.enhanced != null) this.enhanced!! else original, 0, false)
    }

    private fun open(file: File, positionMs: Int, play: Boolean) {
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
        _state.value = State(play, positionMs, p.duration, file == enhanced)
    }

    fun setEnhanced(on: Boolean) {
        val target = if (on) enhanced ?: return else original ?: return
        if (_state.value.enhanced == on && player != null) return
        val pos = player?.currentPosition ?: 0
        open(target, pos, player?.isPlaying == true)
    }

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
}
