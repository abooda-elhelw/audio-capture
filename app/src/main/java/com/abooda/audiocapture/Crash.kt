package com.abooda.audiocapture

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes the full stack trace to a file a file manager can reach, then shows a plain
 * Arabic screen with its location. Installed before anything else runs.
 */
object Crash {

    @Volatile var lastPath: String? = null
        private set

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val path = runCatching { write(app, thread, error) }.getOrNull()
            lastPath = path
            runCatching {
                app.startActivity(
                    Intent(app, CrashActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        .putExtra(CrashActivity.EXTRA_PATH, path ?: "")
                )
            }
            runCatching { Thread.sleep(700) }
            if (previous != null) previous.uncaughtException(thread, error)
        }
    }

    private fun write(ctx: Context, thread: Thread, error: Throwable): String {
        val text = buildString {
            appendLine("Elhelw Audio Recorder — crash report")
            appendLine("time: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            appendLine("thread: " + thread.name)
            appendLine("version: " + runCatching {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
            }.getOrDefault("?"))
            appendLine("android: " + Build.VERSION.RELEASE + " (sdk " + Build.VERSION.SDK_INT + ")")
            appendLine("device: " + Build.MANUFACTURER + " " + Build.MODEL)
            appendLine()
            val sw = StringWriter()
            error.printStackTrace(PrintWriter(sw))
            append(sw.toString())
        }
        val name = "audio-recorder-crash-" + System.currentTimeMillis() + ".txt"
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Elhelw Audio Recorder")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("no uri")
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
            ctx.contentResolver.update(
                uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null
            )
            "Download/Elhelw Audio Recorder/$name"
        }.getOrElse {
            val f = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, name)
            runCatching { f.writeText(text) }
            f.absolutePath
        }
    }
}
