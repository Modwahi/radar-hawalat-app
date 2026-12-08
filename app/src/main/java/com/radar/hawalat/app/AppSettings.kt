package com.radar.hawalat.app

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import com.radar.hawalat.core.Rules
import com.radar.hawalat.core.Senders
import java.io.File

/** الإعدادات محفوظة في EncryptedSharedPreferences (التوكن خصوصاً). */
class AppSettings private constructor(private val prefs: SharedPreferences) {

    var enabled: Boolean
        get() = prefs.getBoolean(K_ENABLED, true)
        set(v) = prefs.edit().putBoolean(K_ENABLED, v).apply()

    var token: String
        get() = prefs.getString(K_TOKEN, "") ?: ""
        set(v) = prefs.edit().putString(K_TOKEN, v.trim()).apply()

    var chatId: String
        get() = prefs.getString(K_CHAT, "") ?: ""
        set(v) = prefs.edit().putString(K_CHAT, v.trim()).apply()

    var phoneName: String
        get() = prefs.getString(K_PHONE, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_PHONE
        set(v) = prefs.edit().putString(K_PHONE, v.trim()).apply()

    var sendersText: String
        get() = prefs.getString(K_SENDERS, null) ?: DEFAULT_SENDERS_TEXT
        set(v) = prefs.edit().putString(K_SENDERS, v).apply()

    val senders: Senders get() = Senders(Senders.parse(sendersText))

    /** حزم تطبيقات البنوك والمحافظ التي تُقرأ إشعاراتها. */
    var notificationApps: Set<String>
        get() = (prefs.getString(K_NOTIF_APPS, "") ?: "").split('\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        set(v) = prefs.edit().putString(K_NOTIF_APPS, v.sorted().joinToString("\n")).apply()

    /** إرسال إشعارات التطبيقات التي لا تطابق إيداعاً أو حوالة (ℹ️). الافتراضي: لا. */
    var notificationSendOther: Boolean
        get() = prefs.getBoolean(K_NOTIF_OTHER, false)
        set(v) = prefs.edit().putBoolean(K_NOTIF_OTHER, v).apply()

    /** مفتاح ربط الجهاز بسيرفر المتجر (rdr_...) لإعلان حالة الاتصال والبطارية. */
    var storeDeviceToken: String
        get() = prefs.getString(K_STORE_TOKEN, "") ?: ""
        set(v) = prefs.edit().putString(K_STORE_TOKEN, v.trim()).apply()

    /** رابط API المتجر (الافتراضي: https://api.datausf.com). */
    var storeApiUrl: String
        get() = prefs.getString(K_STORE_API, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_STORE_API
        set(v) = prefs.edit().putString(K_STORE_API, v.trim()).apply()

    /** معرّف فريد ثابت لهذا التلفون يُستخدم للربط التلقائي بدون نسخ أي مفتاح. */
    val pairId: String
        get() {
            val cur = prefs.getString(K_PAIR_ID, null)
            if (!cur.isNullOrBlank()) return cur
            val gen = java.util.UUID.randomUUID().toString()
            prefs.edit().putString(K_PAIR_ID, gen).apply()
            return gen
        }

    /** حالة الربط التلقائي: "" | "pending" | "approved" | "rejected" */
    var storePairStatus: String
        get() = prefs.getString(K_STORE_PAIR_STATUS, "") ?: ""
        set(v) = prefs.edit().putString(K_STORE_PAIR_STATUS, v.trim()).apply()

    val isStoreLinked: Boolean get() = storeDeviceToken.isNotBlank() && storePairStatus != "pending" && storePairStatus != "rejected"

    val isConfigured: Boolean get() = token.isNotBlank() && chatId.isNotBlank()

    companion object {
        const val DEFAULT_PHONE = "تلفوني"
        const val DEFAULT_STORE_API = "https://api.datausf.com"
        val DEFAULT_SENDERS_TEXT: String = Rules.DEFAULT_SENDERS.joinToString("\n")

        private const val FILE = "radar_secure_settings"
        private const val K_ENABLED = "enabled"
        private const val K_TOKEN = "bot_token"
        private const val K_CHAT = "chat_id"
        private const val K_PHONE = "phone_name"
        private const val K_SENDERS = "senders"
        private const val K_NOTIF_APPS = "notif_apps"
        private const val K_NOTIF_OTHER = "notif_send_other"
        private const val K_STORE_TOKEN = "store_device_token"
        private const val K_STORE_API = "store_api_url"
        private const val K_PAIR_ID = "store_pair_id"
        private const val K_STORE_PAIR_STATUS = "store_pair_status"

        @Volatile private var instance: AppSettings? = null

        fun get(context: Context): AppSettings = instance ?: synchronized(this) {
            instance ?: AppSettings(open(context.applicationContext)).also { instance = it }
        }

        private fun open(ctx: Context): SharedPreferences = try {
            create(ctx)
        } catch (e: Exception) {
            // مفتاح Keystore تالف (يحدث نادراً بعد استرجاع نسخة احتياطية): نعيد إنشاء الملف.
            ctx.deleteSharedPreferences(FILE)
            File(ctx.filesDir.parentFile, "shared_prefs/$FILE.xml").delete()
            create(ctx)
        }

        private fun create(ctx: Context): SharedPreferences = EncryptedSharedPreferences.create(
            FILE,
            MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
            ctx,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }
}
