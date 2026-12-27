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
 * Floating recorder button.
 *
 * Tapping the bubble fans its actions out around it as separate round buttons,
 * the way screen recorders do: start when idle, pause/resume and stop while
 * recording. Only actions that can work in the current state are ever shown, and
 * the whole fan lives in one window, so nothing can be placed off screen.
 */
class OverlayService : Service() {

    companion object {
        const val TAG = "OVL_STEP"
        private const val CHANNEL_ID = "overlay"
        private const val NOTIF_ID = 42
        private const val ACTION_DP = 56
        private const val GAP_DP = 8

        @Volatile var active = false
            private set

        /** the one bubble currently on screen, so a stale window can never linger */
        @Volatile private var liveView: View? = null
    }

    private lateinit var wm: WindowManager
    private var fan: FrameLayout? = null
    private var bubble: FrameLayout? = null
    private var aStart: FrameLayout? = null
    private var aPause: FrameLayout? = null
    private var aPauseIcon: ImageView? = null
    private var aStop: FrameLayout? = null
    private var icon: ImageView? = null
    private var timer: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var lastCompact = false
    private var expanded = false
    private var flashActive = false
    private var dismissView: View? = null
    private var bubbleX = 0
    private var bubbleY = 0
    private var screenW = 0
    private var screenH = 0
    private var bubblePx = 0
    private var actPx = 0
    private var pad = 0
    private var fanPx = 0
    private val handler = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            runCatching { updateBubble() }
            handler.postDelayed(this, 500)
        }
    }

    private val collapseLater = Runnable { runCatching { collapse() } }

    /**
     * The counter inside the bubble. Runs once a second and always reads the
     * recording's own elapsed millis (Level.elapsedMs, advanced by the capture
     * threads from SystemClock.elapsedRealtime), never a cached copy.
     */
    private val counter = object : Runnable {
        override fun run() {
            runCatching {
                val t = timer
                if (t != null && t.visibility == View.VISIBLE) {
                    t.text = Fmt.ms(Level.elapsedMs)
                }
            }
            handler.postDelayed(this, 1000)
        }
    }

    /** Applies the overlay settings the moment they change, while the bubble is on screen. */
    private val prefListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            handler.post {
                runCatching {
                    when (key) {
                        "ov_size" -> if (!lastCompact) resize(Settings.overlaySize)
                        "ov_compact_pct" -> if (lastCompact) resize(compactDp())
                        "ov_alpha" -> fan?.alpha = Settings.overlayOpacity / 100f
                        "ov_timer", "ov_compact" -> updateBubble()
                    }
                }
            }
        }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "1 create")
        if (!runCatching { android.provider.Settings.canDrawOverlays(this) }.getOrDefault(false)) {
            Log.w(TAG, "2 stop: no overlay permission")
            Settings.overlayReason = getString(R.string.overlay_reason_permission)
            runCatching { stopSelf() }
            return
        }
        wm = getSystemService(WindowManager::class.java)
        val added = runCatching { addOverlay() }
            .onFailure {
                Log.e(TAG, "3 addOverlay failed", it)
                Settings.overlayReason = getString(R.string.overlay_reason_add, it.javaClass.simpleName)
            }
            .isSuccess
        if (!added) {
            runCatching { stopSelf() }
            return
        }
        runCatching { postNotification() }
        runCatching {
            Settings.raw(this).registerOnSharedPreferenceChangeListener(prefListener)
        }
        active = true
        Settings.overlayPending = false
        Settings.overlayReason = ""
        handler.post(tick)
        handler.post(counter)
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
        // a previous window must never survive a restart and show stale state
        liveView?.let { stale ->
            runCatching { wm.removeView(stale) }
            Log.d(TAG, "removed stale overlay view")
        }
        val v = LayoutInflater.from(this).inflate(R.layout.view_overlay, null) as FrameLayout
        liveView = v
        fan = v
        bubble = v.findViewById(R.id.bubble)
        aStart = v.findViewById(R.id.a_start)
        aPause = v.findViewById(R.id.a_pause)
        aPauseIcon = v.findViewById(R.id.a_pause_icon)
        aStop = v.findViewById(R.id.a_stop)
        icon = v.findViewById(R.id.bubble_icon)
        timer = v.findViewById(R.id.timer)

        val metrics = resources.displayMetrics
        screenW = metrics.widthPixels
        screenH = metrics.heightPixels
        actPx = dp(ACTION_DP)
        bubblePx = (Settings.overlaySize * metrics.density).toInt()
        layoutBubble()
        v.alpha = Settings.overlayOpacity / 100f

        bubbleX = (screenW - bubblePx - dp(16)).coerceAtLeast(0)
        bubbleY = (screenH / 3).coerceAtLeast(160)

        val p = WindowManager.LayoutParams(
            bubblePx,
            bubblePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.LEFT
        p.x = bubbleX
        p.y = bubbleY
        params = p

        aStart?.setOnClickListener {
            runCatching {
                collapse()
                startRecording()
            }
        }
        aPause?.setOnClickListener {
            runCatching {
                val resume = Level.paused
                collapse()
                sendCapture(if (resume) CaptureService.ACTION_RESUME else CaptureService.ACTION_PAUSE)
            }
        }
        aStop?.setOnClickListener {
            runCatching {
                collapse()
                sendCapture(CaptureService.ACTION_STOP)
            }
        }

        // a touch on the empty part of the fan closes the menu
        v.setOnTouchListener { _, e ->
            if (expanded && e.actionMasked == MotionEvent.ACTION_DOWN) {
                runCatching { collapse() }
                true
            } else {
                false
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
                            runCatching { showDismissTarget() }
                            dismissView?.alpha = if (overDismiss(e.rawX, e.rawY)) 1f else 0.6f
                            val maxX = (screenW - bubblePx).coerceAtLeast(0)
                            val maxY = (screenH - bubblePx).coerceAtLeast(0)
                            p.x = (startX + dx.toInt()).coerceIn(0, maxX)
                            p.y = (startY + dy.toInt()).coerceIn(0, maxY)
                            bubbleX = p.x
                            bubbleY = p.y
                            wm.updateViewLayout(v, p)
                        }
                    }
                    MotionEvent.ACTION_UP -> if (moved && dismissView != null && overDismiss(e.rawX, e.rawY)) {
                        Log.d(TAG, "dropped on the dismiss target")
                        runCatching { dismissBubble() }
                    } else if (!moved) {
                        if (expanded) {
                            Log.d(TAG, "tap up -> collapse")
                            collapse()
                        } else {
                            Log.d(TAG, "tap up -> expand")
                            expand()
                        }
                    } else {
                        runCatching { hideDismissTarget() }
                    }
                }
            }
            true
        }

        Log.d(TAG, "3b addView")
        wm.addView(v, p)
        Log.d(TAG, "3c addView ok at " + p.x + "," + p.y + " size=" + bubblePx + " screen=" + screenW + "x" + screenH)
    }

    /** Puts the bubble and the action buttons where they belong inside the fan. */
    private fun layoutBubble() {
        pad = actPx + dp(GAP_DP)
        fanPx = bubblePx + 2 * pad
        val b = bubble
        if (b != null) {
            // collapsed the window is exactly the bubble, so it sits at 0,0;
            // expanded the window is the whole fan, so it sits one pad in
            val offset = if (expanded) pad else 0
            b.layoutParams = FrameLayout.LayoutParams(bubblePx, bubblePx).apply {
                leftMargin = offset
                topMargin = offset
            }
            // the icon sits inside the bubble's vertical LinearLayout, so it needs that parent's params
            val iconPx = (bubblePx * 0.42f).toInt().coerceAtLeast(dp(14))
            icon?.layoutParams = LinearLayout.LayoutParams(iconPx, iconPx)
        }
        val centre = pad + (bubblePx - actPx) / 2
        aStart?.layoutParams = FrameLayout.LayoutParams(actPx, actPx).apply {
            leftMargin = centre
            topMargin = 0
        }
        aPause?.layoutParams = FrameLayout.LayoutParams(actPx, actPx).apply {
            leftMargin = 0
            topMargin = centre
        }
        aStop?.layoutParams = FrameLayout.LayoutParams(actPx, actPx).apply {
            leftMargin = fanPx - actPx
            topMargin = centre
        }
    }

    /** A visible ring flash the instant a tap lands, so a screenshot proves the touch arrived. */
    private fun flashBubble() {
        val b = bubble ?: return
        flashActive = true
        b.setBackgroundResource(R.drawable.bg_bubble_flash)
        handler.postDelayed({
            flashActive = false
            runCatching { updateBubble() }
        }, 220)
    }

    /** The bubble fans its actions out around it, all inside this one window. */
    private fun expand() {
        val v = fan ?: return
        val p = params ?: return
        refreshActions()
        expanded = true
        layoutBubble()
        if (aStart?.visibility != View.VISIBLE && aPause?.visibility != View.VISIBLE && aStop?.visibility != View.VISIBLE) {
            Log.d(TAG, "expand: no action available")
            expanded = false
            layoutBubble()
            return
        }
        p.width = fanPx
        p.height = fanPx
        p.x = (bubbleX - pad).coerceIn(0, (screenW - fanPx).coerceAtLeast(0))
        p.y = (bubbleY - pad).coerceIn(0, (screenH - fanPx).coerceAtLeast(0))
        bubbleX = p.x + pad
        bubbleY = p.y + pad
        runCatching { wm.updateViewLayout(v, p) }
        Log.d(TAG, "expanded fan=" + fanPx + " window=" + p.x + "," + p.y + " bubble=" + bubbleX + "," + bubbleY)
        handler.removeCallbacks(collapseLater)
        handler.postDelayed(collapseLater, 8000)
    }

    private fun collapse() {
        if (!expanded) return
        val v = fan ?: return
        val p = params ?: return
        expanded = false
        layoutBubble()
        aStart?.visibility = View.GONE
        aPause?.visibility = View.GONE
        aStop?.visibility = View.GONE
        p.width = bubblePx
        p.height = bubblePx
        p.x = bubbleX.coerceIn(0, (screenW - bubblePx).coerceAtLeast(0))
        p.y = bubbleY.coerceIn(0, (screenH - bubblePx).coerceAtLeast(0))
        runCatching { wm.updateViewLayout(v, p) }
        handler.removeCallbacks(collapseLater)
        Log.d(TAG, "collapsed at " + p.x + "," + p.y)
    }

    /** Only actions that can actually do something right now are shown at all. */
    private fun refreshActions() {
        val start = aStart ?: return
        val pause = aPause ?: return
        val stop = aStop ?: return
        val recording = Level.running
        val paused = recording && Level.paused
        start.visibility = if (recording) View.GONE else View.VISIBLE
        pause.visibility = if (recording) View.VISIBLE else View.GONE
        stop.visibility = if (recording) View.VISIBLE else View.GONE
        if (recording) {
            aPauseIcon?.setImageResource(if (paused) R.drawable.ic_play_white else R.drawable.ic_pause)
            aPauseIcon?.contentDescription = getString(if (paused) R.string.btn_resume else R.string.btn_pause)
        }
    }

    /** The X that appears at the bottom of the screen while the bubble is held. */
    private fun showDismissTarget() {
        if (dismissView != null) return
        val size = dp(64)
        val v = FrameLayout(this)
        runCatching { v.background = getDrawable(R.drawable.bg_dismiss) }
        val icon = ImageView(this)
        icon.setImageResource(R.drawable.ic_close)
        icon.contentDescription = getString(R.string.dismiss)
        v.addView(
            icon,
            FrameLayout.LayoutParams(dp(26), dp(26)).apply { gravity = Gravity.CENTER }
        )
        val p = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        p.gravity = Gravity.TOP or Gravity.LEFT
        p.x = (screenW - size) / 2
        p.y = (screenH - size - dp(120)).coerceAtLeast(0)
        val added = runCatching { wm.addView(v, p) }.isSuccess
        if (added) {
            v.alpha = 0.6f
            dismissView = v
            Log.d(TAG, "dismiss target at " + p.x + "," + p.y)
        }
    }

    private fun hideDismissTarget() {
        dismissView?.let { runCatching { wm.removeView(it) } }
        dismissView = null
    }

    private fun overDismiss(x: Float, y: Float): Boolean {
        val v = dismissView ?: return false
        val loc = IntArray(2)
        runCatching { v.getLocationOnScreen(loc) }
        val pad = dp(20)
        return x >= loc[0] - pad && x <= loc[0] + v.width + pad &&
            y >= loc[1] - pad && y <= loc[1] + v.height + pad
    }

    /** Dropping on the X turns the floating button off; a running recording is saved first. */
    private fun dismissBubble() {
        if (Level.running) sendCapture(CaptureService.ACTION_STOP)
        Settings.overlayPending = false
        hideDismissTarget()
        runCatching { stopSelf() }
    }

    /** Compact keeps this share of the normal bubble size. */
    private fun compactDp(): Int =
        (Settings.overlaySize * Settings.overlayCompactPct / 100f).toInt().coerceAtLeast(10)

    /** Single source of truth for the bubble's look. Compact always wins over the timer setting. */
    private fun applyStyle(recording: Boolean, paused: Boolean, compact: Boolean) {
        // the counter is on while recording by default; compact only hides it when the
        // bubble is shrunk below the size where the text can be read
        val readable = bubblePx >= dp(40)
        val showTimer = recording && Settings.overlayTimer && (!compact || readable)
        timer?.let {
            it.visibility = if (showTimer) View.VISIBLE else View.GONE
            if (showTimer) {
                it.text = Fmt.ms(Level.elapsedMs)
                // the text scales with the bubble so it still fits when shrunk
                val scale = bubblePx.toFloat() / dp(72).toFloat()
                it.textSize = (11f * scale).coerceIn(8f, 13f)
            }
        }
        if (!flashActive) {
            bubble?.setBackgroundResource(
                when {
                    paused -> R.drawable.bg_bubble_paused
                    recording -> R.drawable.bg_bubble
                    else -> R.drawable.bg_bubble_idle
                }
            )
        }
        icon?.setImageResource(if (recording && !paused) R.drawable.ic_mark_mic_white else R.drawable.ic_mark_mic)
        Log.d(TAG, "style compact=" + compact + " timer=" + (if (showTimer) "on" else "off") + " size=" + bubblePx)
    }

    private fun updateBubble() {
        val recording = Level.running
        val paused = recording && Level.paused
        val compact = recording && Settings.overlayCompact && !paused
        if (compact != lastCompact) {
            lastCompact = compact
            resize(if (compact) compactDp() else Settings.overlaySize)
        }
        // precedence: recording shows the timer, compact overrides it, nothing else hides it.
        // re-asserted every tick, after any resize, so nothing can bring it back in compact.
        applyStyle(recording, paused, compact)
        if (expanded) refreshActions()
    }

    private fun resize(sizeDp: Int) {
        val p = params ?: return
        if (expanded) collapse()
        bubblePx = (sizeDp * resources.displayMetrics.density).toInt()
        layoutBubble()
        p.width = bubblePx
        p.height = bubblePx
        bubbleX = bubbleX.coerceIn(0, (screenW - bubblePx).coerceAtLeast(0))
        bubbleY = bubbleY.coerceIn(0, (screenH - bubblePx).coerceAtLeast(0))
        p.x = bubbleX
        p.y = bubbleY
        fan?.let { runCatching { wm.updateViewLayout(it, p) } }
        // after a resize the look is re-asserted for the current state
        val recording = Level.running
        val paused = recording && Level.paused
        applyStyle(recording, paused, recording && Settings.overlayCompact && !paused)
    }

    private fun sendCapture(action: String) {
        runCatching { startService(Intent(this, CaptureService::class.java).setAction(action)) }
    }

    /**
     * Starts a recording from the bubble without opening the app: the microphone
     * source needs no consent, and the device-audio source gets it from an
     * invisible activity that finishes as soon as the system dialog is answered.
     */
    private fun startRecording() {
        runCatching {
            if (Settings.source == Settings.SOURCE_MIC) {
                startForegroundService(
                    Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_START)
                )
            } else {
                startActivity(
                    Intent(this, ConsentActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                )
            }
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

    override fun onDestroy() {
        Log.d(TAG, "destroy")
        runCatching {
            Settings.raw(this).unregisterOnSharedPreferenceChangeListener(prefListener)
        }
        handler.removeCallbacksAndMessages(null)
        hideDismissTarget()
        fan?.let { runCatching { wm.removeView(it) } }
        liveView = null
        fan = null
        active = false
        super.onDestroy()
    }
}
