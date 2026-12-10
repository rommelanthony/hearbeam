package nz.hearbeam.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import nz.hearbeam.app.data.RecordingRepository

class HearBeamApp : Application() {
    lateinit var repository: RecordingRepository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        repository = RecordingRepository(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_RECORDING, "Recording", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while HearBeam is using the microphone"
            },
        )
    }

    companion object {
        const val CHANNEL_RECORDING = "recording"
        lateinit var instance: HearBeamApp
            private set
    }
}
