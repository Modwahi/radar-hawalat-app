package com.radar.hawalat.app

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Parcelable
import android.provider.Settings
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.radar.hawalat.core.BankApps
import com.radar.hawalat.core.Category
import com.radar.hawalat.core.IncomingMessage
import com.radar.hawalat.core.MessageSource
import kotlin.concurrent.thread

/**
 * المصدر الثاني: يقرأ إشعارات تطبيقات البنوك والمحافظ التي اختارها المستخدم فقط،
 * ويحوّلها إلى IncomingMessage ثم يسلّمها لنفس Ingest (نفس المصنّف والطابور).
 * من التطبيقات غير المختارة لا يُقرأ أي نص؛ يُسجَّل فقط اسم الحزمة ووقت آخر إشعار (للتشخيص).
 */
class NotificationSource : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val app = applicationContext
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        val n = sbn.notification ?: return
        val receivedAt = System.currentTimeMillis()
        noteSeen(app, pkg, receivedAt)

        thread(name = "radar-notif") {
            val settings = AppSettings.get(app)
            if (pkg !in settings.notificationApps) return@thread
            val label = appLabel(app, pkg)
            // إشعار دائم (تقدّم/خدمة) ليس حوالة.
            if (sbn.isOngoing) {
                skipSample(app, label, receivedAt, "تجاهل: إشعار دائم (ليس رسالة)")
                return@thread
            }
            val messages = extract(app, sbn, n, receivedAt)
            if (messages.isEmpty()) {
                skipSample(app, label, receivedAt, "تجاهل: إشعار بلا نص")
                return@thread
            }
            // ملخص المجموعة يكرّر نص الإشعار الفردي (بأي ترتيب وصلا)، والتطبيقات تعيد نشر نفس الإشعار:
            // نفس النص من نفس التطبيق خلال 10 دقائق يُعالَج مرة واحدة.
            val fresh = messages.filter { rememberText(pkg, it.body, receivedAt) }
            if (fresh.isEmpty()) return@thread
            Ingest.handle(app, fresh)
        }
    }

    override fun onListenerConnected() {
        prefs(applicationContext).edit().putBoolean(K_CONNECTED, true).putLong(K_CONNECTED_AT, System.currentTimeMillis()).apply()
        StorePresence.sync(applicationContext)
    }

    override fun onListenerDisconnected() {
        prefs(applicationContext).edit().putBoolean(K_CONNECTED, false).apply()
        rebind(applicationContext)
    }

    companion object : MessageSource {
        override val id = IncomingMessage.SOURCE_NOTIFICATION
        private const val K_CONNECTED = "connected"
        private const val K_CONNECTED_AT = "connected_at"
        private const val K_LAST_ANY = "last_any"
        private const val K_RECENT = "recent_pkgs"
        private const val RECENT_MAX = 15

        private fun prefs(ctx: Context) = ctx.getSharedPreferences("radar_notif", Context.MODE_PRIVATE)

        /** نصوص أُرسلت مؤخراً لكل تطبيق — لتجاهل ملخص المجموعة المكرر (في الذاكرة فقط، 10 دقائق). */
        private val recentTexts = LinkedHashMap<String, Long>()

        @Synchronized
        private fun rememberText(pkg: String, text: String, now: Long): Boolean {
            val it = recentTexts.entries.iterator()
            while (it.hasNext()) if (now - it.next().value > 10 * 60_000) it.remove()
            val k = "$pkg|${text.trim()}"
            val isNew = k !in recentTexts
            recentTexts[k] = now
            return isNew
        }

        /** للتشخيص: متى وصل آخر إشعار (من أي تطبيق)، وما آخر التطبيقات التي أرسلت إشعارات (الأسماء فقط). */
        private fun noteSeen(ctx: Context, pkg: String, at: Long) {
            val p = prefs(ctx)
            val recent = (listOf(pkg) + (p.getString(K_RECENT, "") ?: "").split('\n').filter { it.isNotBlank() && it != pkg }).take(RECENT_MAX)
            p.edit().putLong(K_LAST_ANY, at).putString(K_RECENT, recent.joinToString("\n")).apply()
        }

        private fun skipSample(ctx: Context, label: String, at: Long, note: String) =
            Store.addNotificationSample(ctx, Store.NotificationSample(at, label, "", Category.OTHER, sent = false, note = note))

        data class Diagnostics(val connected: Boolean, val connectedAt: Long, val lastAnyAt: Long, val recentPackages: List<String>)

        fun diagnostics(ctx: Context): Diagnostics {
            val p = prefs(ctx)
            return Diagnostics(
                p.getBoolean(K_CONNECTED, false), p.getLong(K_CONNECTED_AT, 0), p.getLong(K_LAST_ANY, 0),
                (p.getString(K_RECENT, "") ?: "").split('\n').filter { it.isNotBlank() },
            )
        }

        /** يطلب من النظام إعادة ربط الخدمة (تتوقف أحياناً بعد تحديث التطبيق على بعض الأجهزة). */
        fun rebind(ctx: Context) {
            try { NotificationListenerService.requestRebind(ComponentName(ctx, NotificationSource::class.java)) } catch (e: Exception) {}
        }

        /** إعادة تشغيل قسرية: تعطيل المكوّن وتفعيله يجبر النظام على ربطه من جديد. */
        fun restart(ctx: Context) {
            val pm = ctx.packageManager
            val c = ComponentName(ctx, NotificationSource::class.java)
            pm.setComponentEnabledSetting(c, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            pm.setComponentEnabledSetting(c, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            rebind(ctx)
        }

        /** يحوّل الإشعار إلى رسالة (أو عدة رسائل لنمط «صندوق الوارد» أو «المحادثة»). */
        fun extract(ctx: Context, sbn: StatusBarNotification, n: Notification, receivedAt: Long): List<IncomingMessage> {
            val extras = n.extras ?: return emptyList()
            val label = appLabel(ctx, sbn.packageName)
            val title = (extras.getCharSequence(Notification.EXTRA_TITLE_BIG) ?: extras.getCharSequence(Notification.EXTRA_TITLE))
                ?.toString()?.trim().orEmpty()
            val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.map { it.toString().trim() }?.filter { it.isNotEmpty() }.orEmpty()
            val messages = messagingStyleTexts(extras)

            val body = big.ifEmpty { text }
            // نمط المحادثة (MessagingStyle): كل رسالة مستقلة.
            if (messages.isNotEmpty() && (body.isEmpty() || messages.size > 1)) {
                return messages.map { m ->
                    IncomingMessage(id, label, m, receivedAt, title = title, dedupKey = "${sbn.packageName}|msg|$m")
                }
            }
            // نمط صندوق الوارد: كل سطر حوالة مستقلة؛ المفتاح على السطر لأن الملخص يُعاد نشره كلما وصل جديد.
            if (body.isEmpty() && lines.isNotEmpty()) {
                return lines.map { line ->
                    IncomingMessage(id, label, line, receivedAt, title = title, dedupKey = "${sbn.packageName}|line|$line")
                }
            }
            if (body.isEmpty() && title.isEmpty()) return emptyList()
            // نفس الإشعار يُعاد نشره عند التحديث: المفتاح + وقت الإشعار (when) + النص يميّزه.
            val key = "${sbn.key}|${n.`when`}|$title|$body"
            return listOf(IncomingMessage(id, label, body.ifEmpty { title }, receivedAt, title = if (body.isEmpty()) "" else title, dedupKey = key))
        }

        @Suppress("DEPRECATION")
        private fun messagingStyleTexts(extras: Bundle): List<String> {
            val arr: Array<Parcelable>? = try { extras.getParcelableArray(Notification.EXTRA_MESSAGES) } catch (e: Exception) { null }
            return arr.orEmpty().mapNotNull { (it as? Bundle)?.getCharSequence("text")?.toString()?.trim() }.filter { it.isNotEmpty() }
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
            val recent = diagnostics(ctx).recentPackages.toSet()
            return pm.queryIntentActivities(launcher, 0)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .distinctBy { it.first }
                .filter { it.first != ctx.packageName && it.first != sms }
                .map { (p, l) -> AppInfo(p, l, BankApps.isLikely(p, l) || (p in recent && BankApps.isLikely(p, l))) }
                .sortedWith(compareBy<AppInfo>({ !it.suggested }, { it.label.lowercase() }))
        }
    }
}
