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
}

/**
 * Local-only storage: audio in the app's private files directory, metadata in SQLite.
 * Nothing leaves the device unless the user exports or shares it.
 */
class RecordingRepository(context: Context) {
    private val root = File(context.filesDir, "recordings").apply { mkdirs() }
    private val db = Db(context)
    private val _items = MutableStateFlow<List<Recording>>(emptyList())
    val items: StateFlow<List<Recording>> = _items

    init {
        recoverOrphans()
        refresh()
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

    private class Db(ctx: Context) : SQLiteOpenHelper(ctx, "hearbeam.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE recordings(
                    id TEXT PRIMARY KEY, title TEXT NOT NULL, created_at INTEGER NOT NULL,
                    duration_ms INTEGER NOT NULL, source TEXT NOT NULL,
                    enhanced_engine TEXT, enhanced_level TEXT)""",
            )
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }
}
