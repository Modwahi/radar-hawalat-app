package com.radar.hawalat.app

import android.content.Context
import android.util.AtomicFile
import com.radar.hawalat.core.Category
import com.radar.hawalat.core.DuplicateFilter
import com.radar.hawalat.core.IncomingMessage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * تخزين محلي دائم بملفات JSON صغيرة مكتوبة بشكل ذرّي (AtomicFile).
 * كل العمليات تحت قفل واحد لأن الـ Receiver والـ Worker يعملان في نفس العملية.
 *
 * - outbox.json : طابور الرسائل المنتظرة للإرسال (يُحذف العنصر فقط بعد ok:true).
 * - log.json    : آخر 100 عملية إرسال (بلا نص الرسالة).
 * - dedup.txt   : بصمات SHA-256 لآخر الرسائل (بلا نص) لمنع التكرار الحرفي.
 * - stats       : عدّادات للرسائل المحجوبة (بلا نص).
 */
object Store {
    val lock = Any()

    data class OutboxItem(
        val id: String,
        val source: String,
        val sender: String,
        val category: Category,
        val body: String,
        val receivedAt: Long,
        val attempts: Int = 0,
    ) {
        fun toJson() = JSONObject().put("id", id).put("source", source).put("sender", sender)
            .put("category", category.name).put("body", body).put("receivedAt", receivedAt).put("attempts", attempts)

        companion object {
            fun fromJson(o: JSONObject) = OutboxItem(
                o.getString("id"), o.optString("source", "sms"), o.getString("sender"),
                Category.valueOf(o.getString("category")), o.getString("body"), o.getLong("receivedAt"), o.optInt("attempts", 0),
            )
        }
    }

    enum class Status(val labelAr: String) { QUEUED("في الطابور"), SENT("أُرسلت"), FAILED("فشلت") }

    data class LogEntry(
        val id: String,
        val receivedAt: Long,
        val senderName: String,
        val category: Category,
        val status: Status,
        val sentAt: Long = 0,
        val error: String = "",
        val source: String = IncomingMessage.SOURCE_SMS,
    ) {
        val isNotification get() = source == IncomingMessage.SOURCE_NOTIFICATION

        fun toJson() = JSONObject().put("id", id).put("receivedAt", receivedAt).put("senderName", senderName)
            .put("category", category.name).put("status", status.name).put("sentAt", sentAt).put("error", error)
            .put("source", source)

        companion object {
            fun fromJson(o: JSONObject) = LogEntry(
                o.getString("id"), o.getLong("receivedAt"), o.getString("senderName"), Category.valueOf(o.getString("category")),
                Status.valueOf(o.getString("status")), o.optLong("sentAt"), o.optString("error"),
                o.optString("source", IncomingMessage.SOURCE_SMS),
            )
        }
    }

    const val LOG_MAX = 100

    // ---------------- outbox ----------------
    fun newId(): String = UUID.randomUUID().toString()

    fun outbox(ctx: Context): List<OutboxItem> = synchronized(lock) {
        readArray(ctx, "outbox.json").map { OutboxItem.fromJson(it) }
    }

    fun outboxSize(ctx: Context): Int = outbox(ctx).size

    fun enqueue(ctx: Context, item: OutboxItem) = synchronized(lock) {
        writeArray(ctx, "outbox.json", outbox(ctx).map { it.toJson() } + item.toJson())
    }

    fun peek(ctx: Context): OutboxItem? = outbox(ctx).firstOrNull()

    fun removeFromOutbox(ctx: Context, id: String) = synchronized(lock) {
        writeArray(ctx, "outbox.json", outbox(ctx).filter { it.id != id }.map { it.toJson() })
    }

    fun bumpAttempts(ctx: Context, id: String) = synchronized(lock) {
        writeArray(ctx, "outbox.json", outbox(ctx).map { if (it.id == id) it.copy(attempts = it.attempts + 1) else it }.map { it.toJson() })
    }

    // ---------------- log ----------------
    fun log(ctx: Context): List<LogEntry> = synchronized(lock) {
        readArray(ctx, "log.json").map { LogEntry.fromJson(it) }
    }

    fun addLog(ctx: Context, e: LogEntry) = synchronized(lock) {
        writeArray(ctx, "log.json", (listOf(e) + log(ctx)).take(LOG_MAX).map { it.toJson() })
    }

    fun updateLog(ctx: Context, id: String, status: Status, sentAt: Long = 0, error: String = "") = synchronized(lock) {
        writeArray(ctx, "log.json", log(ctx).map {
            if (it.id == id) it.copy(status = status, sentAt = if (sentAt > 0) sentAt else it.sentAt, error = error) else it
        }.map { it.toJson() })
    }

    // ---------------- dedup ----------------
    fun loadDedup(ctx: Context): DuplicateFilter = synchronized(lock) {
        DuplicateFilter().apply { load(readText(ctx, "dedup.txt")) }
    }

