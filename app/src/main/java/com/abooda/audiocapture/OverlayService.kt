package com.abooda.audiocapture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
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
 * The floating button, rebuilt in the simplest form that can work.
 *
 * Deliberately not a foreground service: no foreground typing, no
 * startForeground() call, nothing the platform can reject at start. It posts a
 * plain notification instead. Every step is logged under OVL_STEP and wrapped,
 * and a failure stops this service only.
 */
class OverlayService : Service() {

    companion object {
        const val TAG = "OVL_STEP"
        private const val CHANNEL_ID = "overlay"
        private const val NOTIF_ID = 42
        private const val COMPACT_DP = 48

        @Volatile var active = false
            private set
    }

    private lateinit var wm: WindowManager
    private var root: View? = null
    private var bubble: View? = null
    private var icon: ImageView? = null
    private var timer: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var popup: View? = null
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
        Log.d(TAG, "1 create")
        if (!runCatching { android.provider.Settings.canDrawOverlays(this) }.getOrDefault(false)) {
            Log.w(TAG, "2 stop: no overlay permission")
            runCatching { stopSelf() }
            return
        }
        Log.d(TAG, "2 permission ok")
        wm = getSystemService(WindowManager::class.java)
        val added = runCatching { addBubble() }
            .onFailure { Log.e(TAG, "3 addBubble failed", it) }
            .isSuccess
        if (!added) {
            Log.w(TAG, "3 stop: bubble not added")
            runCatching { stopSelf() }
            return
        }
        Log.d(TAG, "3 bubble added")
        runCatching { postNotification() }.onFailure { Log.w(TAG, "4 notification failed", it) }
        active = true
        Settings.overlayPending = false
        handler.post(tick)
        Log.d(TAG, "5 running")
    }

    private fun postNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, getString(R.string.overlay_title), NotificationManager.IMPORTANCE_MIN
                ).apply { setShowBadge(false) }
            )
        }
        val n: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.overlay_granted))
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setOngoing(true)
            .build()
        nm.notify(NOTIF_ID, n)
    }

    private fun overlayType(): Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    private fun addBubble() {
        Log.d(TAG, "3a inflate")
        val v = LayoutInflater.from(this).inflate(R.layout.view_overlay, null)
        bubble = v.findViewById(R.id.bubble)
        icon = v.findViewById(R.id.bubble_icon)
        timer = v.findViewById(R.id.timer)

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
        val metrics = resources.displayMetrics
        val screenW = metrics.widthPixels
        val screenH = metrics.heightPixels
        p.gravity = Gravity.TOP or Gravity.LEFT
        p.x = (screenW - sizePx - dp(16)).coerceAtLeast(0)
        p.y = (screenH / 3).coerceAtLeast(120)
        params = p
        root = v

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        bubble?.setOnTouchListener { _, e ->
            runCatching {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        Log.d(TAG, "touch down")
                        downX = e.rawX
                        downY = e.rawY
                        startX = p.x
                        startY = p.y
                        moved = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - downX
                        val dy = e.rawY - downY
                        if (abs(dx) > 14f || abs(dy) > 14f) moved = true
                        if (moved) {
                            val maxX = (screenW - v.width).coerceAtLeast(0)
                            val maxY = (screenH - v.height).coerceAtLeast(0)
                            p.x = (startX + dx.toInt()).coerceIn(0, maxX)
                            p.y = (startY + dy.toInt()).coerceIn(0, maxY)
                            wm.updateViewLayout(v, p)
                        }
                    }
                    MotionEvent.ACTION_UP -> if (!moved) {
                        Log.d(TAG, "tap up -> popup")
                        togglePopup()
                    }
                }
            }
            true
        }

        Log.d(TAG, "3b addView")
        wm.addView(v, p)
        Log.d(TAG, "3c addView ok")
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
        icon?.setImageResource(if (recording && !paused) R.drawable.ic_mark_mic_white else R.drawable.ic_mark_mic)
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
        icon?.let { iv ->
            val iconPx = (px * 0.45f).toInt()
            iv.layoutParams = FrameLayout.LayoutParams(iconPx, iconPx)
        }
        runCatching { wm.updateViewLayout(root, p) }
    }

    // ---- the card that opens on a tap ----

    private fun togglePopup() {
        if (popup != null) {
            hidePopup()
            return
        }
        runCatching { showPopup() }
            .onFailure {
                Log.e(TAG, "popup failed", it)
                hidePopup()
            }
    }

    private fun showPopup() {
        val p = params ?: return
        Log.d(TAG, "popup show")
        val sizePx = (Settings.overlaySize * resources.displayMetrics.density).toInt()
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

        val metrics = resources.displayMetrics
        val screenW = metrics.widthPixels
        val screenH = metrics.heightPixels
        val cardW = dp(210)
        val pp = WindowManager.LayoutParams(
            cardW,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        pp.gravity = Gravity.TOP or Gravity.LEFT
        val below = p.y + sizePx + dp(10)
        pp.x = (p.x + sizePx / 2 - cardW / 2).coerceIn(dp(8), (screenW - cardW - dp(8)).coerceAtLeast(dp(8)))
        pp.y = if (below + dp(150) > screenH) (p.y - dp(150)).coerceAtLeast(dp(8)) else below
        Log.d(TAG, "popup at " + pp.x + "," + pp.y + " w=" + cardW + " screen=" + screenW + "x" + screenH)
        wm.addView(card, pp)
        popup = card
    }

    private fun actionRow(labelRes: Int, onClick: () -> Unit): View = TextView(this).apply {
        setText(labelRes)
        setTextColor(colorAttr(R.attr.cText))
        textSize = 13.5f
        setPadding(dp(14), dp(12), dp(14), dp(12))
        isClickable = true
        setOnClickListener { runCatching { onClick() } }
    }

    private fun hidePopup() {
        popup?.let { runCatching { wm.removeView(it) } }
        popup = null
        Log.d(TAG, "popup hide")
    }

    private fun sendCapture(action: String) {
        runCatching { startService(Intent(this, CaptureService::class.java).setAction(action)) }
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
        Log.d(TAG, "destroy")
        runCatching { hidePopup() }
        handler.removeCallbacksAndMessages(null)
        root?.let { runCatching { wm.removeView(it) } }
        root = null
        active = false
        super.onDestroy()
    }
}
