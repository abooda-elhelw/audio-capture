package com.abooda.audiocapture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/** Records the chosen source (device audio, microphone, or both) straight to MP3. */
class CaptureService : Service() {

    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val ACTION_PAUSE = "pause"
        const val ACTION_RESUME = "resume"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val TAG = "AudioCapture"
        private const val CHANNEL_ID = "capture"
        private const val NOTIF_ID = 41
        private const val SAMPLE_RATE = 44100
        private const val CHANNELS = 2
        private const val BITRATE = 192

        @Volatile var running = false
            private set
    }

    /** read from the capture threads on every buffer, so a change applies mid-recording */
    @Volatile private var gainFactor = 1f
    private var projection: MediaProjection? = null
    private var internalRecord: AudioRecord? = null
    private var micRecord: AudioRecord? = null
    private var worker: Thread? = null
    private var micWorker: Thread? = null
    private val stopFlag = AtomicBoolean(false)
    private val pausedFlag = AtomicBoolean(false)
    private var pausedTotal = 0L
    private var pausedAt = 0L
    private var out: FileOutputStream? = null
    private var target: File? = null

    private val internalQueue = ArrayDeque<ShortArray>()
    private val micQueue = ArrayDeque<ShortArray>()
    private val queueLock = Object()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCapture()
                stopSelf()
            }
            ACTION_PAUSE -> {
                if (running && !pausedFlag.getAndSet(true)) {
                    pausedAt = SystemClock.elapsedRealtime()
                    Level.paused = true
                }
            }
            ACTION_RESUME -> {
                if (running && pausedFlag.getAndSet(false)) {
                    pausedTotal += SystemClock.elapsedRealtime() - pausedAt
                    Level.paused = false
                }
            }
            ACTION_START -> {
                startForegroundNotification()
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                @Suppress("DEPRECATION")
                val data: Intent? = intent.getParcelableExtra(EXTRA_RESULT_DATA)
                startCapture(code, data)
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notif_channel),
                    NotificationManager.IMPORTANCE_LOW
                ).apply { setShowBadge(false) }
            )
        }
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(
            this, 2,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(null, getString(R.string.notif_stop), stopIntent).build()
            )
            .build()

        val type = when (Settings.source) {
            Settings.SOURCE_MIC -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            Settings.SOURCE_MIX -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        }
        startForeground(NOTIF_ID, notification, type)
    }

    private fun startCapture(resultCode: Int, data: Intent?) {
        if (running) return
        try {
            startCaptureInner(resultCode, data)
        } catch (t: Throwable) {
            Log.e(TAG, "start failed", t)
            stopCapture()
            stopSelf()
        }
    }

    private fun startCaptureInner(resultCode: Int, data: Intent?) {
        val source = Settings.source
        val needsProjection = source == Settings.SOURCE_INTERNAL || source == Settings.SOURCE_MIX

        if (needsProjection) {
            if (data == null) {
                stopSelf()
                return
            }
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val mp = runCatching { mpm.getMediaProjection(resultCode, data) }.getOrNull()
            if (mp == null) {
                // no usable consent: ask again through the invisible activity
                askConsentInvisibly()
                stopSelf()
                return
            }
            projection = mp
            runCatching {
                mp.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() {
                        stopCapture()
                        stopSelf()
                    }
                }, null)
            }
            internalRecord = buildInternalRecord(mp)
        }
        if (source == Settings.SOURCE_MIC || source == Settings.SOURCE_MIX) {
            micRecord = buildMicRecord()
        }

        if (!Mp3Encoder.start(SAMPLE_RATE, CHANNELS, BITRATE)) {
            stopSelf()
            return
        }
        val file = Recordings.newRecordingFile(this)
        target = file
        out = FileOutputStream(file)

        running = true
        Level.running = true
        Level.reset()
        stopFlag.set(false)
        val startedAt = SystemClock.elapsedRealtime()

        internalRecord?.startRecording()
        micRecord?.startRecording()

        gainFactor = Settings.gain / 100f
        runCatching {
            Settings.raw(this).registerOnSharedPreferenceChangeListener(gainListener)
        }

        if (source == Settings.SOURCE_MIX) {
            startReader(internalRecord, internalQueue)
            startReader(micRecord, micQueue)
            worker = Thread({ mixLoop(startedAt) }, "capture-mix").also { it.start() }
        } else {
            val rec = internalRecord ?: micRecord ?: return
            worker = Thread({ singleLoop(rec, startedAt) }, "capture-worker").also { it.start() }
        }
    }

    /** Asks for consent without showing the app: the helper activity is transparent. */
    private fun askConsentInvisibly() {
        runCatching {
            startActivity(
                Intent(this, ConsentActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            )
        }
    }

    private fun buildInternalRecord(mp: MediaProjection): AudioRecord {
        val config = AudioPlaybackCaptureConfiguration.Builder(mp)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT
        )
        return AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuf * 4)
            .setAudioPlaybackCaptureConfig(config)
            .build()
    }

    private fun buildMicRecord(): AudioRecord {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT
        )
        return AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 4)
            .build()
    }

    private fun startReader(rec: AudioRecord?, queue: ArrayDeque<ShortArray>) {
        if (rec == null) return
        val t = Thread({
            val buf = ShortArray(2048 * CHANNELS)
            var errors = 0
            while (!stopFlag.get()) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) {
                    if (++errors > 50) break
                    Thread.sleep(10)
                    continue
                }
                errors = 0
                val chunk = ShortArray(n)
                buf.copyInto(chunk, 0, 0, n)
                synchronized(queueLock) {
                    if (queue.size >= 12) queue.removeFirst()
                    queue.addLast(chunk)
                }
            }
        }, "reader")
        t.start()
        if (queue === micQueue) micWorker = t
    }

    private fun singleLoop(rec: AudioRecord, startedAt: Long) {
        val buf = ShortArray(4096 * CHANNELS)
        var errors = 0
        while (!stopFlag.get()) {
            val n = rec.read(buf, 0, buf.size)
            if (n <= 0) {
                if (++errors > 50) break
                Thread.sleep(10)
                continue
            }
            errors = 0
            while (pausedFlag.get() && !stopFlag.get()) Thread.sleep(40)
            if (stopFlag.get()) break
            Level.push(level(buf, n))
            Level.elapsedMs = SystemClock.elapsedRealtime() - startedAt - pausedTotal
            applyGain(buf, n, gainFactor)
            Mp3Encoder.write(buf, n / CHANNELS) { bytes, len -> writeOut(bytes, len) }
        }
    }

    private fun mixLoop(startedAt: Long) {
        while (!stopFlag.get()) {
            var a: ShortArray? = null
            var b: ShortArray? = null
            synchronized(queueLock) {
                if (internalQueue.isNotEmpty()) a = internalQueue.removeFirst()
                if (micQueue.isNotEmpty()) b = micQueue.removeFirst()
            }
            if (a == null && b == null) {
                Thread.sleep(8)
                continue
            }
            while (pausedFlag.get() && !stopFlag.get()) Thread.sleep(40)
            if (stopFlag.get()) break
            val size = maxOf(a?.size ?: 0, b?.size ?: 0)
            val mixed = ShortArray(size)
            for (i in 0 until size) {
                val va = if (a != null && i < a!!.size) a!![i].toInt() else 0
                val vb = if (b != null && i < b!!.size) b!![i].toInt() else 0
                mixed[i] = ((va + vb) / 2).toShort()
            }
            Level.push(level(mixed, size))
            Level.elapsedMs = SystemClock.elapsedRealtime() - startedAt - pausedTotal
            applyGain(mixed, size, gainFactor)
            Mp3Encoder.write(mixed, size / CHANNELS) { bytes, len -> writeOut(bytes, len) }
        }
    }

    private fun level(buf: ShortArray, n: Int): Float {
        var sum = 0.0
        for (i in 0 until n) {
            val v = buf[i].toDouble()
            sum += v * v
        }
        return (sqrt(sum / n) / 32768.0 * 4.5).toFloat()
    }

    /**
     * Amplifies the captured PCM before it reaches the encoder. Above the knee the
     * boost is compressed instead of hard-clipped, so 200% lifts a quiet recording
     * without the crackle of flat-topped samples.
     */
    private fun applyGain(buf: ShortArray, n: Int, gain: Float) {
        if (gain == 1f) return
        val knee = 0.85f
        for (i in 0 until n) {
            val x = buf[i] * gain / 32768f
            val a = kotlin.math.abs(x)
            val y = if (a <= knee) {
                x
            } else {
                val over = (a - knee) / (1f - knee)
                val shaped = knee + (1f - knee) * kotlin.math.tanh(over)
                if (x < 0) -shaped else shaped
            }
            buf[i] = (y * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    @Synchronized
    private fun writeOut(bytes: ByteArray, len: Int) {
        runCatching { out?.write(bytes, 0, len) }
    }

    private fun stopCapture() {
        if (!running && out == null) return
        stopFlag.set(true)
        worker?.let { runCatching { it.join(2000) } }
        worker = null
        micWorker?.let { runCatching { it.join(1000) } }
        micWorker = null
        runCatching { internalRecord?.stop() }
        runCatching { internalRecord?.release() }
        internalRecord = null
        runCatching { micRecord?.stop() }
        runCatching { micRecord?.release() }
        micRecord = null
        synchronized(queueLock) {
            internalQueue.clear()
            micQueue.clear()
        }
        runCatching {
            Mp3Encoder.finish { bytes, len -> writeOut(bytes, len) }
            out?.flush()
            out?.close()
        }
        out = null
        running = false
        pausedFlag.set(false)
        Level.paused = false
        Level.running = false
        Level.reset()
        Level.notifyChanged()
        runCatching { projection?.stop() }
        projection = null
        target?.let { file ->
            if (file.length() > 0) Thread { runCatching { Export.afterStop(this, file) } }.start()
        }
        target = null
    }

    private val gainListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "gain") gainFactor = Settings.gain / 100f
        }

    override fun onDestroy() {
        runCatching {
            Settings.raw(this).unregisterOnSharedPreferenceChangeListener(gainListener)
        }
        stopCapture()
        super.onDestroy()
    }
}
