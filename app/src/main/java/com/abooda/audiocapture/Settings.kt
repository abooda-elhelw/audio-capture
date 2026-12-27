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
        get() = p(ctx).getInt("source", SOURCE_INTERNAL)
        set(v) = p(ctx).edit().putInt("source", v).apply()

    var gain: Int
        get() = p(ctx).getInt("gain", 100)
        set(v) = p(ctx).edit().putInt("gain", v.coerceIn(50, 200)).apply()

    var overlaySize: Int
        get() = p(ctx).getInt("ov_size", 64)
        set(v) = p(ctx).edit().putInt("ov_size", v.coerceIn(48, 88)).apply()

    var overlayOpacity: Int
        get() = p(ctx).getInt("ov_alpha", 100)
        set(v) = p(ctx).edit().putInt("ov_alpha", v.coerceIn(30, 100)).apply()

    var overlayTimer: Boolean
        get() = p(ctx).getBoolean("ov_timer", true)
        set(v) = p(ctx).edit().putBoolean("ov_timer", v).apply()

    var overlayCompact: Boolean
        get() = p(ctx).getBoolean("ov_compact", false)
        set(v) = p(ctx).edit().putBoolean("ov_compact", v).apply()

    var voice: Int
        get() = p(ctx).getInt("voice", 0)
        set(v) = p(ctx).edit().putInt("voice", v).apply()

    var saveMode: Int
        get() = p(ctx).getInt("save_mode", SAVE_APP)
        set(v) = p(ctx).edit().putInt("save_mode", v).apply()

    var saveTree: String?
        get() = p(ctx).getString("save_tree", null)
        set(v) = p(ctx).edit().putString("save_tree", v).apply()

    var theme: Int
        get() = p(ctx).getInt("theme", THEME_DARK)
        set(v) = p(ctx).edit().putInt("theme", v).apply()

    var language: String
        get() = p(ctx).getString("lang", "ar") ?: "ar"
        set(v) = p(ctx).edit().putString("lang", v).apply()

    private lateinit var ctx: Context
    fun init(c: Context) { ctx = c.applicationContext }

    fun themeRes(): Int = when (theme) {
        THEME_LIGHT -> R.style.AppTheme_Light
        THEME_AMOLED -> R.style.AppTheme_Amoled
        THEME_WALLPAPER -> R.style.AppTheme_Wallpaper
        else -> R.style.AppTheme
    }

    fun locale(c: Context): Locale =
        if (p(c).getString("lang", "ar") == "en") Locale.ENGLISH else Locale("ar", "EG")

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
