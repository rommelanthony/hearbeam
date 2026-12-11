package nz.hearbeam.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import nz.hearbeam.app.audio.SAMPLE_RATE
import nz.hearbeam.app.audio.WavWriter
import java.io.File
import java.util.UUID

enum class Source { RECORDED, IMPORTED }

data class Recording(
    val id: String,
    val title: String,
    val createdAt: Long,
    val durationMs: Long,
    val source: Source,
    val enhancedEngine: String?,
    val enhancedLevel: String?,
    val dir: File,
) {
    val original: File get() = File(dir, "original.wav")
    val enhanced: File get() = File(dir, "enhanced.wav")
    val hasEnhanced: Boolean get() = enhancedEngine != null && enhanced.exists()
    /** Phase 2 speaker analysis (speakers.json) and the mix of the speakers the user kept. */
    val speakersJson: File get() = File(dir, "speakers.json")
    val selectedMix: File get() = File(dir, "selected.wav")
    fun speakerTrack(index: Int) = File(dir, "speaker_$index.wav")
}

/** A consenting person's saved voice, used to label them automatically in new recordings. */
data class VoiceProfile(val id: String, val name: String, val embedding: FloatArray, val createdAt: Long)

/**
 * Local-only storage: audio in the app's private files directory, metadata in SQLite.
 * Nothing leaves the device unless the user exports or shares it.
 */
class RecordingRepository(context: Context) {
    private val root = File(context.filesDir, "recordings").apply { mkdirs() }
    private val db = Db(context)
    private val _items = MutableStateFlow<List<Recording>>(emptyList())
    val items: StateFlow<List<Recording>> = _items
    private val _profiles = MutableStateFlow<List<VoiceProfile>>(emptyList())
    val profiles: StateFlow<List<VoiceProfile>> = _profiles

    init {
        recoverOrphans()
        refresh()
        refreshProfiles()
    }

    fun addProfile(name: String, embedding: FloatArray): VoiceProfile {
        val p = VoiceProfile(UUID.randomUUID().toString(), name.trim().ifEmpty { "Voice" }, embedding, System.currentTimeMillis())
        val bb = java.nio.ByteBuffer.allocate(embedding.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        embedding.forEach { bb.putFloat(it) }
        db.writableDatabase.insertOrThrow("voice_profiles", null, ContentValues().apply {
            put("id", p.id); put("name", p.name); put("embedding", bb.array()); put("created_at", p.createdAt)
        })
        refreshProfiles()
        return p
    }

    fun deleteProfile(id: String) {
        db.writableDatabase.delete("voice_profiles", "id=?", arrayOf(id))
        refreshProfiles()
    }

    private fun refreshProfiles() {
        val list = mutableListOf<VoiceProfile>()
        db.readableDatabase.rawQuery("SELECT id,name,embedding,created_at FROM voice_profiles ORDER BY name", null).use { c ->
            while (c.moveToNext()) {
                val bb = java.nio.ByteBuffer.wrap(c.getBlob(2)).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                val e = FloatArray(bb.remaining() / 4) { bb.float }
                list += VoiceProfile(c.getString(0), c.getString(1), e, c.getLong(3))
            }
        }
        _profiles.value = list
    }

    fun newDir(): Pair<String, File> {
        val id = UUID.randomUUID().toString()
        return id to File(root, id).apply { mkdirs() }
    }

    fun dirFor(id: String) = File(root, id)

    fun insert(id: String, title: String, durationMs: Long, source: Source) {
        db.writableDatabase.insertOrThrow("recordings", null, ContentValues().apply {
            put("id", id); put("title", title); put("created_at", System.currentTimeMillis())
            put("duration_ms", durationMs); put("source", source.name)
        })
        refresh()
    }

    fun setEnhanced(id: String, engine: String?, level: String?) {
        db.writableDatabase.update("recordings", ContentValues().apply {
            put("enhanced_engine", engine); put("enhanced_level", level)
        }, "id=?", arrayOf(id))
        refresh()
    }

    fun rename(id: String, title: String) {
        db.writableDatabase.update("recordings", ContentValues().apply { put("title", title) }, "id=?", arrayOf(id))
        refresh()
    }

    fun delete(id: String) {
        db.writableDatabase.delete("recordings", "id=?", arrayOf(id))
        File(root, id).deleteRecursively()
        refresh()
    }

    fun get(id: String): Recording? = _items.value.firstOrNull { it.id == id }

    fun refresh() {
        val list = mutableListOf<Recording>()
        db.readableDatabase.rawQuery(
            "SELECT id,title,created_at,duration_ms,source,enhanced_engine,enhanced_level FROM recordings ORDER BY created_at DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                list += Recording(
                    id = id, title = c.getString(1), createdAt = c.getLong(2), durationMs = c.getLong(3),
                    source = Source.valueOf(c.getString(4)),
                    enhancedEngine = c.getString(5), enhancedLevel = c.getString(6), dir = File(root, id),
                )
            }
        }
        _items.value = list
    }

    /** A recording whose process died before it was saved: repair the WAV and list it. */
    private fun recoverOrphans() {
        val known = mutableSetOf<String>()
        db.readableDatabase.rawQuery("SELECT id FROM recordings", null).use { c ->
            while (c.moveToNext()) known += c.getString(0)
        }
        root.listFiles()?.filter { it.isDirectory && it.name !in known }?.forEach { dir ->
            val wav = File(dir, "original.wav")
            if (wav.exists() && wav.length() > 44 + SAMPLE_RATE) {
                val samples = WavWriter.repair(wav)
                db.writableDatabase.insert("recordings", null, ContentValues().apply {
                    put("id", dir.name); put("title", "Recovered recording")
                    put("created_at", dir.lastModified()); put("duration_ms", samples * 1000 / SAMPLE_RATE)
                    put("source", Source.RECORDED.name)
                })
            } else if (!isActive(dir.name)) {
                dir.deleteRecursively()
            }
        }
    }

    /** Set by the recording service so an in-progress directory is never treated as orphaned. */
    @Volatile var activeRecordingId: String? = null
    private fun isActive(id: String) = activeRecordingId == id

    private class Db(ctx: Context) : SQLiteOpenHelper(ctx, "hearbeam.db", null, 2) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE recordings(
                    id TEXT PRIMARY KEY, title TEXT NOT NULL, created_at INTEGER NOT NULL,
                    duration_ms INTEGER NOT NULL, source TEXT NOT NULL,
                    enhanced_engine TEXT, enhanced_level TEXT)""",
            )
            createProfiles(db)
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) createProfiles(db)
        }
        private fun createProfiles(db: SQLiteDatabase) = db.execSQL(
            "CREATE TABLE IF NOT EXISTS voice_profiles(id TEXT PRIMARY KEY, name TEXT NOT NULL, embedding BLOB NOT NULL, created_at INTEGER NOT NULL)",
        )
    }
}
