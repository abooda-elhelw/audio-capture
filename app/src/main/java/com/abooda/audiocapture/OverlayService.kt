package com.abooda.audiocapture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * The floating record button. Tapping it opens a small choice next to it:
 * start when idle, pause and stop while recording, resume and stop while paused.
 * Nothing in here is allowed to take the app down; every entry point is guarded.
 */
class OverlayService : Service() {

    companion object {
        private const val TAG = "OverlayService"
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
    private var popup: View? = null
    private var catcher: View? = null
    private var lastCompact = false
    private val handler = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            runCatching { updateBubble() }
            handler.postDelayed(this, 500)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val ok = runCatching { boot() }.onFailure { Log.e(TAG, "boot failed", it) }.isSuccess
        if (!ok) {
            runCatching { stopSelf() }
            return
        }
        active = true
        handler.post(tick)
    }

    private fun boot() {
        if (!android.provider.Settings.canDrawOverlays(this)) {
            runCatching { stopSelf() }
            return
        }
        wm = getSystemService(WindowManager::class.java)
        startInForeground()
        addBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runCatching {
            if (!android.provider.Settings.canDrawOverlays(this)) {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun startInForeground() {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        getString(R.string.overlay_title),
                        NotificationManager.IMPORTANCE_MIN
                    ).apply { setShowBadge(false) }
                )
            }
            val notification: Notification = Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.overlay_granted))
                .setSmallIcon(R.drawable.ic_stat_mic)
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 34) {
                runCatching {
                    startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                }.onFailure { startForeground(NOTIF_ID, notification) }
            } else {
                startForeground(NOTIF_ID, notification)
            }
        }.onFailure { Log.e(TAG, "foreground failed", it) }
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun addBubble() {
        val v = LayoutInflater.from(this).inflate(R.layout.view_overlay, null)
        timer = v.findViewById(R.id.timer)
        bubble = v.findViewById(R.id.bubble)
        icon = v.findViewById(R.id.bubble_icon)

        val sizePx = (Settings.overlaySize * resources.displayMetrics.density).toInt()
        v.layoutParams = FrameLayout.LayoutParams(sizePx, sizePx)
        v.alpha = Settings.overlayOpacity / 100f

        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.START
        p.x = 24
        p.y = (resources.displayMetrics.heightPixels / 3).coerceAtLeast(100)
        params = p
        root = v
        wm.addView(v, p)

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        bubble?.setOnTouchListener { _, e ->
            runCatching {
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
                            wm.updateViewLayout(v, p)
                        }
                    }
                    MotionEvent.ACTION_UP -> if (!moved) togglePopup()
                }
            }
            true
        }
    }

    private fun updateBubble() {
        val recording = Level.running
        val paused = recording && Level.paused
        val compact = recording && Settings.overlayCompact && !paused
        val showTimer = recording && Settings.overlayTimer && !compact
        timer?.visibility = if (showTimer) View.VISIBLE else View.GONE
        if (showTimer) timer?.text = Fmt.ms(Level.elapsedMs)
        bubble?.setBackgroundResource(
            when {
                paused -> R.drawable.bg_bubble_paused
                recording -> R.drawable.bg_bubble
                else -> R.drawable.bg_bubble_idle
            }
        )
        icon?.setImageResource(
            when {
                paused -> R.drawable.ic_mark_mic
                recording -> R.drawable.ic_mark_mic_white
                else -> R.drawable.ic_mark_mic
            }
        )
        if (compact != lastCompact) {
            lastCompact = compact
            resize(if (compact) COMPACT_DP else Settings.overlaySize)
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

    // ---- the choice that opens on a tap ----

    private fun togglePopup() {
        if (popup != null) {
            hidePopup()
            return
        }
        runCatching { showPopup() }.onFailure {
            Log.e(TAG, "popup failed", it)
            hidePopup()
        }
    }

    private fun showPopup() {
        val p = params ?: return
        val sizePx = (Settings.overlaySize * resources.displayMetrics.density).toInt()

        val catchView = View(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            setOnClickListener { hidePopup() }
        }
        val cp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        wm.addView(catchView, cp)
        catcher = catchView

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(colorAttr(R.attr.cCard))
                setStroke(dp(1), colorAttr(R.attr.cBorder))
            }
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }

        when {
            !Level.running -> card.addView(actionRow(R.string.btn_start_recording) {
                hidePopup()
                launchMain()
            })
            Level.paused -> {
                card.addView(actionRow(R.string.btn_resume) {
                    hidePopup()
                    sendCapture(CaptureService.ACTION_RESUME)
                })
                card.addView(actionRow(R.string.btn_stop) {
                    hidePopup()
                    sendCapture(CaptureService.ACTION_STOP)
                })
            }
            else -> {
                card.addView(actionRow(R.string.btn_pause) {
                    hidePopup()
                    sendCapture(CaptureService.ACTION_PAUSE)
                })
                card.addView(actionRow(R.string.btn_stop) {
                    hidePopup()
                    sendCapture(CaptureService.ACTION_STOP)
                })
            }
        }

        val pp = WindowManager.LayoutParams(
            dp(200),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        pp.gravity = Gravity.TOP or Gravity.START
        val screenH = resources.displayMetrics.heightPixels
        val below = p.y + sizePx + dp(10)
        pp.x = p.x.coerceAtLeast(8)
        pp.y = if (below + dp(140) > screenH) (p.y - dp(140)).coerceAtLeast(8) else below
        wm.addView(card, pp)
        popup = card
    }

    private fun actionRow(labelRes: Int, onClick: () -> Unit): View {
        val row = TextView(this).apply {
            setText(labelRes)
            setTextColor(colorAttr(R.attr.cText))
            textSize = 13.5f
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            setOnClickListener { runCatching { onClick() } }
        }
        row.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(Color.TRANSPARENT)
        }
        return row
    }

    private fun hidePopup() {
        popup?.let { runCatching { wm.removeView(it) } }
        catcher?.let { runCatching { wm.removeView(it) } }
        popup = null
        catcher = null
    }

    private fun sendCapture(action: String) {
        runCatching {
            startService(Intent(this, CaptureService::class.java).setAction(action))
        }
    }

    private fun launchMain() {
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(MainActivity.EXTRA_FROM_OVERLAY, true)
            )
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun colorAttr(id: Int): Int {
        val tv = android.util.TypedValue()
        theme.resolveAttribute(id, tv, true)
        return tv.data
    }

    override fun onDestroy() {
        runCatching { hidePopup() }
        handler.removeCallbacksAndMessages(null)
        root?.let { runCatching { wm.removeView(it) } }
        root = null
        active = false
        super.onDestroy()
    }
}
