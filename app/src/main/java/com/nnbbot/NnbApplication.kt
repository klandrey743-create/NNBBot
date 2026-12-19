package com.nbbbot

import android.app.Application
import org.opencv.android.OpenCVLoader

class NnbApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DiagnosticStore.initialize(this)
        val loaded = OpenCVLoader.initLocal()
        DiagnosticStore.event("application_initialized", mapOf("opencv_loaded" to loaded))
    }
}
