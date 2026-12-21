package com.nbbot

import android.app.Application
import org.opencv.android.OpenCVLoader

class NnbApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DiagnosticStore.initialize(this)
        val loaded = try {
            OpenCVLoader.initLocal()
        } catch (t: Throwable) {
            DiagnosticStore.event("opencv_initialization_failed", mapOf("error" to t.javaClass.simpleName))
            false
        }
        DiagnosticStore.event("application_initialized", mapOf("opencv_loaded" to loaded))
        CaptureService.recoverInterruptedSession(this)
    }
}
