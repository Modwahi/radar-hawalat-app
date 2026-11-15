package com.radar.hawalat.core

sealed class Decision {
    abstract val category: Category

    /** تُضاف للطابور وتُرسل. */
    data class Send(override val category: Category, val message: IncomingMessage) : Decision()

    /** لا تُرسل (IGNORE / BLOCK_SECRET / BLOCK_DEBIT، أو OTHER من إشعار تطبيق). لا تحمل النص عمداً. */
    data class Drop(override val category: Category) : Decision()

    /** تكرار. */
    data class Duplicate(override val category: Category) : Decision()
}

/** منطق القرار الكامل لرسالة واردة: تصنيف ثم فحص التكرار. نقي وقابل للاختبار. */
class MessageProcessor(
    private val classifier: Classifier,
    /** SMS: نفس المرسل ونفس النص خلال دقيقتين. */
    private val duplicates: DuplicateFilter,
    /** إشعارات: التطبيقات تعيد نشر نفس الإشعار كثيراً، فالنافذة يوم كامل على مفتاح الإشعار. */
    private val notificationDuplicates: DuplicateFilter = DuplicateFilter(DuplicateFilter.ONE_DAY),
    /** هل تُرسل إشعارات التطبيقات التي لا تطابق إيداعاً أو حوالة (ℹ️)؟ الافتراضي لا. */
    private val sendNotificationOther: Boolean = false,
) {
    fun process(msg: IncomingMessage): Decision {
        if (msg.isNotification) {
            val category = classifier.classifyNotification(msg.title, msg.body)
            if (!category.sendable) return Decision.Drop(category)
            if (category == Category.OTHER && !sendNotificationOther) return Decision.Drop(category)
            if (!notificationDuplicates.accept(msg.sender, msg.dedupKey ?: msg.body, msg.receivedAt)) return Decision.Duplicate(category)
            return Decision.Send(category, msg)
        }
        val category = classifier.classify(msg.sender, msg.body)
        if (!category.sendable) return Decision.Drop(category)
        if (!duplicates.accept(msg.sender, msg.body, msg.receivedAt)) return Decision.Duplicate(category)
        return Decision.Send(category, msg)
    }
}
