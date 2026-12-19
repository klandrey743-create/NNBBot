package com.nbbot

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object DiagnosticExporter {
    @Synchronized fun export(context: Context): File? {
        return try {
            val root = File(context.filesDir, "diagnostics")
            val session = DiagnosticStore.currentDirectory()
                ?: root.listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.lastModified() }
                ?: return null
            val sourceFiles = session.walkTopDown().filter { it.isFile && it.name !in setOf("manifest.json", "report.json") }.toList()
            val manifest = JSONArray()
            sourceFiles.forEach { file ->
                manifest.put(JSONObject().put("path", file.relativeTo(session).path)
                    .put("bytes", file.length()).put("sha256", sha256(file)))
            }
            val eventsFile = File(session, "events.jsonl")
            var eventCount = 0
            var summary: JSONObject? = null
            val eventTypes = JSONObject()
            if (eventsFile.exists()) {
                eventsFile.forEachLine { line ->
                    try {
                        val event = JSONObject(line)
                        eventCount++
                        val type = event.optString("event_type", "unknown")
                        eventTypes.put(type, eventTypes.optInt(type, 0) + 1)
                        if (type == "capture_session_summary") summary = event.optJSONObject("data")
                    } catch (_: Throwable) {
                        eventTypes.put("malformed_event_lines", eventTypes.optInt("malformed_event_lines", 0) + 1)
                    }
                }
            }
            val frameCount = session.resolve("frames/original").listFiles()
                ?.count { it.isFile && it.extension.equals("jpg", ignoreCase = true) } ?: 0
            val captureComplete = summary?.optBoolean("capture_complete", false) ?: false
            val warnings = JSONArray()
            if (frameCount == 0) warnings.put("No screen frames were saved.")
            if (summary == null) warnings.put("Capture summary is missing; the session may not have stopped cleanly.")
            if (summary != null && frameCount.toLong() < summary!!.optLong("frames_saved", 0L)) {
                warnings.put("Frame files on disk are fewer than the saved-frame counter.")
            }
            if (summary != null && !captureComplete) warnings.put("Capture session is marked incomplete.")
            File(session, "manifest.json").writeText(JSONObject().put("files", manifest).toString(2))
            File(session, "report.json").writeText(JSONObject()
                .put("session_directory", session.name)
                .put("created_at_utc", DiagnosticStore.utcNow())
                .put("source_file_count", sourceFiles.size)
                .put("event_count", eventCount)
                .put("event_types", eventTypes)
                .put("frame_count", frameCount)
                .put("capture_complete", captureComplete)
                .put("capture_summary", summary ?: JSONObject())
                .put("warnings", warnings)
                .put("archive_ready", true)
                .toString(2))
            val zip = File(root, "${session.name}.zip")
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zip))).use { out ->
                session.walkTopDown().filter { it.isFile }.forEach { file ->
                    out.putNextEntry(ZipEntry(file.relativeTo(session).path.replace(File.separatorChar, '/')))
                    FileInputStream(file).use { it.copyTo(out) }
                    out.closeEntry()
                }
            }
            if (zip.exists() && zip.length() > 0) {
                DiagnosticStore.event("diagnostic_archive_created", mapOf("archive" to zip.name, "bytes" to zip.length(), "sha256" to sha256(zip)))
                zip
            } else null
        } catch (t: Throwable) {
            DiagnosticStore.event("diagnostic_export_failed", mapOf("error" to t.javaClass.simpleName))
            null
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(8192)
            while (true) { val n = input.read(buffer); if (n <= 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
