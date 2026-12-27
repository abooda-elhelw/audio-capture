package com.abooda.audiocapture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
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
 * Floating recorder button, all of it in one window.
 *
 * Tapping the bubble expands it: the pause/resume and stop buttons slide out of
 * it inside the same window, and the window shifts so the bubble keeps its place
 * on screen. Nothing is drawn in a second window, so the controls cannot land
 * outside the display. The window is only as large as its content, so every
 * touch outside the bubble and its buttons still reaches the app underneath.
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
    private var root: LinearLayout? = null
    private var bubble: FrameLayout? = null
    private var actions: LinearLayout? = null
    private var actPrimary: FrameLayout? = null
    private var actPrimaryIcon: ImageView? = null
    private var actStop: FrameLayout? = null
    private var icon: ImageView? = null
    private var timer: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var lastCompact = false
    private var expanded = false
    private var bubbleX = 0
    private var bubbleTop = 0
    private var screenW = 0
    private var screenH = 0
    private var bubblePx = 0
    private val handler = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            runCatching { updateBubble() }
            handler.postDelayed(this, 500)
        }
    }

    private val collapseLater = Runnable { runCatching { collapse() } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "1 create")
        if (!runCatching { android.provider.Settings.canDrawOverlays(this) }.getOrDefault(false)) {
            Log.w(TAG, "2 stop: no overlay permission")
            runCatching { stopSelf() }
            return
        }
        wm = getSystemService(WindowManager::class.java)
        val added = runCatching { addOverlay() }
            .onFailure { Log.e(TAG, "3 addOverlay failed", it) }
            .isSuccess
        if (!added) {
            runCatching { stopSelf() }
            return
        }
        runCatching { postNotification() }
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

    private fun addOverlay() {
        val v = LayoutInflater.from(this).inflate(R.layout.view_overlay, null) as LinearLayout
        root = v
        bubble = v.findViewById(R.id.bubble)
        actions = v.findViewById(R.id.actions)
        actPrimary = v.findViewById(R.id.act_primary)
        actPrimaryIcon = v.findViewById(R.id.act_primary_icon)
        actStop = v.findViewById(R.id.act_stop)
        icon = v.findViewById(R.id.bubble_icon)
        timer = v.findViewById(R.id.timer)

        val metrics = resources.displayMetrics
        screenW = metrics.widthPixels
        screenH = metrics.heightPixels
        bubblePx = (Settings.overlaySize * metrics.density).toInt()
        bubble?.layoutParams = LinearLayout.LayoutParams(bubblePx, bubblePx)
        v.alpha = Settings.overlayOpacity / 100f
        bubbleTop = (screenH / 3).coerceAtLeast(160)
        bubbleX = (screenW - bubblePx - dp(16)).coerceAtLeast(0)

        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.LEFT
        p.x = bubbleX
        p.y = bubbleTop
        params = p

        actPrimary?.setOnClickListener {
            runCatching {
                collapse()
                when {
                    !Level.running -> launchMain()
                    Level.paused -> sendCapture(CaptureService.ACTION_RESUME)
                    else -> sendCapture(CaptureService.ACTION_PAUSE)
                }
            }
        }
        actStop?.setOnClickListener {
            runCatching {
                collapse()
                sendCapture(CaptureService.ACTION_STOP)
            }
        }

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
                        flashBubble()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - downX
                        val dy = e.rawY - downY
                        if (abs(dx) > 16f || abs(dy) > 16f) moved = true
                        if (moved) {
                            if (expanded) runCatching { collapse() }
                            val maxX = (screenW - (bubble?.width ?: bubblePx)).coerceAtLeast(0)
                            val maxY = (screenH - (bubble?.height ?: bubblePx)).coerceAtLeast(0)
                            p.x = (startX + dx.toInt()).coerceIn(0, maxX)
                            p.y = (startY + dy.toInt()).coerceIn(0, maxY)
                            bubbleX = p.x
                            bubbleTop = p.y
                            wm.updateViewLayout(v, p)
                        }
                    }
                    MotionEvent.ACTION_UP -> if (!moved) {
                        if (expanded) {
                            Log.d(TAG, "tap up -> collapse")
                            collapse()
                        } else {
                            Log.d(TAG, "tap up -> expand")
                            expand()
                        }
                    }
                }
            }
            true
        }

        Log.d(TAG, "3b addView")
        wm.addView(v, p)
        Log.d(TAG, "3c addView ok at " + p.x + "," + p.y + " size=" + bubblePx + " screen=" + screenW + "x" + screenH)
    }

    /** A visible ring flash the instant a tap lands, so a screenshot proves the touch arrived. */
    private fun flashBubble() {
        val b = bubble ?: return
        b.setBackgroundResource(R.drawable.bg_bubble_flash)
        handler.postDelayed({ runCatching { updateBubble() } }, 220)
    }

    /** The bubble grows: the action buttons slide out of it, still inside this same window. */
    private fun expand() {
        val a = actions ?: return
        val p = params ?: return
        val v = root ?: return
        refreshActions()
        a.visibility = View.VISIBLE
        a.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val aw = a.measuredWidth
        val bubbleRight = bubbleX + bubblePx

        if (bubbleX - aw >= dp(8)) {
            // room on the left: buttons come out to the left, the bubble stays put
            v.removeView(a)
            v.addView(a, 0)
            p.x = bubbleX - aw
        } else {
            // near the left edge: buttons come out to the right
            v.removeView(a)
            v.addView(a)
            p.x = bubbleX.coerceAtMost((screenW - bubblePx - aw - dp(8)).coerceAtLeast(0))
        }
        p.y = bubbleTop
        expanded = true
        runCatching { wm.updateViewLayout(v, p) }
        Log.d(TAG, "expanded actionsW=" + aw + " window x=" + p.x + " bubbleRight=" + bubbleRight)
        handler.removeCallbacks(collapseLater)
        handler.postDelayed(collapseLater, 7000)
    }

    private fun collapse() {
        if (!expanded) return
        val a = actions ?: return
        val p = params ?: return
        val v = root ?: return
        a.visibility = View.GONE
        expanded = false
        p.x = bubbleX.coerceIn(0, (screenW - bubblePx).coerceAtLeast(0))
        p.y = bubbleTop
        runCatching { wm.updateViewLayout(v, p) }
        handler.removeCallbacks(collapseLater)
        Log.d(TAG, "collapsed window x=" + p.x)
    }

    private fun refreshActions() {
        val primary = actPrimary ?: return
        val primaryIcon = actPrimaryIcon ?: return
        val stop = actStop ?: return
        if (!Level.running) {
            primaryIcon.setImageResource(R.drawable.ic_mark_mic_white)
            stop.visibility = View.GONE
            return
        }
        stop.visibility = View.VISIBLE
        primaryIcon.setImageResource(if (Level.paused) R.drawable.ic_play else R.drawable.ic_pause)
    }

    private fun updateBubble() {
        val recording = Level.running
        val paused = recording && Level.paused
        val compact = recording && Settings.overlayCompact && !paused
        val showTimer = recording && Settings.overlayTimer && !compact
        timer?.visibility = if (showTimer) View.VISIBLE else View.GONE
        if (showTimer) timer?.text = Fmt.ms(Level.elapsedMs)
        if (bubble?.background == null || !flashActive) {
            bubble?.setBackgroundResource(
                when {
                    paused -> R.drawable.bg_bubble_paused
                    recording -> R.drawable.bg_bubble
                    else -> R.drawable.bg_bubble_idle
                }
            )
        }
        icon?.setImageResource(if (recording && !paused) R.drawable.ic_mark_mic_white else R.drawable.ic_mark_mic)
        if (expanded) refreshActions()
        if (compact != lastCompact) {
            lastCompact = compact
            resize(if (compact) COMPACT_DP else Settings.overlaySize)
        }
    }

    private var flashActive = false

    private fun resize(sizeDp: Int) {
        val b = bubble ?: return
        bubblePx = (sizeDp * resources.displayMetrics.density).toInt()
        b.layoutParams = LinearLayout.LayoutParams(bubblePx, bubblePx)
        icon?.let { iv ->
            val iconPx = (bubblePx * 0.45f).toInt()
            iv.layoutParams = FrameLayout.LayoutParams(iconPx, iconPx)
        }
        val p = params ?: return
        p.x = bubbleX.coerceIn(0, (screenW - bubblePx).coerceAtLeast(0))
        root?.let { runCatching { wm.updateViewLayout(it, p) } }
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

    override fun onDestroy() {
        Log.d(TAG, "destroy")
        handler.removeCallbacksAndMessages(null)
        root?.let { runCatching { wm.removeView(it) } }
        root = null
        active = false
        super.onDestroy()
    }
}
