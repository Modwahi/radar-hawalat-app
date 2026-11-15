package com.radar.hawalat.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object MessageFormatter {
    val ADEN: ZoneId = ZoneId.of("Asia/Aden")
    const val LATE_THRESHOLD_MS = 5 * 60 * 1000L
    const val LATE_NOTE = "⏳ أُرسلت متأخرة"
    /** مصدر الرسالة يظهر بجانب اسم الجهة في القناة. */
    const val APP_TAG = "🔔 تطبيق"
    const val SMS_TAG = "📩 SMS"

    fun sourceTag(source: String) = if (source == IncomingMessage.SOURCE_NOTIFICATION) APP_TAG else SMS_TAG

    private val TIME = DateTimeFormatter.ofPattern("hh:mm", Locale.US)
    private val DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.US)

    fun escapeHtml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /** "08:23 م" بتوقيت عدن. */
    fun formatClock(epochMillis: Long): String {
        val t = Instant.ofEpochMilli(epochMillis).atZone(ADEN)
        return "${TIME.format(t)} ${if (t.hour < 12) "ص" else "م"}"
    }

    fun formatDate(epochMillis: Long): String = DATE.format(Instant.ofEpochMilli(epochMillis).atZone(ADEN))

    /** "اليوم" / "أمس" / التاريخ — حسب توقيت عدن. */
    fun dayLabel(epochMillis: Long, now: Long): String {
        val d = Instant.ofEpochMilli(epochMillis).atZone(ADEN).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(ADEN).toLocalDate()
        return when (d) {
            today -> "اليوم"
            today.minusDays(1) -> "أمس"
            else -> DATE.format(d)
        }
    }

    fun sameDay(a: Long, b: Long): Boolean =
        Instant.ofEpochMilli(a).atZone(ADEN).toLocalDate() == Instant.ofEpochMilli(b).atZone(ADEN).toLocalDate()

    /** "منذ 3 د" / "منذ ساعتين" … لعرض حداثة آخر اتصال. */
    fun ago(epochMillis: Long, now: Long): String {
        val m = ((now - epochMillis) / 60_000).coerceAtLeast(0)
        return when {
            m < 1 -> "الآن"
            m < 60 -> "منذ $m د"
            m < 24 * 60 -> "منذ ${m / 60} س"
            else -> "منذ ${m / (24 * 60)} يوم"
        }
    }

    /** "08:23 م · 01/11/2026" بتوقيت عدن وبصيغة 12 ساعة. */
    fun formatTime(epochMillis: Long): String {
        val t = Instant.ofEpochMilli(epochMillis).atZone(ADEN)
        val ampm = if (t.hour < 12) "ص" else "م"
        return "${TIME.format(t)} $ampm · ${DATE.format(t)}"
    }

    fun format(
        category: Category,
        sender: String,
        body: String,
        receivedAt: Long,
        phoneName: String,
        sendingAt: Long = receivedAt,
        source: String = IncomingMessage.SOURCE_SMS,
    ): String {
        val sb = StringBuilder()
        sb.append(category.emoji).append(" <b>").append(escapeHtml(Senders.displayName(sender))).append("</b>")
        sb.append(" · ").append(sourceTag(source)).append("\n")
        sb.append("<blockquote>").append(escapeHtml(body)).append("</blockquote>\n")
        sb.append("🕘 ").append(formatTime(receivedAt)).append(" · 📱 ").append(escapeHtml(phoneName))
        if (sendingAt - receivedAt > LATE_THRESHOLD_MS) sb.append("\n").append(LATE_NOTE)
        return sb.toString()
    }

    /** نسخة نصية بلا HTML تُستخدم فقط إذا رفض تيليجرام الـ HTML لرسالة بعينها. */
    fun formatPlain(
        category: Category, sender: String, body: String, receivedAt: Long, phoneName: String, sendingAt: Long,
        source: String = IncomingMessage.SOURCE_SMS,
    ): String {
        val sb = StringBuilder()
        sb.append(category.emoji).append(' ').append(Senders.displayName(sender))
        sb.append(" · ").append(sourceTag(source)).append('\n')
        sb.append(body).append('\n')
        sb.append("🕘 ").append(formatTime(receivedAt)).append(" · 📱 ").append(phoneName)
        if (sendingAt - receivedAt > LATE_THRESHOLD_MS) sb.append('\n').append(LATE_NOTE)
        return sb.toString()
    }
}
