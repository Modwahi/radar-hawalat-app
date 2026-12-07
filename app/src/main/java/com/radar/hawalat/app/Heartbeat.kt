package com.radar.hawalat.app

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.PowerManager
import android.os.SystemClock
import com.radar.hawalat.core.StatusText
import kotlin.concurrent.thread

/**
 * مؤشّر الحالة: رسالة واحدة مثبّتة في القناة يعدّلها التطبيق كل 15 دقيقة.
 *
 * نستخدم AlarmManager.setAndAllowWhileIdle بدل WorkManager الدوري، لأن الأخير يتأجل
 * لساعات حين يكون التلفون خاملاً والشاشة مطفأة (Doze)، فيبدو الرادار منقطعاً وهو يعمل.
 * التطبيق المعفى من تحسين البطارية يملك اتصالاً بالشبكة أثناء نافذة المنبّه.
 */
object Heartbeat {
    const val INTERVAL_MS = 15 * 60 * 1000L
    private const val PREFS = "radar_heartbeat"
    private const val K_MSG = "msg_id"
    private const val K_CHAT = "chat"
    private const val K_PINNED = "pinned"
    private const val K_LAST_OK = "last_ok"
    private const val K_ERROR = "error"
    private val lock = Any()

    data class State(val lastOkAt: Long, val error: String, val pinned: Boolean)

    /** يجدول التحديث القادم (يستبدل أي منبّه سابق). */
    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + INTERVAL_MS,
            pendingIntent(ctx),
        )
    }

    /** تحديث فوري في خيط خلفي (عند فتح التطبيق، حفظ الإعدادات، تغيير المفتاح). */
    fun runNow(ctx: Context, done: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        thread(name = "radar-heartbeat") {
            beat(app)
            done?.invoke()
        }
    }

    fun state(ctx: Context): State {
        val p = prefs(ctx)
        return State(p.getLong(K_LAST_OK, 0), p.getString(K_ERROR, "") ?: "", p.getBoolean(K_PINNED, false))
    }

    /** ينفّذ التحديث بشكل متزامن. يُستدعى من خيط خلفي فقط. */
    fun beat(ctx: Context) = synchronized(lock) {
        val s = AppSettings.get(ctx)
        if (!s.isConfigured) return@synchronized
        val p = prefs(ctx)
        val now = System.currentTimeMillis()
        val text = StatusText.build(
            phoneName = s.phoneName,
            health = when {
                ctx.checkSelfPermission(Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED ->
                    StatusText.Health.NO_SMS_PERMISSION
                !s.enabled -> StatusText.Health.PAUSED
                else -> StatusText.Health.OK
            },
            now = now,
            queued = Store.outboxSize(ctx),
            batteryExempt = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName),
            notificationApps = s.notificationApps.size,
            notificationAccess = NotificationSource.hasAccess(ctx),
        )

        // إذا تغيّرت القناة نبدأ رسالة حالة جديدة.
        if (p.getString(K_CHAT, null) != s.chatId) {
            p.edit().remove(K_MSG).putBoolean(K_PINNED, false).putString(K_CHAT, s.chatId).apply()
        }

        var msgId = p.getLong(K_MSG, 0)
        var error = ""
        if (msgId != 0L) {
            val r = TelegramClient.editMessageText(s.token, s.chatId, msgId, text)
            when {
                r.ok || r.description.contains("message is not modified", ignoreCase = true) -> Unit
                r.httpCode == 400 && (r.description.contains("not found", true) || r.description.contains("MESSAGE_ID_INVALID", true)) -> {
                    msgId = 0 // حُذفت الرسالة من القناة: نرسل واحدة جديدة
                }
                else -> error = r.description
            }
        }
        if (msgId == 0L && error.isEmpty()) {
            val r = TelegramClient.sendMessage(s.token, s.chatId, text, html = false, silent = true)
            if (r.ok && r.messageId != 0L) {
                msgId = r.messageId
                p.edit().putLong(K_MSG, msgId).putBoolean(K_PINNED, false).apply()
            } else {
                error = r.description
            }
        }
        if (msgId != 0L && error.isEmpty() && !p.getBoolean(K_PINNED, false)) {
            val r = TelegramClient.pinChatMessage(s.token, s.chatId, msgId)
            if (r.ok) p.edit().putBoolean(K_PINNED, true).apply()
            else error = "تعذّر التثبيت (فعّل للبوت صلاحية تثبيت الرسائل): ${r.description}"
        }
        // الرسالة نفسها تحدّثت حتى لو فشل التثبيت فقط، فنعدّه اتصالاً ناجحاً.
        val updated = error.isEmpty() || error.startsWith("تعذّر التثبيت")
        val editor = p.edit().putString(K_ERROR, error)
        if (updated) editor.putLong(K_LAST_OK, now)
        editor.apply()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun pendingIntent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 0,
        Intent(ctx, HeartbeatReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/** يستقبل منبّه المؤشّر: يجدول التالي، يحدّث الرسالة المثبّتة، ويوقظ الطابور إن بقي فيه شيء. */
class HeartbeatReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        Heartbeat.schedule(app)
        val pending = goAsync()
        thread(name = "radar-heartbeat") {
            try {
                Heartbeat.beat(app)
                StorePresence.sync(app)
                if (Store.outboxSize(app) > 0) SendWorker.schedule(app)
                // فحص التحديثات في الخلفية (مرة كل 6 ساعات) ليظهر الإشعار عند فتح التطبيق.
                if (Updater.shouldAutoCheck(app)) Updater.check(app)
            } finally {
                pending.finish()
            }
        }
    }
}
