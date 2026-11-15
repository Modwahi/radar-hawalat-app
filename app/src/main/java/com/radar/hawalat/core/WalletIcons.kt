package com.radar.hawalat.core

/**
 * يربط اسم الجهة (معرّف مرسل SMS، أو الاسم العربي الظاهر، أو اسم التطبيق) بأيقونة المحفظة
 * الموجودة في res/drawable-nodpi/wallet_<key>.webp. يرجع null إن لم تُعرف.
 */
object WalletIcons {
    /** مفاتيح دقيقة: معرّف المرسل (بصيغة Senders.key) أو الاسم العربي. */
    private val EXACT: Map<String, String> = mapOf(
        "kuraimiimb" to "kuraimi", "kuraimi_imb" to "kuraimi", "الكريمي" to "kuraimi",
        "jaib" to "jaib", "جيب" to "jaib",
        "jawali" to "jawali", "جوالي" to "jawali",
        "onecash" to "onecash", "ون كاش" to "onecash",
        "floosak" to "floosak", "فلوسك" to "floosak",
        "bcashwl" to "bcash", "bcash" to "bcash", "بي كاش" to "bcash",
        "tmbwallet" to "tamkeenwallet", "تمكين والت" to "tamkeenwallet",
        "tamkeenbank" to "tamkeen", "بنك تمكين" to "tamkeen",
        "adencash" to "adencash", "عدن كاش" to "adencash",
        "qtbshilling" to "shilin", "شلن القطيبي" to "shilin",
        "bindowalbnk" to "bindowal", "بنك بن دول" to "bindowal",
        "bindowalpay" to "bindowalpay", "بن دول باي" to "bindowalpay",
        "shumulbank" to "shumul", "بنك الشمول" to "shumul",
        "amjaadbank" to "amjaad", "alsalambank" to "alsalam", "busairibank" to "busairi",
        "fadbank" to "fad", "grosh-e" to "groshe", "alinma-bank" to "inma",
    )

    /** كلمات داخل اسم التطبيق (لإشعارات التطبيقات، مثل «Kuraimi Jawal» أو «Trust Wallet»). */
    private val CONTAINS: List<Pair<String, String>> = listOf(
        "kuraimi" to "kuraimi", "كريمي" to "kuraimi",
        "floosak" to "floosak", "فلوسك" to "floosak",
        "jaib" to "jaib", "jawali" to "jawali", "جوالي" to "jawali",
        "one cash" to "onecash", "onecash" to "onecash", "ون كاش" to "onecash",
        "bcash" to "bcash", "tamkeen" to "tamkeen", "aden cash" to "adencash", "adencash" to "adencash",
        "shilin" to "shilin", "bin dowal" to "bindowal", "bindowal" to "bindowal",
        "shumul" to "shumul", "grosh" to "groshe", "alinma" to "inma",
        "binance" to "binance", "payoneer" to "payoneer", "tether" to "tether", "usdt" to "tether",
        "mobile money" to "mobilemoney", "mobilemoney" to "mobilemoney", "موبايل موني" to "mobilemoney",
        "un money" to "unmoney", "unmoney" to "unmoney",
    )

    fun keyFor(name: String?): String? {
        val n = name?.trim() ?: return null
        if (n.isEmpty()) return null
        EXACT[Senders.key(n)]?.let { return it }
        EXACT[n]?.let { return it }
        val l = n.lowercase()
        return CONTAINS.firstOrNull { l.contains(it.first) }?.second
    }
}
