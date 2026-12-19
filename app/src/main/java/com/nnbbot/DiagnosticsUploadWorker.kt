package com.nnbbot

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class DiagnosticsUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val file = inputData.getString(KEY_ARCHIVE)?.let(::File) ?: return@withContext Result.failure()
        if (!file.exists() || file.length() == 0L || !UploadConfigStore.isConfigured(applicationContext)) return@withContext Result.failure()
        try {
            if (GitHubUploader.upload(applicationContext, file)) {
                DiagnosticStore.event("diagnostic_upload_succeeded", mapOf("archive" to file.name))
                Result.success()
            } else {
                DiagnosticStore.event("diagnostic_upload_retry", mapOf("archive" to file.name))
                Result.retry()
            }
        } catch (t: Throwable) {
            DiagnosticStore.event("diagnostic_upload_exception", mapOf("error" to t.javaClass.simpleName))
            Result.retry()
        }
    }
    companion object { const val KEY_ARCHIVE = "archive_path" }
}
