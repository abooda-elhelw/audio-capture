package com.abooda.audiocapture

import android.content.Context
import android.media.MediaMetadataRetriever
import java.io.File

/** The app's own recordings folder: Android/data/<pkg>/files/Recordings */
object Recordings {

    fun dir(ctx: Context): File {
        val base = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        val d = File(base, "Recordings")
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun list(ctx: Context): List<File> {
        val files = dir(ctx).listFiles { f -> f.isFile && f.name.lowercase().endsWith(".mp3") }
        return files?.sortedByDescending { it.lastModified() } ?: emptyList()
    }

    fun durationMs(file: File): Long {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(file.absolutePath)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (t: Throwable) {
            0L
        } finally {
            runCatching { mmr.release() }
        }
    }

    fun displayName(file: File): String = file.nameWithoutExtension

    fun sanitize(name: String): String {
        val cleaned = name.replace('/', '_').replace('\\', '_').trim()
        return if (cleaned.isEmpty()) "تسجيل" else cleaned
    }

    fun newRecordingFile(ctx: Context): File {
        val dir = dir(ctx)
        val stamp = Fmt.fileNameStamp(System.currentTimeMillis())
        var f = File(dir, "تسجيل $stamp.mp3")
        var i = 2
        while (f.exists()) {
            f = File(dir, "تسجيل $stamp ($i).mp3")
            i++
        }
        return f
    }

    fun uniqueFor(ctx: Context, name: String, ignore: File?): File {
        val dir = dir(ctx)
        var f = File(dir, "$name.mp3")
        var i = 2
        while (f.exists() && f.absolutePath != ignore?.absolutePath) {
            f = File(dir, "$name ($i).mp3")
            i++
        }
        return f
    }
}
