package com.abooda.audiocapture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class CaptureService : Service() {

    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val TAG = "AudioCapture"
        private const val CHANNEL_ID = "capture"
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
    private var pfd: ParcelFileDescriptor? = null
    private var out: FileOutputStream? = null
    private var pendingUri: Uri? = null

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
                NotificationChannel(CHANNEL_ID, getString(R.string.recording), NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.recording))
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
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
        if (!openOutput()) {
            Log.e(TAG, "could not create output file")
            stopSelf()
            return
        }
        rec.startRecording()
        running = true
        stopFlag.set(false)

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
                val frames = n / CHANNELS
                Mp3Encoder.write(buf, frames) { bytes, len -> writeOut(bytes, len) }
            }
        }, "capture-worker").also { it.start() }
    }

    @Synchronized
    private fun writeOut(bytes: ByteArray, len: Int) {
        runCatching { out?.write(bytes, 0, len) }
    }

    private fun openOutput(): Boolean {
        val name = "rec-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".mp3"
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = runCatching {
            contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
        }.getOrNull() ?: return false
        pendingUri = uri
        pfd = runCatching { contentResolver.openFileDescriptor(uri, "w") }.getOrNull() ?: return false
        out = FileOutputStream(pfd!!.fileDescriptor)
        return true
    }

    private fun stopCapture() {
        if (!running && out == null) return
        stopFlag.set(true)
        worker?.let { runCatching { it.join(2000) } }
        worker = null
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
        running = false
        runCatching {
            Mp3Encoder.finish { bytes, len -> writeOut(bytes, len) }
            out?.flush()
            out?.close()
        }
        out = null
        runCatching { pfd?.close() }
        pfd = null
        runCatching { projection?.stop() }
        projection = null
        pendingUri?.let { uri ->
            val v = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
            runCatching { contentResolver.update(uri, v, null, null) }
        }
        pendingUri = null
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }
}
