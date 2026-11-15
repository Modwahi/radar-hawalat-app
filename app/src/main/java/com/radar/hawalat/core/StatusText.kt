package com.radar.hawalat.core

/** نص «مؤشّر الحالة» المثبّت في القناة. نقي وقابل للاختبار. */
object StatusText {

    /** بعد هذه المدة بلا تحديث يعتبر الفريق الرادار منقطعاً. */
    const val STALE_MINUTES = 30

    enum class Health { OK, PAUSED, NO_SMS_PERMISSION }

    fun build(
        phoneName: String,
        health: Health,
        now: Long,
        queued: Int,
        batteryExempt: Boolean,
        /** عدد تطبيقات البنوك المختارة (0 = الميزة غير مستخدمة فلا يظهر سطرها). */
        notificationApps: Int = 0,
        notificationAccess: Boolean = true,
    ): String {
        val head = when (health) {
            Health.OK -> "🟢 $phoneName متصل ويعمل"
            Health.PAUSED -> "⏸️ $phoneName: الإرسال موقوف من التطبيق"
            Health.NO_SMS_PERMISSION -> "🔴 $phoneName: صلاحية SMS ناقصة — لن تُلتقط الحوالات"
        }
        return buildString {
            append(head).append('\n')
            append("🕘 آخر اتصال: ").append(MessageFormatter.formatTime(now)).append('\n')
            append("📤 في الطابور: ").append(queued)
            if (notificationApps > 0) {
                if (notificationAccess) append("\n🔔 إشعارات التطبيقات: تعمل ($notificationApps)")
                else append("\n🔴 إشعارات التطبيقات: صلاحية القراءة ناقصة")
            }
            if (!batteryExempt) append("\n🟡 التطبيق غير معفى من تحسين البطارية")
            append("\n\n⚠️ إذا مضى أكثر من ").append(STALE_MINUTES)
            append(" دقيقة على «آخر اتصال» فالرادار منقطع: غياب الحوالة من القناة لا يعني أنها مزوّرة — تأكد من صاحب التلفون قبل اعتمادها.")
        }
    }
}
