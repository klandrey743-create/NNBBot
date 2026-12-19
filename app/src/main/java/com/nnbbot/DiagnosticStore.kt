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
    @Volatile private var directory: File? = null
    private var startElapsed = 0L

    fun initialize(context: Context) { app = context.applicationContext; initialized = true }

    @Synchronized fun beginSession(width: Int, height: Int, model: String, sdk: Int) {
        val id = "session-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + "-" + (System.nanoTime() % 100000)
        directory = File(app.filesDir, "diagnostics/$id").apply { mkdirs() }
        startElapsed = SystemClock.elapsedRealtime()
        sequence.set(0)
        File(directory, "session_info.json").writeText(JSONObject()
            .put("session_id", id).put("started_at_utc", utcNow())
            .put("screen_width", width).put("screen_height", height)
            .put("device_model", model).put("android_sdk", sdk).toString(2))
        event("session_started")
    }

    @Synchronized fun event(type: String, data: Map<String, Any?> = emptyMap()) {
        if (!initialized) return
        val dir = directory ?: File(app.filesDir, "diagnostics/bootstrap").apply { mkdirs() }
        dir.mkdirs()
        val number = sequence.incrementAndGet()
        val json = JSONObject().put("schema_version", 1)
            .put("event_id", "evt-$number").put("sequence_no", number)
            .put("timestamp_utc", utcNow())
            .put("elapsed_ms", if (startElapsed == 0L) 0 else SystemClock.elapsedRealtime() - startElapsed)
            .put("module", "NNBBot").put("event_type", type).put("data", JSONObject(data))
        FileOutputStream(File(dir, "events.jsonl"), true).bufferedWriter().use { writer -> writer.append(json.toString()); writer.newLine() }
    }

    @Synchronized fun recordFrame(bitmap: Bitmap, elapsed: Long) {
        val dir = directory ?: return
        val frames = File(dir, "frames/original").apply { mkdirs() }
        val file = File(frames, "frame_${sequence.incrementAndGet()}_$elapsed.jpg")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        event("frame_saved", mapOf("file" to file.relativeTo(dir).path, "width" to bitmap.width, "height" to bitmap.height))
    }

    fun recordAnalysis(result: Map<String, Any?>) = event("minimap_analysis", result)
    fun currentDirectory(): File? = directory

    fun utcNow(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
}
