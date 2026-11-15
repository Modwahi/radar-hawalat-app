package com.radar.hawalat.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.radar.hawalat.core.AppUpdate
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * التحديث من داخل التطبيق: يسأل GitHub عن آخر إصدار في الريبو العام، ينزّل ملف APK،
 * يتحقق من البصمة ومن أنه نفس التطبيق وأحدث، ثم يسلّمه لمثبّت أندرويد.
 * أندرويد نفسه يرفض أي ملف غير موقّع بنفس مفتاح التطبيق المثبّت.
 */
object Updater {
    private const val PREFS = "radar_update"
    private const val K_LAST_CHECK = "last_check"
    private const val K_LATEST_NAME = "latest_name"
    private const val K_LATEST_URL = "latest_url"
    private const val K_LATEST_SIZE = "latest_size"
    private const val K_LATEST_SHA = "latest_sha"
    private const val K_LATEST_NOTES = "latest_notes"
    private const val K_LATEST_PAGE = "latest_page"
    private const val K_INSTALL_ERROR = "install_error"

    /** الفحص التلقائي لا يتكرر أكثر من هذا. */
    const val AUTO_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L

    sealed class CheckResult {
        data class Available(val release: AppUpdate.Release) : CheckResult()
        object UpToDate : CheckResult()
        data class Failed(val reason: String) : CheckResult()
    }

    fun installedVersion(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"
    } catch (e: Exception) { "0" }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** آخر إصدار أحدث معروف (من آخر فحص)، أو null. */
    fun knownUpdate(ctx: Context): AppUpdate.Release? {
        val p = prefs(ctx)
        val name = p.getString(K_LATEST_NAME, null) ?: return null
        if (!AppUpdate.isNewer(name, installedVersion(ctx))) return null
        return AppUpdate.Release(
            name, p.getString(K_LATEST_URL, "") ?: "", p.getLong(K_LATEST_SIZE, 0),
            p.getString(K_LATEST_SHA, null), p.getString(K_LATEST_NOTES, "") ?: "", p.getString(K_LATEST_PAGE, "") ?: "",
        )
    }

    fun shouldAutoCheck(ctx: Context) =
        System.currentTimeMillis() - prefs(ctx).getLong(K_LAST_CHECK, 0) > AUTO_CHECK_INTERVAL_MS

    /** يسأل GitHub عن آخر إصدار. يُستدعى من خيط خلفي. */
    fun check(ctx: Context): CheckResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(AppUpdate.LATEST_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 20_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "radar-hawalat-android")
            }
            val code = conn.responseCode
            if (code == 404) return CheckResult.Failed("لا توجد إصدارات منشورة بعد")
            if (code != 200) return CheckResult.Failed("GitHub: HTTP $code")
            val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = o.optString("tag_name")
            val assets = o.optJSONArray("assets")
            var apkUrl = ""; var size = 0L
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) {
                    apkUrl = a.optString("browser_download_url"); size = a.optLong("size"); break
                }
            }
            prefs(ctx).edit().putLong(K_LAST_CHECK, System.currentTimeMillis()).apply()
            if (tag.isBlank() || apkUrl.isBlank()) return CheckResult.Failed("الإصدار لا يحتوي ملف APK")
            val body = o.optString("body")
            val release = AppUpdate.Release(
                versionName = tag.removePrefix("v"),
                apkUrl = apkUrl,
                apkSize = size,
                sha256 = AppUpdate.sha256FromNotes(body),
                notes = AppUpdate.cleanNotes(body),
                pageUrl = o.optString("html_url"),
            )
            prefs(ctx).edit()
                .putString(K_LATEST_NAME, release.versionName).putString(K_LATEST_URL, release.apkUrl)
                .putLong(K_LATEST_SIZE, release.apkSize).putString(K_LATEST_SHA, release.sha256)
                .putString(K_LATEST_NOTES, release.notes).putString(K_LATEST_PAGE, release.pageUrl)
                .apply()
            if (AppUpdate.isNewer(release.versionName, installedVersion(ctx))) CheckResult.Available(release) else CheckResult.UpToDate
        } catch (e: IOException) {
            CheckResult.Failed("لا يوجد اتصال بالإنترنت")
        } catch (e: Exception) {
            CheckResult.Failed("تعذّر الفحص: ${e.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }

    /** هل سمح المستخدم لهذا التطبيق بتثبيت التحديثات؟ */
    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /**
     * ينزّل الملف ويتحقق منه. progress(0..100). يُستدعى من خيط خلفي.
     * يرجع الملف الجاهز، أو يرمي استثناء برسالة عربية.
     */
    fun download(ctx: Context, r: AppUpdate.Release, progress: (Int) -> Unit): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "radar-hawalat-v${r.versionName}.apk")
        val md = MessageDigest.getInstance("SHA-256")
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(r.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "radar-hawalat-android")
            }
            if (conn.responseCode != 200) throw IOException("فشل التنزيل: HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: r.apkSize
            conn.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L; var last = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n); md.update(buf, 0, n); done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt().coerceIn(0, 100)
                            if (pct != last) { last = pct; progress(pct) }
                        }
                    }
                }
            }
        } catch (e: IOException) {
            out.delete()
            throw IOException(e.message?.takeIf { it.startsWith("فشل") } ?: "انقطع التنزيل — تأكد من الإنترنت وحاول مرة أخرى")
        } finally {
            conn?.disconnect()
        }

        val sha = md.digest().joinToString("") { "%02x".format(it) }
        if (r.sha256 != null && sha != r.sha256) { out.delete(); throw IOException("بصمة الملف لا تطابق — لن يُثبَّت") }

        @Suppress("DEPRECATION")
        val info = ctx.packageManager.getPackageArchiveInfo(out.path, 0)
            ?: run { out.delete(); throw IOException("الملف المنزّل تالف") }
        if (info.packageName != ctx.packageName) { out.delete(); throw IOException("الملف ليس لهذا التطبيق") }
        if (!AppUpdate.isNewer(info.versionName ?: "0", installedVersion(ctx))) { out.delete(); throw IOException("الملف ليس أحدث من النسخة المثبتة") }
        return out
    }

    /** يسلّم الملف لمثبّت أندرويد (PackageInstaller). أندرويد يعرض شاشة التأكيد. */
    fun install(ctx: Context, apk: File) {
        prefs(ctx).edit().remove(K_INSTALL_ERROR).apply()
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("radar-hawalat.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(ctx, id, Intent(ctx, UpdateInstallReceiver::class.java), flags)
            session.commit(pi.intentSender)
        }
    }

    fun installError(ctx: Context): String? = prefs(ctx).getString(K_INSTALL_ERROR, null)

    internal fun setInstallError(ctx: Context, msg: String?) =
        prefs(ctx).edit().putString(K_INSTALL_ERROR, msg).apply()
}

/** يستقبل نتيجة التثبيت من أندرويد: يعرض شاشة التأكيد، أو يحفظ سبب الفشل. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { context.startActivity(it) }
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.setInstallError(context, null)
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.setInstallError(context, "أُلغي التثبيت")
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "رمز $status"
                Updater.setInstallError(
                    context,
                    if (status == PackageInstaller.STATUS_FAILURE_CONFLICT || status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE)
                        "تعارض في التوقيع — هذا الملف ليس من نفس مصدر التطبيق ($msg)"
                    else "فشل التثبيت: $msg",
                )
            }
        }
    }
}
