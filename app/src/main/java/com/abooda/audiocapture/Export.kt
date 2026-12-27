package com.abooda.audiocapture

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import java.io.File

/** Optional second copy of a finished recording, in Music or in a folder he picked. */
object Export {
    private const val TAG = "Export"
    const val MUSIC_FOLDER = "Elhelw Audio Recorder"

    fun afterStop(ctx: Context, file: File) {
        when (Settings.saveMode) {
            Settings.SAVE_MUSIC -> copyToMusic(ctx, file)
            Settings.SAVE_CUSTOM -> copyToTree(ctx, file)
        }
    }

    private fun copyToMusic(ctx: Context, file: File): Boolean = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$MUSIC_FOLDER")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        resolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { input -> input.copyTo(out) }
        }
        val done = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
        resolver.update(uri, done, null, null)
        true
    }.onFailure { Log.e(TAG, "music copy failed", it) }.getOrDefault(false)

    private fun copyToTree(ctx: Context, file: File): Boolean = runCatching {
        val tree = Settings.saveTree ?: return false
        val resolver = ctx.contentResolver
        val treeDoc = DocumentsContract.buildDocumentUriUsingTree(
            Uri.parse(tree),
            DocumentsContract.getTreeDocumentId(Uri.parse(tree))
        )
        val doc = DocumentsContract.createDocument(resolver, treeDoc, "audio/mpeg", file.name)
            ?: return false
        resolver.openOutputStream(doc)?.use { out ->
            file.inputStream().use { input -> input.copyTo(out) }
        }
        true
    }.onFailure { Log.e(TAG, "tree copy failed", it) }.getOrDefault(false)
}
