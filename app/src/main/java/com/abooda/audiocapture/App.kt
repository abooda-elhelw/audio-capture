package com.abooda.audiocapture

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Crash.install(this)
        runCatching { Settings.init(this) }
        runCatching { Deletes.sweep(this) }
    }
}
