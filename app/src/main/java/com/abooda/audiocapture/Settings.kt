package com.abooda.audiocapture

import android.content.Context
import java.util.Locale

object Settings {
    const val SOURCE_MIC = 0
    const val SOURCE_INTERNAL = 1
    const val SOURCE_MIX = 2

    const val SAVE_APP = 0
    const val SAVE_MUSIC = 1
    const val SAVE_CUSTOM = 2

    const val THEME_DARK = 0
    const val THEME_LIGHT = 1
    const val THEME_AMOLED = 2
    const val THEME_WALLPAPER = 3

    private const val FILE = "recorder_settings"

    private fun p(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var source: Int
        get() = prefs()?.getInt("source", SOURCE_INTERNAL) ?: SOURCE_INTERNAL
        set(v) { prefs()?.edit()?.putInt("source", v)?.apply() }

    var gain: Int
        get() = prefs()?.getInt("gain", 100) ?: 100
        set(v) { prefs()?.edit()?.putInt("gain", v.coerceIn(50, 200))?.apply() }

    var overlaySize: Int
        get() = prefs()?.getInt("ov_size", 72) ?: 72
        set(v) { prefs()?.edit()?.putInt("ov_size", v.coerceIn(56, 96))?.apply() }

    var overlayOpacity: Int
        get() = prefs()?.getInt("ov_alpha", 100) ?: 100
        set(v) { prefs()?.edit()?.putInt("ov_alpha", v.coerceIn(30, 100))?.apply() }

    /** how much of the normal bubble the compact style keeps, in percent */
    var overlayCompactPct: Int
        get() = prefs()?.getInt("ov_compact_pct", 60) ?: 60
        set(v) { prefs()?.edit()?.putInt("ov_compact_pct", v.coerceIn(10, 100))?.apply() }

    var overlayTimer: Boolean
        get() = prefs()?.getBoolean("ov_timer", true) ?: true
        set(v) { prefs()?.edit()?.putBoolean("ov_timer", v)?.apply() }

    var overlayCompact: Boolean
        get() = prefs()?.getBoolean("ov_compact", false) ?: false
        set(v) { prefs()?.edit()?.putBoolean("ov_compact", v)?.apply() }

    var voice: Int
        get() = prefs()?.getInt("voice", 0) ?: 0
        set(v) { prefs()?.edit()?.putInt("voice", v)?.apply() }

    var saveMode: Int
        get() = prefs()?.getInt("save_mode", SAVE_APP) ?: SAVE_APP
        set(v) { prefs()?.edit()?.putInt("save_mode", v)?.apply() }

    var saveTree: String?
        get() = prefs()?.getString("save_tree", null)
        set(v) { prefs()?.edit()?.putString("save_tree", v)?.apply() }

    var overlayReason: String
        get() = prefs()?.getString("ov_reason", "") ?: ""
        set(v) { prefs()?.edit()?.putString("ov_reason", v)?.apply() }

    var overlayBuild: Int
        get() = prefs()?.getInt("ov_build", -1) ?: -1
        set(v) { prefs()?.edit()?.putInt("ov_build", v)?.apply() }

    var overlayPending: Boolean
        get() = prefs()?.getBoolean("ov_pending", false) ?: false
        set(v) { prefs()?.edit()?.putBoolean("ov_pending", v)?.apply() }

    var theme: Int
        get() = prefs()?.getInt("theme", THEME_DARK) ?: THEME_DARK
        set(v) { prefs()?.edit()?.putInt("theme", v)?.apply() }

    var language: String
        get() = prefs()?.getString("lang", "ar") ?: "ar"
        set(v) { prefs()?.edit()?.putString("lang", v)?.apply() }

    @Volatile private var app: Context? = null

    fun init(c: Context) { app = c.applicationContext }

    fun raw(c: Context): android.content.SharedPreferences =
        c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun prefs(): android.content.SharedPreferences? =
        app?.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun themeRes(): Int = when (theme) {
        THEME_LIGHT -> R.style.AppTheme_Light
        THEME_AMOLED -> R.style.AppTheme_Amoled
        THEME_WALLPAPER -> R.style.AppTheme_Wallpaper
        else -> R.style.AppTheme
    }

    fun locale(c: Context): Locale = runCatching {
        val lang = c.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("lang", "ar")
        if (lang == "en") Locale.ENGLISH else Locale("ar", "EG")
    }.getOrDefault(Locale("ar", "EG"))

    fun sourceLabelRes(): Int = when (source) {
        SOURCE_MIC -> R.string.source_mic
        SOURCE_MIX -> R.string.source_mix
        else -> R.string.source_internal
    }

    fun saveLabelRes(): Int = when (saveMode) {
        SAVE_MUSIC -> R.string.save_music
        SAVE_CUSTOM -> R.string.save_custom
        else -> R.string.save_app
    }

    fun themeLabelRes(): Int = when (theme) {
        THEME_LIGHT -> R.string.theme_light
        THEME_AMOLED -> R.string.theme_amoled
        THEME_WALLPAPER -> R.string.theme_wallpaper
        else -> R.string.theme_dark
    }

    fun voiceLabelRes(): Int = when (voice) {
        1 -> R.string.voice_child
        2 -> R.string.voice_woman
        3 -> R.string.voice_man
        4 -> R.string.voice_robot
        5 -> R.string.voice_old
        6 -> R.string.voice_monster
        else -> R.string.voice_none
    }
}
