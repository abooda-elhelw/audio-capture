package com.abooda.audiocapture

import android.content.Context
import java.io.File

/** Deleted recordings wait here for 24 hours. */
object Trash {
    private const val DIR = ".trash"
    private const val WINDOW_MS = 24L * 60L * 60L * 1000L

    fun dir(ctx: Context): File {
        val base = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        val d = File(base, DIR)
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun moveAndReturn(ctx: Context, file: File): File? {
        purge(ctx)
        val target = File(dir(ctx), "${System.currentTimeMillis()}_${file.name}")
        return if (file.renameTo(target)) target else runCatching {
            file.copyTo(target, overwrite = true)
            file.delete()
            target
        }.getOrNull()
    }

    fun move(ctx: Context, file: File): Boolean {
        purge(ctx)
        val target = File(dir(ctx), "${System.currentTimeMillis()}_${file.name}")
        return file.renameTo(target) || runCatching {
            file.copyTo(target, overwrite = true)
            file.delete()
        }.getOrDefault(false)
    }

    /** file to the milliseconds left before it disappears */
    fun list(ctx: Context): List<Pair<File, Long>> {
        purge(ctx)
        val now = System.currentTimeMillis()
        val files = dir(ctx).listFiles { f -> f.isFile } ?: return emptyList()
        return files.mapNotNull { f ->
            val ts = f.name.substringBefore('_').toLongOrNull() ?: return@mapNotNull null
            f to (ts + WINDOW_MS - now)
        }.sortedBy { it.second }
    }

    fun purge(ctx: Context) {
        val now = System.currentTimeMillis()
        dir(ctx).listFiles()?.forEach { f ->
            val ts = f.name.substringBefore('_').toLongOrNull() ?: now
            if (now - ts >= WINDOW_MS) f.delete()
        }
    }

    fun originalName(file: File): String = file.name.substringAfter('_', file.name)

    fun deleteForever(file: File): Boolean = file.delete()

    /** Puts a file from the bin back into the recordings folder. */
    fun restore(ctx: Context, trashFile: File): File? = runCatching {
        val name = originalName(trashFile)
        val target = Recordings.uniqueFor(ctx, name.removeSuffix(".mp3"), null)
        if (trashFile.renameTo(target)) target else null
    }.getOrNull()

    fun empty(ctx: Context) {
        dir(ctx).listFiles()?.forEach { it.delete() }
    }
}
