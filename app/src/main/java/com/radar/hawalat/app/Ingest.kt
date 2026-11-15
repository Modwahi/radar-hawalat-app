package com.radar.hawalat.app

import android.content.Context
import com.radar.hawalat.core.Classifier
import com.radar.hawalat.core.Decision
import com.radar.hawalat.core.IncomingMessage
import com.radar.hawalat.core.MessageProcessor
import com.radar.hawalat.core.Senders

/**
 * نقطة الدخول الموحّدة لكل المصادر (SMS، وإشعارات التطبيقات).
 * تصنّف وتضع في الطابور فقط — لا تتصل بالشبكة.
 * الرسائل المحجوبة لا يُحفظ نصّها ولا يُكتب في Logcat؛ فقط عدّاد.
 */
object Ingest {

    fun handle(ctx: Context, messages: List<IncomingMessage>) {
        if (messages.isEmpty()) return
        val settings = AppSettings.get(ctx)
        if (!settings.enabled) {
            repeat(messages.size) { Store.incCounter(ctx, "DISABLED") }
            return
        }
        var queued = false
        synchronized(Store.lock) {
            val dedup = Store.loadDedup(ctx)
            val notifDedup = Store.loadNotificationDedup(ctx)
            val processor = MessageProcessor(Classifier(settings.senders), dedup, notifDedup, settings.notificationSendOther)
            for (m in messages) {
                val d = processor.process(m)
                when (d) {
                    is Decision.Send -> {
                        val id = Store.newId()
                        Store.enqueue(ctx, Store.OutboxItem(id, m.source, m.sender, d.category, m.displayBody, m.receivedAt))
                        Store.addLog(ctx, Store.LogEntry(id, m.receivedAt, Senders.displayName(m.sender), d.category, Store.Status.QUEUED, source = m.source))
                        queued = true
                    }
                    is Decision.Drop -> Store.incCounter(ctx, d.category.name)
                    is Decision.Duplicate -> Store.incCounter(ctx, "DUPLICATE")
                }
                // عيّنة محلية لشاشة «آخر الإشعارات الملتقطة» (التكرار لا يُسجَّل مرة ثانية).
                if (m.isNotification && d !is Decision.Duplicate) {
                    Store.addNotificationSample(ctx, Store.NotificationSample(m.receivedAt, m.sender, m.displayBody, d.category, d is Decision.Send))
                }
            }
            Store.saveDedup(ctx, dedup)
            Store.saveNotificationDedup(ctx, notifDedup)
        }
        if (queued) SendWorker.schedule(ctx)
    }
}
