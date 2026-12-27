package com.abooda.audiocapture

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.media.MediaPlayer
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.Window
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

class MainActivity : BaseActivity() {

    companion object {
        const val EXTRA_FROM_OVERLAY = "from_overlay"
        private const val RC_CAPTURE = 1001
        private const val RC_MIC = 2001
        private const val RC_NOTIF = 2002
    }

    private lateinit var adapter: RecordingsAdapter
    private lateinit var list: ListView
    private lateinit var emptyView: View
    private lateinit var hero: LinearLayout
    private lateinit var dot: View
    private lateinit var state: TextView
    private lateinit var timer: TextView
    private lateinit var wave: WaveformView
    private lateinit var cta: LinearLayout
    private lateinit var ctaText: TextView
    private lateinit var ctaIcon: ImageView
    private lateinit var count: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var wasRunning = false
    private var fromOverlay = false

    private val tick = object : Runnable {
        override fun run() {
            val running = Level.running
            timer.text = if (running) Fmt.hms(Level.elapsedMs) else getString(R.string.timer_zero)
            state.text = when {
                running && Level.paused -> getString(R.string.state_paused)
                running -> getString(R.string.state_recording, getString(Settings.sourceLabelRes()))
                else -> getString(R.string.state_idle)
            }
            dot.setBackgroundResource(if (running) R.drawable.bg_dot_rec else R.drawable.bg_dot_idle)
            hero.setBackgroundResource(if (running) R.drawable.bg_hero_rec else R.drawable.bg_hero)
            cta.setBackgroundResource(if (running) R.drawable.bg_cta else R.drawable.bg_cta_idle)
            ctaText.setText(if (running) R.string.cta_stop else R.string.cta_start)
            ctaText.setTextColor(if (running) Color.WHITE else Color.parseColor("#E7ECF3"))
            ctaIcon.setImageResource(if (running) R.drawable.ic_stop else R.drawable.ic_mic)
            wave.update(Level.snapshot(), running)
            if (wasRunning && !running) {
                wasRunning = false
                refresh()
            }
            if (running) wasRunning = true
            handler.postDelayed(this, 200)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        list = findViewById(R.id.list)
        val header = layoutInflater.inflate(R.layout.view_header, list, false)
        list.addHeaderView(header, null, false)

        hero = header.findViewById(R.id.hero)
        dot = header.findViewById(R.id.dot)
        state = header.findViewById(R.id.state)
        timer = header.findViewById(R.id.timer)
        wave = header.findViewById(R.id.wave)
        cta = header.findViewById(R.id.cta)
        ctaText = header.findViewById(R.id.cta_text)
        ctaIcon = header.findViewById(R.id.cta_icon)
        count = header.findViewById(R.id.count)
        emptyView = header.findViewById(R.id.empty)

        adapter = RecordingsAdapter(this)
        adapter.onEdit = { showEditSheet(it) }
        adapter.onDelete = { file -> deleteWithUndo(file) }
        list.adapter = adapter

        cta.setOnClickListener { onCta() }
        findViewById<View>(R.id.undo_action).setOnClickListener { undoDelete() }
        findViewById<View>(R.id.settings_btn).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), RC_MIC)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), RC_NOTIF)
        }

        fromOverlay = intent?.getBooleanExtra(EXTRA_FROM_OVERLAY, false) ?: false
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent?.getBooleanExtra(EXTRA_FROM_OVERLAY, false) == true) {
            fromOverlay = true
            if (!Level.running) askConsent()
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        adapter.stopPlayback()
        io.shutdown()
        super.onDestroy()
    }

    private fun refresh() {
        val files = Recordings.list(this)
        adapter.submit(files)
        count.text = when {
            files.isEmpty() -> ""
            files.size == 1 -> getString(R.string.count_one)
            else -> getString(R.string.count_many, files.size)
        }
        emptyView.visibility = if (files.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun onCta() {
        if (Level.running) {
            startService(Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_STOP))
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, getString(R.string.need_mic), Toast.LENGTH_LONG).show()
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), RC_MIC)
            return
        }
        if (Settings.source == Settings.SOURCE_MIC) {
            val intent = Intent(this, CaptureService::class.java).apply {
                action = CaptureService.ACTION_START
            }
            startForegroundService(intent)
            wasRunning = true
            return
        }
        askConsent()
    }

    private fun askConsent() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        runCatching { startActivityForResult(mpm.createScreenCaptureIntent(), RC_CAPTURE) }
            .onFailure { Toast.makeText(this, getString(R.string.consent_cancelled), Toast.LENGTH_SHORT).show() }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != RC_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            Toast.makeText(this, getString(R.string.consent_cancelled), Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(this, CaptureService::class.java).apply {
            action = CaptureService.ACTION_START
            putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
            putExtra(CaptureService.EXTRA_RESULT_DATA, data)
        }
        startForegroundService(intent)
        wasRunning = true
        if (fromOverlay) {
            fromOverlay = false
            runCatching { moveTaskToBack(true) }
        }
    }




    private fun showEditSheet(file: File) {
        val dlg = Dialog(this)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dlg.setContentView(R.layout.sheet_edit)
        dlg.setCanceledOnTouchOutside(true)
        dlg.show()

        val w = dlg.window ?: return
        w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        w.setGravity(Gravity.BOTTOM)
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        w.attributes = w.attributes.apply { dimAmount = 0.62f }

        val nameField = dlg.findViewById<EditText>(R.id.name_field)
        val trim = dlg.findViewById<TrimBar>(R.id.trim)
        val from = dlg.findViewById<TextView>(R.id.trim_from)
        val to = dlg.findViewById<TextView>(R.id.trim_to)
        val length = dlg.findViewById<TextView>(R.id.trim_length)
        val status = dlg.findViewById<TextView>(R.id.status)

        val duration = Recordings.durationMs(file)
        nameField.setText(Recordings.displayName(file))
        trim.setDuration(duration)

        fun labels() {
            from.text = getString(R.string.trim_from, Fmt.ms(trim.start()))
            to.text = getString(R.string.trim_to, "", Fmt.ms(trim.end()))
            length.text = getString(R.string.trim_length, Fmt.ms(duration))
        }
        trim.onChanged = { labels() }
        labels()

        var pendingVoice = Settings.voice
        val voiceValue = dlg.findViewById<TextView>(R.id.voice_value)
        voiceValue.setText(Settings.voiceLabelRes())
        dlg.findViewById<View>(R.id.voice_row).setOnClickListener {
            chooseVoice(dlg, file, pendingVoice) { picked ->
                pendingVoice = picked
                voiceValue.setText(
                    when (picked) {
                        1 -> R.string.voice_child
                        2 -> R.string.voice_woman
                        3 -> R.string.voice_man
                        4 -> R.string.voice_robot
                        5 -> R.string.voice_old
                        6 -> R.string.voice_monster
                        else -> R.string.voice_none
                    }
                )
            }
        }
        dlg.findViewById<View>(R.id.delete_row).setOnClickListener {
            if (Level.running) {
                Toast.makeText(this, getString(R.string.stop_first), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val pending = Deletes.mark(file)
            if (pending == null) {
                Toast.makeText(this, getString(R.string.delete_failed), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            Export.deleteCopies(this, file.name)
            if (!Deletes.commit(pending)) {
                Toast.makeText(this, getString(R.string.delete_failed), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            Toast.makeText(this, getString(R.string.deleted), Toast.LENGTH_SHORT).show()
            dlg.dismiss()
            refresh()
        }
        dlg.findViewById<View>(R.id.cancel).setOnClickListener { dlg.dismiss() }
        dlg.findViewById<View>(R.id.save).setOnClickListener {
            if (Level.running) {
                Toast.makeText(this, getString(R.string.stop_first), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val newName = Recordings.sanitize(nameField.text.toString())
            val start = trim.start()
            val end = trim.end()
            val full = trim.isFullRange()
            val voiceToApply = pendingVoice
            status.visibility = View.VISIBLE
            status.setText(if (full) R.string.saving else R.string.trimming)
            io.execute {
                val ok = runCatching {
                    val dir = Recordings.dir(this)
                    val target = Recordings.uniqueFor(this, newName, file)
                    var working = file
                    if (!full) {
                        val tmp = File(dir, "trim-tmp.mp3")
                        if (tmp.exists()) tmp.delete()
                        val trimmed = Mp3Trimmer.trim(file, tmp, start, end)
                        if (trimmed && tmp.length() > 0) {
                            working = tmp
                        } else {
                            tmp.delete()
                            return@runCatching false
                        }
                    }
                    if (voiceToApply != VoiceFx.NONE) {
                        val voiced = File(dir, "voice-tmp.mp3")
                        if (voiced.exists()) voiced.delete()
                        val done = VoiceFx.apply(working, voiced, voiceToApply)
                        if (!done || voiced.length() <= 0L) {
                            voiced.delete()
                            if (working != file) working.delete()
                            return@runCatching false
                        }
                        if (working != file) working.delete()
                        working = voiced
                    }
                    if (working == file && target.absolutePath == file.absolutePath) true
                    else {
                        val moved = working.renameTo(target)
                        if (moved && working != file) file.delete()
                        moved
                    }
                }.getOrDefault(false)
                runOnUiThread {
                    if (ok) {
                        dlg.dismiss()
                        refresh()
                    } else {
                        status.setText(R.string.trim_failed)
                    }
                }
            }
        }
    }

    private var previewPlayer: MediaPlayer? = null
    private var undoPending: File? = null

    private val hideUndo = Runnable {
        runCatching { findViewById<View>(R.id.undo_bar).visibility = View.GONE }
        undoPending?.let {
            if (!Deletes.commit(it)) {
                Toast.makeText(this, getString(R.string.delete_failed), Toast.LENGTH_SHORT).show()
            }
        }
        undoPending = null
    }

    /** Deletes the recording at once; the undo strip is the only grace period. */
    private fun deleteWithUndo(file: File) {
        if (Level.running) {
            Toast.makeText(this, getString(R.string.stop_first), Toast.LENGTH_SHORT).show()
            return
        }
        adapter.stopPlayback()
        undoPending?.let { Deletes.commit(it) }
        val pending = Deletes.mark(file)
        if (pending == null) {
            Toast.makeText(this, getString(R.string.delete_failed), Toast.LENGTH_SHORT).show()
            return
        }
        if (!Export.deleteCopies(this, file.name)) {
            Toast.makeText(this, getString(R.string.delete_partial), Toast.LENGTH_SHORT).show()
        }
        undoPending = pending
        refresh()
        findViewById<View>(R.id.undo_bar).visibility = View.VISIBLE
        handler.removeCallbacks(hideUndo)
        handler.postDelayed(hideUndo, 6000)
    }

    private fun undoDelete() {
        val pending = undoPending ?: return
        Deletes.restore(pending)
        undoPending = null
        handler.removeCallbacks(hideUndo)
        findViewById<View>(R.id.undo_bar).visibility = View.GONE
        refresh()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun colorAttr(id: Int): Int {
        val tv = android.util.TypedValue()
        theme.resolveAttribute(id, tv, true)
        return tv.data
    }

    /** Pick one of the six voices, with a preview of how the file will sound. */
    private fun chooseVoice(parent: Dialog, file: File, current: Int, onPick: (Int) -> Unit) {
        val dlg = Dialog(this)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_sheet)
            setPadding(dp(20), dp(10), dp(20), dp(22))
        }
        root.addView(View(this).apply { setBackgroundColor(colorAttr(R.attr.cBorder)) },
            LinearLayout.LayoutParams(dp(44), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(14)
            })
        root.addView(TextView(this).apply {
            setText(R.string.voice)
            setTextColor(colorAttr(R.attr.cText))
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })

        val names = listOf(
            R.string.voice_none, R.string.voice_child, R.string.voice_woman, R.string.voice_man,
            R.string.voice_robot, R.string.voice_old, R.string.voice_monster
        )
        var selected = current
        val rowViews = ArrayList<View>()

        fun paint() {
            rowViews.forEachIndexed { index, v ->
                v.setBackgroundResource(if (index == selected) R.drawable.bg_opt_on else R.drawable.bg_opt)
                val radio = (v as LinearLayout).getChildAt(0)
                radio.setBackgroundResource(if (index == selected) R.drawable.bg_radio_on else R.drawable.bg_radio)
            }
        }

        names.forEachIndexed { index, res ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                isClickable = true
            }
            row.addView(View(this), LinearLayout.LayoutParams(dp(20), dp(20)))
            row.addView(TextView(this).apply {
                setText(res)
                setTextColor(colorAttr(R.attr.cText))
                textSize = 13.5f
                setPadding(dp(12), 0, 0, 0)
            })
            row.setOnClickListener {
                selected = index
                paint()
                onPick(index)
            }
            rowViews.add(row)
            root.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) })
        }
        paint()

        val preview = TextView(this).apply {
            setText(R.string.voice_preview)
            setTextColor(colorAttr(R.attr.cText))
            textSize = 13.5f
            gravity = Gravity.CENTER
            background = getDrawable(R.drawable.bg_cta_idle)
            setOnClickListener {
                runCatching { previewPlayer?.stop(); previewPlayer?.release() }
                previewPlayer = null
                if (selected == VoiceFx.NONE) return@setOnClickListener
                val tmp = File(Recordings.dir(this@MainActivity), "voice-preview.mp3")
                if (tmp.exists()) tmp.delete()
                text = getString(R.string.voice_processing)
                io.execute {
                    val ok = VoiceFx.apply(file, tmp, selected)
                    runOnUiThread {
                        text = getString(R.string.voice_preview)
                        if (ok && tmp.length() > 0) {
                            runCatching {
                                val mp = MediaPlayer()
                                mp.setDataSource(tmp.absolutePath)
                                mp.prepare()
                                mp.start()
                                previewPlayer = mp
                            }
                        }
                    }
                }
            }
        }
        root.addView(preview, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(46)
        ).apply { topMargin = dp(16) })

        val note = TextView(this).apply {
            setText(R.string.voice_note)
            setTextColor(colorAttr(R.attr.cFaint))
            textSize = 11f
            setPadding(0, dp(10), 0, 0)
        }
        root.addView(note)

        val done = TextView(this).apply {
            setText(R.string.save)
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            background = getDrawable(R.drawable.bg_cta)
            setOnClickListener { dlg.dismiss() }
        }
        root.addView(done, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
        ).apply { topMargin = dp(14) })

        dlg.setContentView(root)
        dlg.show()
        dlg.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.attributes = w.attributes.apply { dimAmount = 0.62f }
        }
    }
}
