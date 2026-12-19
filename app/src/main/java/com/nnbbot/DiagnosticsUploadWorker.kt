package com.nbbot

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class DiagnosticsUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val sessionDirectory = inputData.getString(KEY_SESSION_DIRECTORY)?.let(::File)
            ?: return@withContext Result.failure()
        if (!sessionDirectory.isDirectory || !UploadConfigStore.isConfigured(applicationContext)) {
            return@withContext Result.failure()
        }
        try {
            if (GitHubUploader.upload(applicationContext, sessionDirectory)) {
                DiagnosticStore.event("diagnostic_upload_succeeded", mapOf("session" to sessionDirectory.name))
                Result.success()
            } else {
                DiagnosticStore.event("diagnostic_upload_retry", mapOf("session" to sessionDirectory.name))
                Result.retry()
            }
        } catch (t: Throwable) {
            DiagnosticStore.event("diagnostic_upload_exception", mapOf(
                "session" to sessionDirectory.name,
                "error" to t.javaClass.simpleName
            ))
            Result.retry()
        }
    }

    companion object {
        const val KEY_SESSION_DIRECTORY = "session_directory"
    }
}
