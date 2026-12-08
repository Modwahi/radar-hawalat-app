package com.radar.hawalat.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * ربط الهاتف بسيرفر المتجر (api.datausf.com) لإعلان حالة الاتصال بالإنترنت ونسبة البطارية:
 * - اتصال WebSocket مباشر (/v1/radar/ws) مع ping كل 30 ثانية (كشف فوري للانقطاع والعودة).
 * - HTTP Heartbeat احتياطي (/v1/radar/heartbeat) عبر AlarmManager كل 60 ثانية لضمان الاستمرار في وضع Doze.
 * - عند إيقاف الإرسال في التطبيق (enabled=false) ينقطع الربط تلقائياً ليتحول المتجر للكاشير الاحتياطي أو اليدوي.
 */
object StorePresence {
    const val ALARM_INTERVAL_MS = 60_000L
    private const val PING_INTERVAL_SEC = 30L
    private const val PREFS = "radar_store_presence"
    private const val K_LAST_OK = "last_ok"
    private const val K_ERROR = "error"
    private const val K_NAME = "device_name"
    private val JSON_MT = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS) // WebSocket stays open
            .writeTimeout(15, TimeUnit.SECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .build()
    }
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "radar-store-ws").apply { isDaemon = true }
    }
    private val lock = Any()

    @Volatile private var ws: WebSocket? = null
    @Volatile private var wsConnected = false
    @Volatile private var activeToken = ""
    @Volatile private var pingTask: ScheduledFuture<*>? = null
    @Volatile private var reconnectTask: ScheduledFuture<*>? = null
    @Volatile private var backoffSec = 5L

    data class State(
        val linked: Boolean,
        val pairStatus: String,
        val wsConnected: Boolean,
        val lastOkAt: Long,
        val deviceName: String,
        val error: String,
    )

    data class CheckResult(
        val ok: Boolean,
        val status: String = "",
        val deviceName: String = "",
        val battery: Int? = null,
        val error: String = "",
    )

    fun state(ctx: Context): State {
        val s = AppSettings.get(ctx)
        val p = prefs(ctx)
        return State(
            linked = s.isStoreLinked,
            pairStatus = s.storePairStatus,
            wsConnected = wsConnected && s.isStoreLinked && s.enabled,
            lastOkAt = p.getLong(K_LAST_OK, 0L),
            deviceName = p.getString(K_NAME, "") ?: "",
            error = p.getString(K_ERROR, "") ?: "",
        )
    }

    /** يزامن حالة الربط مع الإعدادات الحالية: يطلب ربطاً تلقائياً عند عدم وجود مفتاح، أو يشغّل WebSocket + Alarm عند الاعتماد. */
    fun sync(ctx: Context) {
        val app = ctx.applicationContext
        val s = AppSettings.get(app)
        if (!s.enabled) {
            stop(app)
            return
        }
        if (s.storePairStatus == "rejected" && s.storeDeviceToken.isBlank()) {
            stop(app)
            return
        }
        if (s.isStoreLinked) {
            scheduleAlarm(app)
            ensureWebSocket(app)
            return
        }
        // ربط تلقائي: إذا لم يوجد مفتاح بعد أو بانتظار الموافقة -> نرسل طلب الربط أو نفحص الموافقة
        scheduleAlarm(app)
        thread(name = "radar-store-pair") {
            val res = requestOrPollPairSync(app)
            if (res.ok && res.status == "approved") {
                ensureWebSocket(app)
            }
        }
    }

    fun stop(ctx: Context) {
        cancelAlarm(ctx.applicationContext)
        synchronized(lock) {
            activeToken = ""
            wsConnected = false
            pingTask?.cancel(false)
            pingTask = null
            reconnectTask?.cancel(false)
            reconnectTask = null
            try { ws?.close(1000, "stopped") } catch (_: Exception) {}
            ws = null
        }
    }

    /** يجدول نبضة HTTP احتياطية كل 60 ثانية حتى أثناء وضع الخمول Doze. */
    fun scheduleAlarm(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + ALARM_INTERVAL_MS,
            pendingIntent(ctx),
        )
    }

    private fun cancelAlarm(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.cancel(pendingIntent(ctx))
    }

    private fun pendingIntent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 77,
        Intent(ctx, StorePingReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun ensureWebSocket(ctx: Context) {
        val app = ctx.applicationContext
        val s = AppSettings.get(app)
        val tok = s.storeDeviceToken
        if (tok.isBlank() || !s.enabled) {
            stop(app)
            return
        }
        synchronized(lock) {
            if (ws != null && activeToken == tok) return
            try { ws?.close(1000, "reconnect") } catch (_: Exception) {}
            ws = null
            wsConnected = false
            activeToken = tok
            reconnectTask?.cancel(false)
            reconnectTask = null

            val wsBase = s.storeApiUrl.trimEnd('/')
                .replace("https://", "wss://")
                .replace("http://", "ws://")
            val req = Request.Builder()
                .url("$wsBase/v1/radar/ws")
                .header("Authorization", "Bearer $tok")
                .build()

            ws = client.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    synchronized(lock) {
                        if (ws !== webSocket) return
                        wsConnected = true
                        backoffSec = 5L
                        startPingLoop(app, webSocket)
                    }
                    saveOk(app, null)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val j = JSONObject(text)
                        val name = j.optString("name", "").takeIf { it.isNotBlank() }
                        saveOk(app, name)
                    } catch (_: Exception) {
                        saveOk(app, null)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val code = response?.code
                    val err = when (code) {
                        401, 403 -> "مفتاح الجهاز غير صالح ($code)"
                        else -> t.message ?: "انقطع الاتصال (${code ?: "شبكة"})"
                    }
                    onSocketClosed(app, webSocket, err, authError = (code == 401 || code == 403))
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    val authErr = code == 4401
                    val err = if (authErr) "مفتاح الجهاز غير صالح (4401)" else ""
                    onSocketClosed(app, webSocket, err, authError = authErr)
                }
            })
        }
    }

    private fun startPingLoop(app: Context, socket: WebSocket) {
        pingTask?.cancel(false)
        pingTask = scheduler.scheduleAtFixedRate({
            try {
                if (ws !== socket || !wsConnected) return@scheduleAtFixedRate
                val s = AppSettings.get(app)
                if (!s.enabled || !s.isStoreLinked) {
                    stop(app)
                    return@scheduleAtFixedRate
                }
                val payload = buildPayload(app, type = "ping")
                socket.send(payload.toString())
            } catch (_: Exception) {}
        }, 2, PING_INTERVAL_SEC, TimeUnit.SECONDS)
    }

    private fun onSocketClosed(app: Context, socket: WebSocket, error: String, authError: Boolean) {
        synchronized(lock) {
            if (ws !== socket) return
            ws = null
            wsConnected = false
            pingTask?.cancel(false)
            pingTask = null
            if (error.isNotBlank()) saveError(app, error)
            val s = AppSettings.get(app)
            if (!authError && s.enabled && s.isStoreLinked && activeToken == s.storeDeviceToken) {
                val delay = backoffSec
                backoffSec = (backoffSec * 2).coerceAtMost(60L)
                reconnectTask?.cancel(false)
                reconnectTask = scheduler.schedule({ ensureWebSocket(app) }, delay, TimeUnit.SECONDS)
            }
        }
    }

    /** يرسل طلب ربط تلقائي أو يفحص هل تم اعتماد الجهاز من الإدارة (/v1/radar/pair). */
    fun requestOrPollPairSync(ctx: Context): CheckResult {
        val app = ctx.applicationContext
        val s = AppSettings.get(app)
        if (!s.enabled) return CheckResult(false, error = "الإرسال موقوف في التطبيق")

        val bat = batteryPercent(app)
        val j = JSONObject().apply {
            put("pair_id", s.pairId)
            put("name", s.phoneName)
            put("model", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
            put("app_version", appVersion(app))
            if (bat != null) put("battery", bat)
        }
        val url = "${s.storeApiUrl.trimEnd('/')}/v1/radar/pair"
        val req = Request.Builder().url(url).post(j.toString().toRequestBody(JSON_MT)).build()
        return try {
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    val obj = JSONObject(raw)
                    val st = obj.optString("status", "pending")
                    val name = obj.optString("name", "")
                    val newTok = obj.optString("token", "")
                    if (newTok.startsWith("rdr_")) {
                        s.storeDeviceToken = newTok
                    }
                    s.storePairStatus = st
                    if (st == "approved") {
                        saveOk(app, name.takeIf { it.isNotBlank() })
                    } else if (st == "rejected") {
                        saveError(app, "تم رفض هذا الجهاز من الإدارة")
                    } else {
                        saveError(app, "")
                    }
                    CheckResult(true, status = st, deviceName = name, battery = bat)
                } else {
                    val err = "تعذّر طلب الربط (${resp.code})"
                    saveError(app, err)
                    CheckResult(false, battery = bat, error = err)
                }
            }
        } catch (e: Exception) {
            val err = e.message ?: "تعذّر الوصول إلى السيرفر"
            saveError(app, err)
            CheckResult(false, battery = bat, error = err)
        }
    }

    /** يرسل نبضة HTTP فورية (/v1/radar/heartbeat) — يُستدعى من خيط خلفي فقط. */
    fun sendHeartbeatSync(ctx: Context): CheckResult {
        val app = ctx.applicationContext
        val s = AppSettings.get(app)
        val tok = s.storeDeviceToken
        if (tok.isBlank()) return CheckResult(false, error = "لم يتم إدخال مفتاح الجهاز")
        if (!s.enabled) return CheckResult(false, error = "الإرسال موقوف في التطبيق")

        val bat = batteryPercent(app)
        val body = buildPayload(app, type = null).toString().toRequestBody(JSON_MT)
        val url = "${s.storeApiUrl.trimEnd('/')}/v1/radar/heartbeat"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $tok")
            .post(body)
            .build()
        return try {
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    val name = try { JSONObject(raw).optString("name", "") } catch (_: Exception) { "" }
                    saveOk(app, name.takeIf { it.isNotBlank() })
                    CheckResult(true, deviceName = name, battery = bat)
                } else {
                    val err = if (resp.code == 401) "مفتاح الجهاز غير صحيح (401)" else "خطأ من السيرفر (${resp.code})"
                    saveError(app, err)
                    CheckResult(false, battery = bat, error = err)
                }
            }
        } catch (e: Exception) {
            val err = e.message ?: "تعذّر الوصول إلى السيرفر"
            saveError(app, err)
            CheckResult(false, battery = bat, error = err)
        }
    }

    private fun buildPayload(ctx: Context, type: String?): JSONObject {
        val j = JSONObject()
        if (type != null) j.put("type", type)
        batteryPercent(ctx)?.let { j.put("battery", it) }
        j.put("network", networkType(ctx))
        j.put("app_version", appVersion(ctx))
        return j
    }

    fun batteryPercent(ctx: Context): Int? = try {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (pct in 0..100) pct else null
    } catch (_: Exception) { null }

    fun networkType(ctx: Context): String = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        when {
            caps == null -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
            else -> "other"
        }
    } catch (_: Exception) { "unknown" }

    private fun appVersion(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1.7"
    } catch (_: Exception) { "1.7" }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun saveOk(ctx: Context, deviceName: String?) {
        val e = prefs(ctx).edit().putLong(K_LAST_OK, System.currentTimeMillis()).putString(K_ERROR, "")
        if (!deviceName.isNullOrBlank()) e.putString(K_NAME, deviceName)
        e.apply()
    }

    private fun saveError(ctx: Context, error: String) {
        prefs(ctx).edit().putString(K_ERROR, error).apply()
    }
}

/** منبّه احتياطي كل 60 ثانية يضمن بقاء الجهاز متصلاً بالسيرفر حتى أثناء وضع Doze. */
class StorePingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val s = AppSettings.get(app)
        if (!s.enabled) return
        if (s.storePairStatus == "rejected" && s.storeDeviceToken.isBlank()) return
        StorePresence.scheduleAlarm(app)
        val pending = goAsync()
        thread(name = "radar-store-ping") {
            try {
                if (s.isStoreLinked) {
                    StorePresence.sendHeartbeatSync(app)
                    StorePresence.ensureWebSocket(app)
                } else {
                    val res = StorePresence.requestOrPollPairSync(app)
                    if (res.ok && res.status == "approved") {
                        StorePresence.sendHeartbeatSync(app)
                        StorePresence.ensureWebSocket(app)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
