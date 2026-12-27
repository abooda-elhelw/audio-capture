package com.abooda.audiocapture

import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** Everything he can tune, grouped the way the design shows it. */
class SettingsActivity : BaseActivity() {

    companion object {
        private const val RC_FOLDER = 7101
        const val SHARE_URL = "https://github.com/abooda-elhelw/audio-capture/releases/latest"
    }

    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        content = findViewById(R.id.content)
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        build()
    }

    override fun onResume() {
        super.onResume()
        if (::content.isInitialized) build()
    }

    private fun build() {
        content.removeAllViews()

        section(R.string.sect_record)
        group(
            row(R.drawable.ic_settings_mic, R.string.source, getString(Settings.sourceLabelRes())) { sourceDialog() },
            row(R.drawable.ic_wave, R.string.gain, "${Settings.gain}%") { gainDialog() },
            row(R.drawable.ic_voice, R.string.voice, getString(Settings.voiceLabelRes())) { voiceDialog() }
        )

        section(R.string.sect_overlay)
        if (!OverlayService.active && Settings.overlayPending) {
            group(
                row(R.drawable.ic_help, R.string.overlay_failed, null) {
                    Settings.overlayPending = false
                    toggleOverlay(true)
                }
            )
        }
        val overlayRows = mutableListOf<View>(
            switchRow(
                R.drawable.ic_settings_mic,
                R.string.overlay_title,
                R.string.overlay_sub,
                OverlayService.active && canDrawOverlay()
            ) { on -> toggleOverlay(on) },
            row(R.drawable.ic_size, R.string.overlay_size, "${Settings.overlaySize}") { sizeDialog() },
            row(R.drawable.ic_opacity, R.string.overlay_opacity, "${Settings.overlayOpacity}%") { opacityDialog() },
            switchRow(R.drawable.ic_timer, R.string.overlay_timer, R.string.overlay_timer_sub, Settings.overlayTimer) {
                Settings.overlayTimer = it
                restartOverlayIfRunning()
            },
            switchRow(R.drawable.ic_size, R.string.overlay_compact, R.string.overlay_compact_sub, Settings.overlayCompact) {
                Settings.overlayCompact = it
                restartOverlayIfRunning()
                content.postDelayed({ build() }, 150)
            }
        )
        // the shrink percentage only exists while the compact style is on
        if (Settings.overlayCompact) {
            overlayRows.add(
                row(R.drawable.ic_size, R.string.overlay_compact_pct, "${Settings.overlayCompactPct}%") {
                    compactPctDialog()
                }
            )
        }
        group(*overlayRows.toTypedArray())

        if (!OverlayService.active && Settings.overlayReason.isNotEmpty()) {
            content.addView(TextView(this).apply {
                text = getString(R.string.overlay_state, Settings.overlayReason)
                setTextColor(Color.parseColor("#EF4444"))
                textSize = 12.5f
                setPadding(dp(26), 0, dp(26), dp(12))
            })
        }

        section(R.string.sect_files)
        group(
            row(R.drawable.ic_folder, R.string.save_location, getString(Settings.saveLabelRes())) { saveDialog() }
        )

        section(R.string.sect_look)
        group(
            row(R.drawable.ic_theme, R.string.theme, getString(Settings.themeLabelRes())) { themeDialog() },
            row(R.drawable.ic_globe, R.string.language, if (Settings.language == "en") "English" else "العربية") { languageDialog() }
        )

        section(R.string.sect_about)
        group(
            row(R.drawable.ic_help, R.string.help, null) { openText(TextActivity.KIND_HELP) },
            row(R.drawable.ic_shield, R.string.privacy, null) { openText(TextActivity.KIND_PRIVACY) },
            row(R.drawable.ic_share, R.string.share, null) { shareApp() }
        )

        val version = TextView(this).apply {
            text = getString(R.string.version, packageManager.let {
                runCatching { it.getPackageInfo(packageName, 0).versionName }.getOrDefault("1.2")
            })
            setTextColor(getColorAttr(R.attr.cFaint))
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(8))
        }
        content.addView(version)
    }

    // ---- building blocks ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun getColorAttr(id: Int): Int {
        val tv = android.util.TypedValue()
        theme.resolveAttribute(id, tv, true)
        return tv.data
    }

    private fun section(titleRes: Int) {
        val tv = TextView(this).apply {
            setText(titleRes)
            setTextColor(getColorAttr(R.attr.cFaint))
            textSize = 12f
            setPadding(dp(22), dp(16), dp(22), dp(8))
        }
        content.addView(tv)
    }

    private fun group(vararg rows: View) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_group)
        }
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(16), 0, dp(16), dp(8)) }
        rows.forEachIndexed { i, r ->
            card.addView(r)
            if (i < rows.size - 1) {
                card.addView(View(this).apply {
                    setBackgroundColor(getColorAttr(R.attr.cBorder))
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
                    marginStart = dp(58)
                })
            }
        }
        content.addView(card, lp)
    }

    private fun row(icon: Int, title: Int, value: String?, onClick: () -> Unit): View {
        val v = LayoutInflater.from(this).inflate(R.layout.row_setting, content, false)
        v.setBackgroundColor(Color.TRANSPARENT)
        v.findViewById<ImageView>(R.id.icon).setImageResource(icon)
        v.findViewById<TextView>(R.id.title).setText(title)
        val valueView = v.findViewById<TextView>(R.id.value)
        if (value == null) valueView.visibility = View.GONE else valueView.text = value
        v.findViewById<View>(R.id.sub).visibility = View.GONE
        v.setOnClickListener { onClick() }
        return v
    }

    private fun switchRow(icon: Int, title: Int, sub: Int, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val v = LayoutInflater.from(this).inflate(R.layout.row_switch, content, false)
        v.setBackgroundColor(Color.TRANSPARENT)
        v.findViewById<ImageView>(R.id.icon).setImageResource(icon)
        v.findViewById<TextView>(R.id.title).setText(title)
        v.findViewById<TextView>(R.id.sub).setText(sub)
        val sw = v.findViewById<View>(R.id.switch_view)
        sw.setBackgroundResource(if (checked) R.drawable.bg_switch_on else R.drawable.bg_switch_off)
        v.setOnClickListener {
            val next = !(sw.tag as? Boolean ?: checked)
            sw.tag = next
            sw.setBackgroundResource(if (next) R.drawable.bg_switch_on else R.drawable.bg_switch_off)
            onChange(next)
        }
        sw.tag = checked
        return v
    }

    // ---- sheets ----

    private fun sheet(titleRes: Int, buildBody: (LinearLayout, () -> Unit) -> Unit): Dialog {
        val dlg = Dialog(this)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_sheet)
            setPadding(dp(20), dp(10), dp(20), dp(22))
        }
        root.addView(View(this).apply { setBackgroundColor(getColorAttr(R.attr.cBorder)) },
            LinearLayout.LayoutParams(dp(44), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(14)
            })
        root.addView(TextView(this).apply {
            setText(titleRes)
            setTextColor(getColorAttr(R.attr.cText))
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        buildBody(root) { dlg.dismiss() }
        val cancel = TextView(this).apply {
            setText(R.string.cancel)
            setTextColor(getColorAttr(R.attr.cText))
            textSize = 14f
            gravity = Gravity.CENTER
            background = getDrawable(R.drawable.bg_cta_idle)
            setOnClickListener { dlg.dismiss() }
        }
        root.addView(cancel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
        ).apply { topMargin = dp(18) })
        dlg.setContentView(root)
        dlg.show()
        dlg.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.attributes = w.attributes.apply { dimAmount = 0.62f }
        }
        return dlg
    }

    private fun option(root: LinearLayout, titleRes: Int, subRes: Int?, on: Boolean, onClick: () -> Unit): View {
        val v = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = getDrawable(if (on) R.drawable.bg_opt_on else R.drawable.bg_opt)
            setPadding(dp(14), dp(13), dp(14), dp(13))
            isClickable = true
            setOnClickListener { onClick() }
        }
        val radio = View(this).apply {
            background = getDrawable(if (on) R.drawable.bg_radio_on else R.drawable.bg_radio)
        }
        v.addView(radio, LinearLayout.LayoutParams(dp(20), dp(20)))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        texts.addView(TextView(this).apply {
            setText(titleRes)
            setTextColor(getColorAttr(R.attr.cText))
            textSize = 13.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        if (subRes != null) {
            texts.addView(TextView(this).apply {
                setText(subRes)
                setTextColor(getColorAttr(R.attr.cDim))
                textSize = 11f
                setPadding(0, dp(2), 0, 0)
            })
        }
        v.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(v, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        return v
    }

    private fun slider(root: LinearLayout, value: Int, min: Int, max: Int, label: (Int) -> String, onChange: (Int) -> Unit) {
        val labelView = TextView(this).apply {
            text = label(value)
            setTextColor(getColorAttr(R.attr.cDim))
            textSize = 12f
            setPadding(0, dp(14), 0, dp(2))
        }
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = value - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    labelView.text = label(p + min)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    onChange(sb!!.progress + min)
                }
            })
        }
        root.addView(labelView)
        root.addView(bar)
    }

    // ---- dialogs ----

    private fun sourceDialog() {
        sheet(R.string.source) { root, close ->
            option(root, R.string.source_mic, R.string.source_mic_sub, Settings.source == Settings.SOURCE_MIC) {
                Settings.source = Settings.SOURCE_MIC
                close(); build()
            }
            option(root, R.string.source_internal, R.string.source_internal_sub, Settings.source == Settings.SOURCE_INTERNAL) {
                Settings.source = Settings.SOURCE_INTERNAL
                close(); build()
            }
            option(root, R.string.source_mix, R.string.source_mix_sub, Settings.source == Settings.SOURCE_MIX) {
                Settings.source = Settings.SOURCE_MIX
                close(); build()
            }
        }
    }

    private fun gainDialog() {
        sheet(R.string.gain) { root, _ ->
            slider(root, Settings.gain, 50, 200, { "$it%" }) { Settings.gain = it }
            val note = TextView(this).apply {
                setText(R.string.gain_note)
                setTextColor(getColorAttr(R.attr.cFaint))
                textSize = 11f
                setPadding(0, dp(10), 0, 0)
            }
            root.addView(note)
        }
    }

    private fun sizeDialog() {
        sheet(R.string.overlay_size) { root, _ ->
            slider(root, Settings.overlaySize, 56, 96, { "$it" }) {
                Settings.overlaySize = it
                restartOverlayIfRunning()
            }
        }
    }

    private fun compactPctDialog() {
        sheet(R.string.overlay_compact_pct) { root, _ ->
            slider(root, Settings.overlayCompactPct, 10, 100, { "$it%" }) {
                Settings.overlayCompactPct = it
            }
        }
    }

    private fun opacityDialog() {
        sheet(R.string.overlay_opacity) { root, _ ->
            slider(root, Settings.overlayOpacity, 30, 100, { "$it%" }) {
                Settings.overlayOpacity = it
                restartOverlayIfRunning()
            }
        }
    }

    private fun voiceDialog() {
        sheet(R.string.voice) { root, close ->
            val items = listOf(
                R.string.voice_none, R.string.voice_child, R.string.voice_woman,
                R.string.voice_man, R.string.voice_robot, R.string.voice_old, R.string.voice_monster
            )
            items.forEachIndexed { index, res ->
                option(root, res, null, Settings.voice == index) {
                    Settings.voice = index
                    close(); build()
                }
            }
            val note = TextView(this).apply {
                setText(R.string.voice_note)
                setTextColor(getColorAttr(R.attr.cFaint))
                textSize = 11f
                setPadding(0, dp(12), 0, 0)
            }
            root.addView(note)
        }
    }

    private fun saveDialog() {
        sheet(R.string.save_location) { root, close ->
            option(root, R.string.save_app, R.string.save_app_sub, Settings.saveMode == Settings.SAVE_APP) {
                Settings.saveMode = Settings.SAVE_APP
                close(); build()
            }
            option(root, R.string.save_music, R.string.save_music_sub, Settings.saveMode == Settings.SAVE_MUSIC) {
                Settings.saveMode = Settings.SAVE_MUSIC
                close(); build()
            }
            option(root, R.string.save_custom, R.string.save_custom_sub, Settings.saveMode == Settings.SAVE_CUSTOM) {
                pickFolder()
            }
            val note = TextView(this).apply {
                setText(R.string.save_note)
                setTextColor(getColorAttr(R.attr.cFaint))
                textSize = 11f
                setPadding(0, dp(12), 0, 0)
            }
            root.addView(note)
        }
    }

    private fun pickFolder() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
        runCatching { startActivityForResult(i, RC_FOLDER) }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == RC_FOLDER && resultCode == RESULT_OK) {
            val uri: Uri? = data?.data
            if (uri != null) {
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }
                Settings.saveTree = uri.toString()
                Settings.saveMode = Settings.SAVE_CUSTOM
                build()
            }
        }
    }

    private fun themeDialog() {
        sheet(R.string.theme) { root, close ->
            listOf(
                R.string.theme_dark to Settings.THEME_DARK,
                R.string.theme_light to Settings.THEME_LIGHT,
                R.string.theme_amoled to Settings.THEME_AMOLED,
                R.string.theme_wallpaper to Settings.THEME_WALLPAPER
            ).forEach { (res, value) ->
                option(root, res, null, Settings.theme == value) {
                    Settings.theme = value
                    restartApp()
                }
            }
        }
    }

    private fun languageDialog() {
        sheet(R.string.language) { root, close ->
            option(root, R.string.arabic, null, Settings.language == "ar") {
                Settings.language = "ar"
                restartApp()
            }
            option(root, R.string.english, null, Settings.language == "en") {
                Settings.language = "en"
                restartApp()
            }
        }
    }

    private fun shareApp() {
        val text = getString(R.string.share_text, SHARE_URL)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        runCatching { startActivity(Intent.createChooser(i, getString(R.string.share_pick))) }
    }

    private fun openText(kind: Int) {
        startActivity(Intent(this, TextActivity::class.java).putExtra(TextActivity.EXTRA_KIND, kind))
    }

    private fun canDrawOverlay(): Boolean = android.provider.Settings.canDrawOverlays(this)

    private fun toggleOverlay(on: Boolean) {
        if (on) {
            if (!canDrawOverlay()) {
                Settings.overlayPending = false
                Settings.overlayReason = getString(R.string.overlay_reason_permission)
                explainOverlay()
                content.postDelayed({ build() }, 250)
                return
            }
            Settings.overlayPending = true
            val started = runCatching {
                startService(Intent(this, OverlayService::class.java))
            }.isSuccess
            if (!started) {
                Settings.overlayPending = false
                Settings.overlayReason = getString(R.string.overlay_denied)
                android.widget.Toast.makeText(
                    this, getString(R.string.overlay_denied), android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        } else {
            Settings.overlayPending = false
            runCatching { stopService(Intent(this, OverlayService::class.java)) }
        }
        content.postDelayed({ build() }, 1500)
    }

    private fun explainOverlay() {
        android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(getString(R.string.overlay_explain_title))
            .setMessage(getString(R.string.overlay_explain))
            .setPositiveButton(getString(R.string.overlay_allow)) { _, _ ->
                runCatching {
                    startActivity(
                        Intent(
                            android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    /**
     * Overlay settings apply live: the running service listens for preference
     * changes. Nothing is restarted, and a plain startService is used so a
     * non-foreground service is never started with startForegroundService.
     */
    private fun restartOverlayIfRunning() {
        if (OverlayService.active || !Settings.overlayPending) return
        if (canDrawOverlay()) {
            runCatching { startService(Intent(this, OverlayService::class.java)) }
        }
    }

    private fun restartApp() {
        val i = Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        )
        startActivity(i)
        finishAffinity()
    }
}