    fun saveDedup(ctx: Context, f: DuplicateFilter) = synchronized(lock) { writeText(ctx, "dedup.txt", f.dump()) }

    fun loadNotificationDedup(ctx: Context): DuplicateFilter = synchronized(lock) {
        DuplicateFilter(DuplicateFilter.ONE_DAY).apply { load(readText(ctx, "dedup_notif.txt")) }
    }

    fun saveNotificationDedup(ctx: Context, f: DuplicateFilter) = synchronized(lock) { writeText(ctx, "dedup_notif.txt", f.dump()) }

    // ---------------- آخر إشعارات التطبيقات (للعرض المحلي فقط) ----------------
    /**
     * آخر 40 إشعاراً من التطبيقات المختارة مع تصنيفها، لمساعدة المستخدم على ضبط القواعد.
     * محلية فقط ولا تُرسل. نص رموز التحقق لا يُحفظ أبداً.
     */
    data class NotificationSample(
        val at: Long, val app: String, val text: String, val category: Category, val sent: Boolean,
        /** سبب التجاهل قبل التصنيف (إشعار دائم/بلا نص)، فارغ إن صُنّف عادياً. */
        val note: String = "",
    )

    private const val SAMPLES_MAX = 40

    fun addNotificationSample(ctx: Context, s: NotificationSample) = synchronized(lock) {
        val o = JSONObject().put("at", s.at).put("app", s.app).put("category", s.category.name).put("sent", s.sent)
            .put("text", if (s.category == Category.BLOCK_SECRET) "" else s.text).put("note", s.note)
        writeArray(ctx, "notif_samples.json", (listOf(o) + readArray(ctx, "notif_samples.json")).take(SAMPLES_MAX))
    }

    fun notificationSamples(ctx: Context): List<NotificationSample> = synchronized(lock) {
        readArray(ctx, "notif_samples.json").map {
            NotificationSample(
                it.getLong("at"), it.getString("app"), it.optString("text"), Category.valueOf(it.getString("category")),
                it.optBoolean("sent"), it.optString("note"),
            )
        }
    }

    fun clearNotificationSamples(ctx: Context) = synchronized(lock) { writeArray(ctx, "notif_samples.json", emptyList()) }

    // ---------------- stats ----------------
    private fun stats(ctx: Context) = ctx.getSharedPreferences("radar_stats", Context.MODE_PRIVATE)

    fun incCounter(ctx: Context, name: String) = synchronized(lock) {
        val p = stats(ctx); p.edit().putInt(name, p.getInt(name, 0) + 1).apply()
    }

    fun counter(ctx: Context, name: String): Int = stats(ctx).getInt(name, 0)

    /** مجموع الرسائل المحجوبة (رموز + خصومات + مرسلون غير ماليين). */
    fun blockedTotal(ctx: Context): Int =
        listOf(Category.BLOCK_SECRET, Category.BLOCK_DEBIT, Category.IGNORE, Category.OTHER).sumOf { counter(ctx, it.name) }

    fun resetCounters(ctx: Context) = synchronized(lock) {
        val p = stats(ctx)
        val e = p.edit()
        listOf(Category.BLOCK_SECRET, Category.BLOCK_DEBIT, Category.IGNORE, Category.OTHER).forEach { e.remove(it.name) }
        e.remove("DUPLICATE").remove("DISABLED").apply()
    }

    fun setLastSent(ctx: Context, senderName: String, at: Long) =
        stats(ctx).edit().putString("last_sent_name", senderName).putLong("last_sent_at", at).apply()

    fun lastSent(ctx: Context): Pair<String, Long>? {
        val p = stats(ctx); val at = p.getLong("last_sent_at", 0)
        return if (at == 0L) null else (p.getString("last_sent_name", "") ?: "") to at
    }

    // ---------------- io ----------------
    private fun file(ctx: Context, name: String) = AtomicFile(File(ctx.filesDir, name))

    private fun readText(ctx: Context, name: String): String? = try {
        String(file(ctx, name).readFully(), Charsets.UTF_8)
    } catch (e: java.io.FileNotFoundException) { null }

    private fun writeText(ctx: Context, name: String, text: String) {
        val f = file(ctx, name)
        val out = f.startWrite()
        try {
            out.write(text.toByteArray(Charsets.UTF_8)); f.finishWrite(out)
        } catch (e: Exception) { f.failWrite(out); throw e }
    }

    private fun readArray(ctx: Context, name: String): List<JSONObject> {
        val t = readText(ctx, name) ?: return emptyList()
        return try {
            val a = JSONArray(t); (0 until a.length()).map { a.getJSONObject(it) }
        } catch (e: Exception) { emptyList() }
    }

    private fun writeArray(ctx: Context, name: String, items: List<JSONObject>) =
        writeText(ctx, name, JSONArray(items).toString())
}
