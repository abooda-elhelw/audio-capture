package com.abooda.audiocapture

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Settings.init(this)
        Trash.purge(this)
    }
}
