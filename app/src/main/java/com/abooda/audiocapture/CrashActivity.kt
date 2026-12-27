package com.abooda.audiocapture

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/** Shown instead of a silent close: says where the crash report was written. */
class CrashActivity : Activity() {

    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_SUMMARY = "summary"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent?.getStringExtra(EXTRA_PATH).orEmpty()
        val summary = intent?.getStringExtra(EXTRA_SUMMARY).orEmpty()
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0E13"))
            setPadding(dp(24), dp(48), dp(24), dp(24))
            gravity = Gravity.CENTER_VERTICAL
        }

        fun label(text: String, size: Float, color: String, bold: Boolean = false) = TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(Color.parseColor(color))
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setLineSpacing(dp(4).toFloat(), 1f)
        }

        root.addView(label("التطبيق وقف", 22f, "#F2F5F9", true))
        root.addView(label(
            "حصل خطأ غير متوقع، والتقرير اتحفظ في الملف ده عشان نعرف السبب:",
            14f, "#8B96A8"
        ).apply { setPadding(0, dp(14), 0, 0) })

        val box = TextView(this).apply {
            text = if (path.isEmpty()) "مقدرتش أكتب الملف، جرّب تاني." else path
            textSize = 13f
            setTextColor(Color.parseColor("#EDF1F7"))
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#161E29"))
                setStroke(dp(1), Color.parseColor("#263040"))
            }
        }
        root.addView(box, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(14) })

        root.addView(label(
            "افتح مدير الملفات ← Download ← Elhelw Audio Recorder، وابعت الملف.",
            13f, "#8B96A8"
        ).apply { setPadding(0, dp(14), 0, 0) })

        if (summary.isNotEmpty()) {
            root.addView(label(summary, 11f, "#93A0B3").apply { setPadding(0, dp(14), 0, 0) })
        }

        val close = TextView(this).apply {
            text = "قفل"
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#FF4D5E"))
            }
            setOnClickListener { finish() }
        }
        root.addView(close, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
        ).apply { topMargin = dp(24) })

        setContentView(root)
    }
}
