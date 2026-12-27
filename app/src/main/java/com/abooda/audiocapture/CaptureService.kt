package com.abooda.audiocapture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/** Records the device's internal audio (what other apps play) straight to MP3. */
class CaptureService : Service() {

    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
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

    private var projection: MediaProjection? = null
    private var record: AudioRecord? = null
    private var worker: Thread? = null
    private val stopFlag = AtomicBoolean(false)
    private var out: FileOutputStream? = null
    private var target: File? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCapture()
                stopSelf()
            }
            ACTION_START -> {
                startForegroundNotification()
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                @Suppress("DEPRECATION")
                val data: Intent? = intent.getParcelableExtra(EXTRA_RESULT_DATA)
                if (data != null) startCapture(code, data) else stopSelf()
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
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(null, getString(R.string.notif_stop), stopIntent).build()
            )
            .build()
        startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        if (running) return
        try {
            startCaptureInner(resultCode, data)
        } catch (t: Throwable) {
            Log.e(TAG, "start failed", t)
            stopCapture()
            stopSelf()
        }
    }

    private fun startCaptureInner(resultCode: Int, data: Intent) {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val mp = mpm.getMediaProjection(resultCode, data) ?: run {
            Log.e(TAG, "no projection")
            stopSelf()
            return
        }
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopCapture()
                stopSelf()
            }
        }, null)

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
        val rec = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuf * 4)
            .setAudioPlaybackCaptureConfig(config)
            .build()
        record = rec

        if (!Mp3Encoder.start(SAMPLE_RATE, CHANNELS, BITRATE)) {
            Log.e(TAG, "encoder init failed")
            stopSelf()
            return
        }
        val file = Recordings.newRecordingFile(this)
        target = file
        out = FileOutputStream(file)

        rec.startRecording()
        running = true
        Level.running = true
        Level.reset()
        stopFlag.set(false)
        val startedAt = SystemClock.elapsedRealtime()

        worker = Thread({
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
                var sum = 0.0
                for (i in 0 until n) {
                    val v = buf[i].toDouble()
                    sum += v * v
                }
                val rms = sqrt(sum / n) / 32768.0
                Level.push((rms * 4.5).toFloat())
                Level.elapsedMs = SystemClock.elapsedRealtime() - startedAt
                val frames = n / CHANNELS
                Mp3Encoder.write(buf, frames) { bytes, len -> writeOut(bytes, len) }
            }
        }, "capture-worker").also { it.start() }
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
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
        runCatching {
            Mp3Encoder.finish { bytes, len -> writeOut(bytes, len) }
            out?.flush()
            out?.close()
        }
        out = null
        running = false
        Level.running = false
        Level.reset()
        Level.notifyChanged()
        runCatching { projection?.stop() }
        projection = null
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }
}
