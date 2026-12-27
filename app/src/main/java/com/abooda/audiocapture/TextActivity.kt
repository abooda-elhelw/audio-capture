package com.abooda.audiocapture

import android.os.Bundle
import android.widget.TextView

/** Plain reading screen for the instructions and the privacy policy. */
class TextActivity : BaseActivity() {

    companion object {
        const val EXTRA_KIND = "kind"
        const val KIND_HELP = 0
        const val KIND_PRIVACY = 1
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_text)
        val kind = intent?.getIntExtra(EXTRA_KIND, KIND_HELP) ?: KIND_HELP
        findViewById<TextView>(R.id.title).setText(
            if (kind == KIND_PRIVACY) R.string.privacy else R.string.help
        )
        findViewById<TextView>(R.id.body).setText(
            if (kind == KIND_PRIVACY) R.string.privacy_body else R.string.help_body
        )
        findViewById<android.view.View>(R.id.back).setOnClickListener { finish() }
    }
}
