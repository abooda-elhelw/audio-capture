package com.abooda.audiocapture

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Fmt {
    private val arabic = Locale("ar", "EG")

    fun hms(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    fun ms(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val m = total / 60
        val s = total % 60
        return String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun date(ts: Long): String =
        SimpleDateFormat("d MMMM · h:mm a", arabic).format(Date(ts))

    fun fileNameStamp(ts: Long): String =
        SimpleDateFormat("d MMMM h-mm", arabic).format(Date(ts))
}
