package com.abooda.audiocapture

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle

/**
 * Invisible helper activity: it exists only to ask for the screen-capture consent,
 * because that dialog can only be requested from an activity. No UI, no title, no
 * animation, excluded from recents, and it finishes before the capture starts, so
 * tapping record on the bubble does not open the app.
 */
class ConsentActivity : Activity() {

    companion object {
        private const val RC_CAPTURE = 4001
        private const val RC_MIC = 4002
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { overridePendingTransition(0, 0) }
        if (Level.running) {
            finishNow()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), RC_MIC)
            return
        }
        ask()
    }

    private fun ask() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val started = runCatching {
            startActivityForResult(mpm.createScreenCaptureIntent(), RC_CAPTURE)
        }.isSuccess
        if (!started) finishNow()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        if (requestCode != RC_MIC) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) ask() else finishNow()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != RC_CAPTURE) {
            super.onActivityResult(requestCode, resultCode, data)
            return
        }
        if (resultCode != RESULT_OK || data == null) {
            finishNow()
            return
        }
        val intent = Intent(this, CaptureService::class.java).apply {
            action = CaptureService.ACTION_START
            putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
            putExtra(CaptureService.EXTRA_RESULT_DATA, data)
        }
        // leave the screen first, then start capture: no app UI ever comes forward
        finishNow()
        runCatching { startForegroundService(intent) }
    }

    private fun finishNow() {
        finish()
        runCatching { overridePendingTransition(0, 0) }
    }
}
