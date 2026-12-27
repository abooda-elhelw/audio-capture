package com.abooda.audiocapture

import android.content.Context
import java.io.File

/**
 * Deleting a recording removes it at once. The only grace period is the short
 * undo strip in the list: the file is parked as "<name>.deleting" so undo can
 * put it back, and the moment the strip goes away it is gone for good.
 */
object Deletes {
    private const val SUFFIX = ".deleting"

    fun mark(file: File): File? {
        val pending = File(file.parentFile, file.name + SUFFIX)
        if (pending.exists()) pending.delete()
        return if (file.renameTo(pending)) {
            pending
        } else {
            runCatching {
                file.copyTo(pending, overwrite = true)
                file.delete()
                pending
            }.getOrNull()
        }
    }

    fun restore(pending: File): File? {
        return runCatching {
            val dir = pending.parentFile
            if (dir == null) {
                null
            } else {
                val name = pending.name.removeSuffix(SUFFIX)
                val base = name.removeSuffix(".mp3")
                var target = File(dir, name)
                var i = 2
                while (target.exists()) {
                    target = File(dir, "$base ($i).mp3")
                    i++
                }
                if (pending.renameTo(target)) target else null
            }
        }.getOrNull()
    }

    /** true only when the file is really gone from storage */
    fun commit(pending: File): Boolean {
        val ok = runCatching { pending.delete() }.getOrDefault(false)
        return ok || !pending.exists()
    }

    /** Anything left parked from a previous session is deleted on start. */
    fun sweep(ctx: Context) {
        runCatching {
            Recordings.dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(SUFFIX) }
                ?.forEach { it.delete() }
        }
    }
}
