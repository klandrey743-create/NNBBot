package com.nbbot

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicLong

object DiagnosticStore {
    private lateinit var app: Context
    @Volatile private var initialized = false
    private val sequence = AtomicLong(0)
    private val frameSequence = AtomicLong(0)
    @Volatile private var directory: File? = null
    @Volatile private var frozenForExport = false
    private var startElapsed = 0L

    fun initialize(context: Context) { app = context.applicationContext; initialized = true }

    @Synchronized fun clearCurrentSession() {
        directory = null
        frozenForExport = false
        startElapsed = 0L
        sequence.set(0)
        frameSequence.set(0)
    }

    @Synchronized fun beginSession(width: Int, height: Int, model: String, sdk: Int) {
        val id = "session-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + "-" + (System.nanoTime() % 100000)
        directory = File(app.filesDir, "diagnostics/$id").apply { mkdirs() }
        frozenForExport = false
        startElapsed = SystemClock.elapsedRealtime()
        sequence.set(0)
        frameSequence.set(0)
        File(directory, "session_info.json").writeText(JSONObject()
            .put("session_id", id).put("started_at_utc", utcNow())
            .put("screen_width", width).put("screen_height", height)
            .put("device_model", model).put("android_sdk", sdk).toString(2))
        event("session_started")
    }

    @Synchronized fun event(type: String, data: Map<String, Any?> = emptyMap()) {
        if (!initialized || frozenForExport) return
        try {
            val dir = directory ?: File(app.filesDir, "diagnostics/bootstrap").apply { mkdirs() }
            dir.mkdirs()
            val number = sequence.incrementAndGet()
            val json = JSONObject().put("schema_version", 1)
                .put("event_id", "evt-$number").put("sequence_no", number)
                .put("timestamp_utc", utcNow())
                .put("elapsed_ms", if (startElapsed == 0L) 0 else SystemClock.elapsedRealtime() - startElapsed)
                .put("module", "NNBBot").put("event_type", type).put("data", JSONObject(data))
            FileOutputStream(File(dir, "events.jsonl"), true).bufferedWriter().use { writer ->
                writer.append(json.toString())
                writer.newLine()
            }
        } catch (_: Exception) {
            // Diagnostic logging must never terminate the capture/analysis worker.
        }
    }

    @Synchronized fun recordFrame(bitmap: Bitmap, elapsed: Long): File? {
        if (frozenForExport) return null
        val dir = directory ?: return null
        val frames = File(dir, "frames/original").apply { mkdirs() }
        val frameNumber = frameSequence.incrementAndGet()
        val file = File(frames, "frame_${frameNumber}_${elapsed}.jpg")
        val temporary = File(frames, "${file.name}.tmp")
        temporary.delete()
        val compressed = try {
            FileOutputStream(temporary).use {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, it)
            }
        } catch (t: Throwable) {
            temporary.delete()
            throw t
        }
        if (!compressed || !temporary.isFile || temporary.length() <= 0L ||
            !commitFrameTempFile(temporary, file)
        ) {
            temporary.delete()
            return null
        }
        // Housekeeping or event-log failures must not turn a successfully committed
        // frame into an uncounted partial failure.
        try { trimFrames(frames) } catch (_: Exception) {}
        try {
            event("frame_saved", mapOf(
                "file" to file.relativeTo(dir).path,
                "width" to bitmap.width,
                "height" to bitmap.height,
                "bytes" to file.length()
            ))
        } catch (_: Exception) {}
        return file
    }

    internal fun commitFrameTempFile(temporary: File, target: File): Boolean {
        if (!temporary.isFile || target.exists()) return false
        return temporary.renameTo(target)
    }

    private fun trimFrames(directory: File) {
        val frames = directory.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() }?.toMutableList() ?: return
        var totalBytes = frames.sumOf { it.length() }
        while (frames.size > MAX_FRAMES || totalBytes > MAX_FRAME_BYTES) {
            val oldest = frames.removeAt(0)
            totalBytes -= oldest.length()
            val stem = oldest.nameWithoutExtension
            oldest.delete()
            // Keep derived files paired with the source frame when old frames are trimmed.
            File(directory.parentFile, "minimap/$stem.jpg").delete()
            File(directory.parentFile, "bot_map/$stem.jpg").delete()
            File(directory.parentFile, "bot_map/$stem.json").delete()
        }
    }

    fun recordAnalysis(result: Map<String, Any?>) = event("minimap_analysis", result)

    private const val MAX_FRAMES = 120
    private const val MAX_FRAME_BYTES = 60L * 1024L * 1024L
    fun currentDirectory(): File? = directory

    /** Atomically stop accepting session events before report/manifest generation. */
    @Synchronized fun freezeForExport(): File? {
        frozenForExport = true
        return directory
    }

    fun utcNow(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
}
