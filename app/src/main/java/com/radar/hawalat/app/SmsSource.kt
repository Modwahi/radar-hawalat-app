package com.radar.hawalat.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.radar.hawalat.core.MessageSource
import com.radar.hawalat.core.SmsAssembler
import com.radar.hawalat.core.SmsPart
import kotlin.concurrent.thread

object SmsSource : MessageSource {
    override val id = "sms"
}

/** يلتقط SMS_RECEIVED، يجمع الأجزاء، ثم يسلّمها لـ Ingest (طابور محلي). لا يرسل للشبكة. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        // وقت الوصول للتلفون = لحظة استلام الـ broadcast (نفس قيمة date في صندوق الوارد).
        val arrivedAt = System.currentTimeMillis()
        val parts = try {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
                ?.filterNotNull()
                ?.map { SmsPart(it.originatingAddress ?: it.displayOriginatingAddress ?: "", it.messageBody ?: "", arrivedAt) }
                .orEmpty()
        } catch (e: Exception) {
            emptyList()
        }
        if (parts.isEmpty()) return
        val messages = SmsAssembler.assemble(parts, SmsSource.id)
        val pending = goAsync()
        thread(name = "radar-ingest") {
            try {
                Ingest.handle(context.applicationContext, messages)
            } finally {
                pending.finish()
            }
        }
    }
}

/** بعد إعادة التشغيل أو تحديث التطبيق: أعد جدولة ما تبقى في الطابور. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val pending = goAsync()
                thread(name = "radar-boot") {
                    try {
                        val app = context.applicationContext
                        Heartbeat.schedule(app) // المنبّهات تُمسح عند إعادة التشغيل
                        Heartbeat.beat(app)
                        StorePresence.sync(app)
                        if (Store.outboxSize(app) > 0) SendWorker.schedule(app)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
