package com.abooda.audiocapture

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Crash.install(this)
        runCatching { Settings.init(this) }
        // a crash guard set by an older build must never block a newer one
        runCatching {
            val info = packageManager.getPackageInfo(packageName, 0)
            val code = if (android.os.Build.VERSION.SDK_INT >= 28) {
                info.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                info.versionCode
            }
            if (Settings.overlayBuild != code) {
                Settings.overlayBuild = code
                Settings.overlayPending = false
                Settings.overlayReason = ""
            }
        }
        runCatching { Deletes.sweep(this) }
    }
}
