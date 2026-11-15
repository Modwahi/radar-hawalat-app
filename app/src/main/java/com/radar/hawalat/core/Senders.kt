package com.radar.hawalat.core

/** قائمة المرسلين الماليين. المقارنة تتجاهل حالة الأحرف والمسافات. */
class Senders(ids: Collection<String>) {
    private val keys: Set<String> = ids.map(::key).filter { it.isNotEmpty() }.toSet()

    fun contains(sender: String?): Boolean = sender != null && key(sender) in keys

    companion object {
        private val WS = Regex("""\s+""")

        fun key(sender: String): String = WS.replace(TextNormalizer.stripInvisible(sender), "").lowercase()

        fun defaults() = Senders(Rules.DEFAULT_SENDERS)

        /** يحلّل نص الإعدادات متعدد الأسطر (يقبل أيضاً الفواصل). */
        fun parse(text: String): List<String> =
            text.split('\n', ',', '،').map { it.trim() }.filter { it.isNotEmpty() }

        fun displayName(sender: String): String = Rules.ARABIC_NAMES[key(sender)] ?: sender.trim()
    }
}
