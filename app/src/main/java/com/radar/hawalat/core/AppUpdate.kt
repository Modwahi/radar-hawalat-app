package com.radar.hawalat.core

/**
 * منطق التحديث من GitHub Releases (الريبو العام). نقي وقابل للاختبار.
 * الشبكة والتثبيت في app/Updater.kt.
 */
object AppUpdate {
    /** الريبو العام الذي تُنشر فيه الإصدارات. */
    const val REPO = "Modwahi/radar-hawalat-app"
    const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"

    /** معلومات آخر إصدار كما يحتاجها التطبيق. */
    data class Release(
        val versionName: String,
        val apkUrl: String,
        val apkSize: Long,
        /** بصمة SHA-256 للملف إن وُجدت في وصف الإصدار (يكتبها CI). */
        val sha256: String?,
        val notes: String,
        val pageUrl: String,
    )

    /** "v1.4" أو "1.4" ← [1, 4]. أي جزء غير رقمي يُتجاهل. */
    fun parts(v: String): List<Int> =
        v.trim().removePrefix("v").removePrefix("V").split('.', '-', ' ').mapNotNull { it.toIntOrNull() }

    /** موجب إذا كان a أحدث من b. */
    fun compare(a: String, b: String): Int {
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    fun isNewer(latest: String, installed: String) = parts(latest).isNotEmpty() && compare(latest, installed) > 0

    private val SHA_LINE = Regex("""SHA-?256:\s*`?([0-9a-fA-F]{64})`?""")

    fun sha256FromNotes(body: String?): String? = body?.let { SHA_LINE.find(it)?.groupValues?.get(1)?.lowercase() }

    /** ملاحظات الإصدار للعرض: بدون سطر البصمة وبدون أسطر فارغة زائدة. */
    fun cleanNotes(body: String?): String =
        (body ?: "").lines().filterNot { SHA_LINE.containsMatchIn(it) }.joinToString("\n").trim()
}
