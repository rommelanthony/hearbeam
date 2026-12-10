package nz.hearbeam.app.record

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import nz.hearbeam.app.HearBeamApp
import nz.hearbeam.app.MainActivity
import nz.hearbeam.app.R
import nz.hearbeam.app.audio.SAMPLE_RATE
import nz.hearbeam.app.audio.WavWriter
import nz.hearbeam.app.data.Source
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

data class RecordingState(
    val active: Boolean = false,
    val paused: Boolean = false,
    val elapsedMs: Long = 0,
    /** Recent peak levels 0..1, newest last, for the live waveform. */
    val levels: List<Float> = emptyList(),
    val clipping: Boolean = false,
    val error: String? = null,
    /** Id of the recording that was just saved (consumed by the UI). */
    val savedId: String? = null,
)

/**
 * Foreground service that owns the microphone while recording. Android shows its own
 * privacy indicator; HearBeam also keeps an ongoing "Recording" notification with Stop.
 */
class RecordingService : Service() {
    private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile private var paused = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start()
            ACTION_PAUSE -> { paused = true; _state.update { it.copy(paused = true) }; notifyUpdate() }
            ACTION_RESUME -> { paused = false; _state.update { it.copy(paused = false) }; notifyUpdate() }
            ACTION_STOP -> running = false
        }
        return START_NOT_STICKY
    }

    private fun start() {
        if (running) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _state.value = RecordingState(error = "Microphone permission is required")
            stopSelf(); return
        }
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
        )
        val repo = (application as HearBeamApp).repository
        val (id, dir) = repo.newDir()
        repo.activeRecordingId = id
        running = true; paused = false
        _state.value = RecordingState(active = true)
        thread = Thread({ recordLoop(id, File(dir, "original.wav")) }, "hearbeam-record").apply { start() }
    }

    @SuppressLint("MissingPermission")
    private fun recordLoop(id: String, file: File) {
        val repo = (application as HearBeamApp).repository
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        var rec: AudioRecord? = null
        var writer: WavWriter? = null
        var error: String? = null
        try {
            // VOICE_RECOGNITION avoids most device-side AGC/noise processing, so the
            // "original" stays close to what the microphone actually captured.
            rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf, SAMPLE_RATE / 5 * 2),
            )
            check(rec.state == AudioRecord.STATE_INITIALIZED) { "Microphone unavailable" }
            writer = WavWriter(file)
            val buf = ShortArray(SAMPLE_RATE / 20) // 50 ms
            rec.startRecording()
            val levels = ArrayDeque<Float>()
            var lastUi = 0L
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) { if (n < 0) error("Microphone read failed ($n)"); continue }
                if (paused) continue
                writer.write(buf, n)
                var peak = 0
                for (i in 0 until n) peak = max(peak, abs(buf[i].toInt()))
                levels.addLast(peak / 32768f)
                if (levels.size > 120) levels.removeFirst()
                val now = SystemClock.elapsedRealtime()
                if (now - lastUi > 80) {
                    lastUi = now
                    _state.update {
                        it.copy(
                            elapsedMs = writer.samplesWritten * 1000 / SAMPLE_RATE,
                            levels = levels.toList(), clipping = peak >= 32700,
                        )
                    }
                }
            }
        } catch (t: Throwable) {
            error = t.message ?: "Recording failed"
        } finally {
            runCatching { rec?.stop() }
            rec?.release()
            writer?.close()
        }
        val samples = writer?.samplesWritten ?: 0
        if (samples > SAMPLE_RATE / 2) {
            val title = "Recording " + SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date())
            repo.insert(id, title, samples * 1000 / SAMPLE_RATE, Source.RECORDED)
            _state.value = RecordingState(savedId = id, error = error)
        } else {
            repo.dirFor(id).deleteRecursively()
            _state.value = RecordingState(error = error ?: "Recording too short, not saved")
        }
        repo.activeRecordingId = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        fun action(a: String, code: Int) = PendingIntent.getService(
            this, code, Intent(this, RecordingService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE,
        )
        val b = NotificationCompat.Builder(this, HearBeamApp.CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentTitle(if (paused) "HearBeam recording paused" else "HearBeam is recording")
            .setContentText("Tap to open. Only record people who have agreed.")
            .setOngoing(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (paused) b.addAction(0, "Resume", action(ACTION_RESUME, 2)) else b.addAction(0, "Pause", action(ACTION_PAUSE, 1))
        b.addAction(0, "Stop", action(ACTION_STOP, 3))
        return b.build()
    }

    private fun notifyUpdate() {
        if (running) getSystemService(android.app.NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 1
        const val ACTION_START = "nz.hearbeam.app.START"
        const val ACTION_PAUSE = "nz.hearbeam.app.PAUSE"
        const val ACTION_RESUME = "nz.hearbeam.app.RESUME"
        const val ACTION_STOP = "nz.hearbeam.app.STOP"

        private val _state = MutableStateFlow(RecordingState())
        val state: StateFlow<RecordingState> = _state

        fun send(context: Context, action: String) {
            val i = Intent(context, RecordingService::class.java).setAction(action)
            if (action == ACTION_START) ContextCompat.startForegroundService(context, i) else context.startService(i)
        }

        fun consumeSaved() = _state.update { it.copy(savedId = null, error = null) }
    }
}
