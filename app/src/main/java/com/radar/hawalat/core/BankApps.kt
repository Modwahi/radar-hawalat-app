package com.radar.hawalat.core

/** اقتراح تطبيقات البنوك والمحافظ من بين التطبيقات المثبتة (اقتراح فقط — المستخدم يختار). */
object BankApps {
    private val KEYWORDS = listOf(
        // لاتينية: في اسم الحزمة أو اسم التطبيق
        "kuraimi", "kurimi", "jaib", "floosak", "mfloos", "onecash", "one.cash", "jawali", "bcash", "cash",
        "wallet", "bank", "tamkeen", "adencash", "mahfathati", "qutaibi", "qtb", "shamil", "ykb", "cacbank",
        "bindowal", "shumul", "tadhamon", "amjaad", "alsalam", "busairi", "grosh", "alinma", "najm", "emtiaz",
        "tahweel", "hitar", "morisi", "akwa", "dadeah", "mumayaz", "tawseel", "hbfast", "exchange", "yemen",
        // عربية: في اسم التطبيق
        "محفظ", "بنك", "مصرف", "كاش", "فلوس", "كريمي", "جيب", "جوالي", "صراف", "تحويل", "شلن", "تمكين",
    )

    /** تطبيقات معروفة يجب ألا تُقترح حتى لو طابقت كلمة (مثلاً «cash» في متجر). */
    private val EXCLUDE = listOf("com.android.", "com.google.", "com.samsung.", "com.whatsapp", "org.telegram", "com.facebook")

    fun isLikely(packageName: String, label: String): Boolean {
        val p = packageName.lowercase()
        if (EXCLUDE.any { p.startsWith(it) }) return false
        val l = label.lowercase()
        return KEYWORDS.any { p.contains(it) || l.contains(it) }
    }
}
