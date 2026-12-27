package com.abooda.audiocapture

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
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

class MainActivity : Activity() {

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
    private lateinit var overlaySwitch: View
    private lateinit var bannerSub: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var wasRunning = false
    private var fromOverlay = false

    private val tick = object : Runnable {
        override fun run() {
            val running = Level.running
            timer.text = if (running) Fmt.hms(Level.elapsedMs) else getString(R.string.timer_zero)
            state.text = getString(if (running) R.string.state_recording else R.string.state_idle)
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
        overlaySwitch = header.findViewById(R.id.overlay_switch)
        bannerSub = header.findViewById(R.id.banner_sub)

        adapter = RecordingsAdapter(this)
        adapter.onEdit = { showEditSheet(it) }
        list.adapter = adapter

        cta.setOnClickListener { onCta() }
        overlaySwitch.setOnClickListener { onOverlayToggle() }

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
        updateOverlaySwitch()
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

    private fun onOverlayToggle() {
        if (!Settings.canDrawOverlays(this)) {
            showOverlayExplanation()
            return
        }
        if (OverlayService.active) {
            stopService(Intent(this, OverlayService::class.java))
        } else {
            startForegroundService(Intent(this, OverlayService::class.java))
        }
        handler.postDelayed({ updateOverlaySwitch() }, 400)
    }

    private fun updateOverlaySwitch() {
        val granted = Settings.canDrawOverlays(this)
        val on = granted && OverlayService.active
        overlaySwitch.setBackgroundResource(if (on) R.drawable.bg_switch_on else R.drawable.bg_switch_off)
        bannerSub.setText(if (on) R.string.overlay_granted else R.string.overlay_sub)
    }

    private fun showOverlayExplanation() {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(getString(R.string.overlay_explain_title))
            .setMessage(getString(R.string.overlay_explain))
            .setPositiveButton(getString(R.string.overlay_allow)) { _, _ ->
                val i = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                runCatching { startActivity(i) }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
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
            status.visibility = View.VISIBLE
            status.setText(if (full) R.string.saving else R.string.trimming)
            io.execute {
                val ok = runCatching {
                    val dir = Recordings.dir(this)
                    val target = Recordings.uniqueFor(this, newName, file)
                    if (full) {
                        target.absolutePath == file.absolutePath || file.renameTo(target)
                    } else {
                        val tmp = File(dir, "trim-tmp.mp3")
                        if (tmp.exists()) tmp.delete()
                        val trimmed = Mp3Trimmer.trim(file, tmp, start, end)
                        if (trimmed && tmp.length() > 0) {
                            file.delete()
                            tmp.renameTo(target)
                        } else {
                            tmp.delete()
                            false
                        }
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
}
