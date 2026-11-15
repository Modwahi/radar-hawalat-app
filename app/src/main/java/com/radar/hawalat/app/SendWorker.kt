package com.radar.hawalat.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.radar.hawalat.core.MessageFormatter
import com.radar.hawalat.core.Senders
import java.util.concurrent.TimeUnit

/**
 * يفرّغ الطابور بالترتيب نحو تيليجرام. يعمل فقط مع وجود شبكة، ويعيد المحاولة
 * تلقائياً (exponential backoff). العنصر لا يُحذف إلا بعد ok:true.
 */
class SendWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {

    override fun doWork(): Result {
        val ctx = applicationContext
        val s = AppSettings.get(ctx)
        // بلا توكن أو Chat ID: تبقى الرسائل في الطابور، وحفظ الإعدادات يعيد التشغيل.
        if (!s.isConfigured) return Result.success()

        while (!isStopped) {
            val item = Store.peek(ctx) ?: return Result.success()
            val now = System.currentTimeMillis()
            val html = MessageFormatter.format(item.category, item.sender, item.body, item.receivedAt, s.phoneName, now, item.source)
            var r = TelegramClient.sendMessage(s.token, s.chatId, html, html = true)

            if (!r.ok && r.isMessageError) {
                // تيليجرام رفض هذه الرسالة بعينها (HTML أو طول): نرسلها نصاً عادياً، مقسّمة إن لزم.
                val plain = MessageFormatter.formatPlain(item.category, item.sender, item.body, item.receivedAt, s.phoneName, now, item.source)
                for (chunk in plain.chunked(MAX_LEN)) {
                    r = TelegramClient.sendMessage(s.token, s.chatId, chunk, html = false)
                    if (!r.ok) break
                }
                if (!r.ok && r.isMessageError) {
                    // لا يمكن إرسالها أبداً؛ نزيلها حتى لا تحجز بقية الطابور ونسجّل الفشل.
                    Store.removeFromOutbox(ctx, item.id)
                    Store.updateLog(ctx, item.id, Store.Status.FAILED, error = r.description)
                    continue
                }
            }

            if (r.ok) {
                Store.removeFromOutbox(ctx, item.id)
                Store.updateLog(ctx, item.id, Store.Status.SENT, sentAt = System.currentTimeMillis())
                Store.setLastSent(ctx, Senders.displayName(item.sender), System.currentTimeMillis())
                continue
            }

            // شبكة، أو 429، أو 5xx، أو خطأ إعدادات (توكن/قناة): تبقى في الطابور ونعيد المحاولة لاحقاً.
            Store.bumpAttempts(ctx, item.id)
            Store.updateLog(ctx, item.id, Store.Status.QUEUED, error = r.description)
            return Result.retry()
        }
        return Result.retry()
    }

    override fun getForegroundInfo(): ForegroundInfo {
        // مطلوب فقط للعمل المستعجل على أندرويد 8–11.
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "إرسال الحوالات", NotificationManager.IMPORTANCE_MIN))
        val n = Notification.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("رادار الحوالات")
            .setContentText("جارٍ إرسال الحوالات إلى تيليجرام…")
            .build()
        return ForegroundInfo(NOTIF_ID, n)
    }

    companion object {
        private const val UNIQUE = "radar-send"
        private const val CHANNEL = "radar_send"
        private const val NOTIF_ID = 4201
        private const val MAX_LEN = 4000

        /**
         * جدولة الإرسال فوراً. إن كان هناك عامل ينتظر مهلة backoff طويلة نستبدله (لا ننتظر المهلة)،
         * وإن كان هناك عامل يرسل الآن نُلحق عاملاً بعده حتى لا نقطع إرسالاً جارياً.
         * يُستدعى من خيط خلفي إن كان force=false (يقرأ حالة WorkManager بشكل متزامن).
         */
        fun schedule(ctx: Context, force: Boolean = false) {
            val wm = WorkManager.getInstance(ctx)
            val running = !force && try {
                wm.getWorkInfosForUniqueWork(UNIQUE).get(5, TimeUnit.SECONDS).any { it.state == WorkInfo.State.RUNNING }
            } catch (e: Exception) {
                true // عند الشك: لا نلغي شيئاً، نُلحق فقط
            }
            val req = OneTimeWorkRequestBuilder<SendWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            wm.enqueueUniqueWork(UNIQUE, if (running) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, req)
        }
    }
}
