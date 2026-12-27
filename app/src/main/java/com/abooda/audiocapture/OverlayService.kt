package com.abooda.audiocapture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import kotlin.math.abs

/** The floating record button that stays on top of other apps. */
class OverlayService : Service() {

    companion object {
        private const val CHANNEL_ID = "overlay"
        private const val NOTIF_ID = 42
        private const val COMPACT_DP = 48

        @Volatile var active = false
            private set
    }

    private lateinit var wm: WindowManager
    private var root: View? = null
    private var timer: TextView? = null
    private var bubble: View? = null
    private var icon: ImageView? = null
    private var params: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())

    private var lastCompact = false

    private val tick = object : Runnable {
        override fun run() {
            val recording = Level.running
            val compact = recording && Settings.overlayCompact
            val showTimer = recording && Settings.overlayTimer && !compact
            timer?.visibility = if (showTimer) View.VISIBLE else View.GONE
            if (showTimer) timer?.text = Fmt.ms(Level.elapsedMs)
            bubble?.setBackgroundResource(
                if (recording) R.drawable.bg_bubble else R.drawable.bg_bubble_idle
            )
            icon?.setImageResource(
                if (recording) R.drawable.ic_mark_mic_white else R.drawable.ic_mark_mic
            )
            if (compact != lastCompact) {
                lastCompact = compact
                resize(if (compact) COMPACT_DP else Settings.overlaySize)
            }
            handler.postDelayed(this, 500)
        }
    }

    private fun resize(sizeDp: Int) {
        val v = bubble ?: return
        val p = params ?: return
        val px = (sizeDp * resources.displayMetrics.density).toInt()
        v.layoutParams = FrameLayout.LayoutParams(px, px)
        val iconView = icon
        if (iconView != null) {
            val iconPx = (px * 0.45f).toInt()
            iconView.layoutParams = FrameLayout.LayoutParams(iconPx, iconPx)
        }
        runCatching { wm.updateViewLayout(root, p) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!android.provider.Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        wm = getSystemService(WindowManager::class.java)
        runCatching { startInForeground() }.onFailure { stopSelf(); return }
        val added = runCatching { addBubble() }.isSuccess
        if (!added) {
            stopSelf()
            return
        }
        active = true
        handler.post(tick)
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.overlay_title), NotificationManager.IMPORTANCE_MIN)
                    .apply { setShowBadge(false) }
            )
        }
        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.overlay_granted))
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            }.onFailure { startForeground(NOTIF_ID, notification) }
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun addBubble() {
        val v = LayoutInflater.from(this).inflate(R.layout.view_overlay, null)
        timer = v.findViewById(R.id.timer)
        bubble = v.findViewById(R.id.bubble)
        icon = v.findViewById(R.id.bubble_icon)

        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val sizePx = (Settings.overlaySize * resources.displayMetrics.density).toInt()
        v.layoutParams = FrameLayout.LayoutParams(sizePx, sizePx)
        v.alpha = Settings.overlayOpacity / 100f
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.START
        p.x = 24
        p.y = resources.displayMetrics.heightPixels / 3
        params = p
        root = v
        wm.addView(v, p)

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        bubble?.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = p.x
                    startY = p.y
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > 12f || abs(dy) > 12f) moved = true
                    if (moved) {
                        p.x = startX + dx.toInt()
                        p.y = startY + dy.toInt()
                        runCatching { wm.updateViewLayout(v, p) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) toggleRecording()
                }
            }
            true
        }
    }

    private fun toggleRecording() {
        if (Level.running) {
            startService(
                Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_STOP)
            )
        } else {
            val i = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_FROM_OVERLAY, true)
            runCatching { startActivity(i) }
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        root?.let { runCatching { wm.removeView(it) } }
        root = null
        active = false
        super.onDestroy()
    }
}
