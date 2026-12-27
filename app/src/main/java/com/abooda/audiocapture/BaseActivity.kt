package com.abooda.audiocapture

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle

/** Applies the chosen language and theme before any view is created. */
open class BaseActivity : Activity() {

    override fun attachBaseContext(newBase: Context) {
        val cfg = Configuration(newBase.resources.configuration)
        cfg.setLocale(Settings.locale(newBase))
        super.attachBaseContext(newBase.createConfigurationContext(cfg))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(Settings.themeRes())
        super.onCreate(savedInstanceState)
    }

    protected fun restartUi() {
        val i = intent
        finish()
        startActivity(i)
        overridePendingTransition(0, 0)
    }
}
