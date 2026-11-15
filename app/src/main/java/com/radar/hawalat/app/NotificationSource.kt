package com.radar.hawalat.app

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.radar.hawalat.core.BankApps
import com.radar.hawalat.core.IncomingMessage
import com.radar.hawalat.core.MessageSource
import kotlin.concurrent.thread

/**
 * المصدر الثاني: يقرأ إشعارات تطبيقات البنوك والمحافظ التي اختارها المستخدم فقط،
 * ويحوّلها إلى IncomingMessage ثم يسلّمها لنفس Ingest (نفس المصنّف والطابور).
 * إشعارات أي تطبيق آخر تُتجاهل فوراً دون قراءة نصها.
 */
class NotificationSource : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val app = applicationContext
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        val n = sbn.notification ?: return
        // ملخص المجموعة يكرّر إشعارات فردية، والإشعارات الدائمة (تقدّم/خدمة) ليست حوالات.
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (sbn.isOngoing) return

        val receivedAt = System.currentTimeMillis()
        thread(name = "radar-notif") {
            val settings = AppSettings.get(app)
            if (pkg !in settings.notificationApps) return@thread
            val messages = extract(app, sbn, n, receivedAt)
            if (messages.isNotEmpty()) Ingest.handle(app, messages)
        }
    }

    override fun onListenerConnected() {
        connectedPrefs(applicationContext).edit().putBoolean(K_CONNECTED, true).apply()
    }

    override fun onListenerDisconnected() {
        connectedPrefs(applicationContext).edit().putBoolean(K_CONNECTED, false).apply()
        // اطلب من النظام إعادة الربط (مثلاً بعد تحديث التطبيق).
        try { requestRebind(ComponentName(applicationContext, NotificationSource::class.java)) } catch (e: Exception) {}
    }

    companion object : MessageSource {
        override val id = IncomingMessage.SOURCE_NOTIFICATION
        private const val K_CONNECTED = "connected"

        private fun connectedPrefs(ctx: Context) = ctx.getSharedPreferences("radar_notif", Context.MODE_PRIVATE)

        /** يحوّل الإشعار إلى رسالة (أو عدة رسائل لنمط «صندوق الوارد» الذي يجمع أكثر من سطر). */
        fun extract(ctx: Context, sbn: StatusBarNotification, n: Notification, receivedAt: Long): List<IncomingMessage> {
            val extras = n.extras ?: return emptyList()
            val label = appLabel(ctx, sbn.packageName)
            val title = (extras.getCharSequence(Notification.EXTRA_TITLE_BIG) ?: extras.getCharSequence(Notification.EXTRA_TITLE))
                ?.toString()?.trim().orEmpty()
            val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.map { it.toString().trim() }?.filter { it.isNotEmpty() }.orEmpty()

            val body = big.ifEmpty { text }
            if (body.isEmpty() && lines.isNotEmpty()) {
                // كل سطر حوالة مستقلة؛ مفتاح التكرار على السطر نفسه لأن الملخص يُعاد نشره كلما وصل جديد.
                return lines.map { line ->
                    IncomingMessage(id, label, line, receivedAt, title = title, dedupKey = "${sbn.packageName}|line|$line")
                }
            }
            if (body.isEmpty() && title.isEmpty()) return emptyList()
            // نفس الإشعار يُعاد نشره عند التحديث: المفتاح + وقت الإشعار (when) + النص يميّزه.
            val key = "${sbn.key}|${n.`when`}|$title|$body"
            return listOf(IncomingMessage(id, label, body, receivedAt, title = title, dedupKey = key))
        }

        fun appLabel(ctx: Context, pkg: String): String = try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) { pkg }

        /** هل منح المستخدم صلاحية قراءة الإشعارات؟ */
        fun hasAccess(ctx: Context): Boolean {
            val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(ctx, NotificationSource::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        fun openAccessSettings(ctx: Context) {
            val i = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        }

        data class AppInfo(val pkg: String, val label: String, val suggested: Boolean)

        /** التطبيقات المثبتة (التي لها أيقونة)، المقترحة أولاً. نستثني تطبيقنا وتطبيق الرسائل الافتراضي. */
        fun installedApps(ctx: Context): List<AppInfo> {
            val pm = ctx.packageManager
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val sms = try { Telephony.Sms.getDefaultSmsPackage(ctx) } catch (e: Exception) { null }
            return pm.queryIntentActivities(launcher, 0)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .distinctBy { it.first }
                .filter { it.first != ctx.packageName && it.first != sms }
                .map { (p, l) -> AppInfo(p, l, BankApps.isLikely(p, l)) }
                .sortedWith(compareBy<AppInfo>({ !it.suggested }, { it.label.lowercase() }))
        }
    }
}
