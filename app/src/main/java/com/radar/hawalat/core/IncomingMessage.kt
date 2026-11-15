package com.radar.hawalat.core

/** رسالة واردة من أي مصدر (SMS، أو إشعار تطبيق). */
data class IncomingMessage(
    val source: String,
    /** SMS: معرّف المرسل. إشعار: اسم التطبيق. */
    val sender: String,
    /** النص الذي يُصنَّف ويُرسل. */
    val body: String,
    /** وقت وصول الرسالة للتلفون (epoch millis). */
    val receivedAt: Long,
    /** عنوان الإشعار (للإشعارات فقط). */
    val title: String = "",
    /** مفتاح منع التكرار (للإشعارات: مفتاح الإشعار + وقته + نصه). */
    val dedupKey: String? = null,
) {
    val isNotification get() = source == SOURCE_NOTIFICATION

    /** النص كما يظهر في القناة: العنوان ثم النص للإشعارات. */
    val displayBody: String
        get() = if (isNotification) NotificationText.compose(title, body) else body

    companion object {
        const val SOURCE_SMS = "sms"
        const val SOURCE_NOTIFICATION = "notification"
    }
}

/** مصدر رسائل: SMS، وإشعارات التطبيقات. */
interface MessageSource {
    val id: String
}

object NotificationText {
    /** يضع العنوان سطراً أول إن كان مفيداً وغير مكرر داخل النص. */
    fun compose(title: String, text: String): String {
        val t = title.trim()
        val b = text.trim()
        return when {
            t.isEmpty() -> b
            b.isEmpty() -> t
            b.contains(t) -> b
            else -> "$t\n$b"
        }
    }
}

/** جزء SMS واحد (PDU) كما يصل في الـ broadcast. */
data class SmsPart(val sender: String, val body: String, val receivedAt: Long)

object SmsAssembler {
    /**
     * يجمع أجزاء الرسالة الطويلة في نص واحد. أندرويد يسلّم كل أجزاء الرسالة
     * المتعددة في broadcast واحد وبالترتيب؛ نجمعها حسب المرسل مع الحفاظ على الترتيب.
     */
    fun assemble(parts: List<SmsPart>, source: String = IncomingMessage.SOURCE_SMS): List<IncomingMessage> {
        val groups = LinkedHashMap<String, MutableList<SmsPart>>()
        for (p in parts) groups.getOrPut(p.sender) { mutableListOf() }.add(p)
        return groups.map { (sender, ps) ->
            IncomingMessage(source, sender, ps.joinToString("") { it.body }, ps.minOf { it.receivedAt })
        }
    }
}
