package com.radar.hawalat.core

/**
 * مصنّف نقي بلا Android. الترتيب ثابت وأول تطابق يحسم:
 * IGNORE → BLOCK_SECRET → PENDING → CREDIT → BLOCK_DEBIT → OTHER
 */
class Classifier(private val senders: Senders = Senders.defaults()) {

    /** رسالة SMS: المرسل يجب أن يكون في قائمة المرسلين الماليين. */
    fun classify(sender: String?, body: String?): Category {
        if (!senders.contains(sender)) return Category.IGNORE
        return classifyBody(body)
    }

    /** تصنيف النص فقط (بعد التحقق من المصدر). */
    fun classifyBody(body: String?): Category {
        val text = TextNormalizer.normalize(body ?: "")
        return when {
            SECRET.containsMatchIn(text) -> Category.BLOCK_SECRET
            PENDING.containsMatchIn(text) -> Category.PENDING
            CREDIT.containsMatchIn(text) -> Category.CREDIT
            DEBIT.containsMatchIn(text) -> Category.BLOCK_DEBIT
            else -> Category.OTHER
        }
    }

    /**
     * إشعار تطبيق (التطبيق نفسه سبق التحقق أنه من القائمة المختارة).
     * رموز التحقق تُفحص في العنوان والنص معاً؛ بقية القواعد على نص الإشعار.
     */
    fun classifyNotification(title: String?, text: String?): Category {
        if (SECRET.containsMatchIn(TextNormalizer.normalize(title ?: ""))) return Category.BLOCK_SECRET
        val c = classifyBody(text)
        if (c == Category.OTHER && NOTIFICATION_CREDIT.containsMatchIn(TextNormalizer.normalize(text ?: ""))) return Category.CREDIT
        return c
    }

    companion object {
        private val OPTS = setOf(RegexOption.IGNORE_CASE)
        val SECRET = Regex(Rules.SECRET, OPTS)
        val PENDING = Regex(Rules.PENDING, OPTS)
        val CREDIT = Regex(Rules.CREDIT, OPTS)
        val DEBIT = Regex(Rules.DEBIT, OPTS)
        val NOTIFICATION_CREDIT = Regex(Rules.NOTIFICATION_CREDIT, OPTS)
    }
}
