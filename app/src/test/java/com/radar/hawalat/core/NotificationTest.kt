package com.radar.hawalat.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationTest {
    private val c = Classifier()

    private fun notif(app: String, title: String, text: String, key: String = "k1", at: Long = 0) =
        IncomingMessage(IncomingMessage.SOURCE_NOTIFICATION, app, text, at, title = title, dedupKey = "$key|$text")

    private fun processor(sendOther: Boolean = false) =
        MessageProcessor(c, DuplicateFilter(), DuplicateFilter(DuplicateFilter.ONE_DAY), sendOther)

    // ---------- تصنيف ----------
    @Test fun secretInTitleIsBlocked() {
        assertEquals(Category.BLOCK_SECRET, c.classifyNotification("رمز التحقق", "1234"))
        assertEquals(Category.BLOCK_SECRET, c.classifyNotification("Jaib", "Your OTP is 5521"))
    }

    @Test fun creditAndPendingFromText() {
        assertEquals(Category.CREDIT, c.classifyNotification("جيب", "تم إيداع 5000 ريال إلى حسابك"))
        assertEquals(Category.PENDING, c.classifyNotification("الكريمي", "لديك حوالة رقم 123 استلمها من أي صراف"))
        assertEquals(Category.BLOCK_DEBIT, c.classifyNotification("جيب", "تم خصم 500 من حسابك"))
    }

    @Test fun senderListDoesNotApplyToNotifications() {
        // اسم التطبيق ليس في قائمة مرسلي الـ SMS، ومع ذلك يُصنّف (التطبيق نفسه اختاره المستخدم)
        assertEquals(Category.CREDIT, c.classifyNotification("تطبيق بنك جديد", "أودع/محمد 3000"))
    }

    // ---------- القرار ----------
    @Test fun otherNotificationsAreNotSentByDefault() {
        assertEquals(Decision.Drop(Category.OTHER), processor().process(notif("جيب", "عرض", "خصومات حصرية لعملائنا")))
        assertTrue(processor(sendOther = true).process(notif("جيب", "عرض", "خصومات حصرية لعملائنا")) is Decision.Send)
    }

    @Test fun creditNotificationIsSent() {
        val d = processor().process(notif("جيب", "إشعار", "تم إيداع 5000 ريال"))
        assertTrue(d is Decision.Send && d.category == Category.CREDIT)
    }

    @Test fun repostedNotificationSentOnceEvenHoursLater() {
        val p = processor()
        assertTrue(p.process(notif("جيب", "", "تم إيداع 5000", at = 0)) is Decision.Send)
        assertTrue(p.process(notif("جيب", "", "تم إيداع 5000", at = 3 * 3600_000L)) is Decision.Duplicate)
        // إشعار جديد (مفتاح مختلف) بنفس النص يُرسل
        assertTrue(p.process(notif("جيب", "", "تم إيداع 5000", key = "k2", at = 3 * 3600_000L)) is Decision.Send)
    }

    @Test fun smsRulesUnchanged() {
        val p = processor()
        // SMS من مرسل غير مالي ما زال IGNORE، و OTHER من SMS ما زال يُرسل
        assertEquals(Decision.Drop(Category.IGNORE), p.process(IncomingMessage("sms", "+967700", "تم إيداع", 0)))
        assertTrue(p.process(IncomingMessage("sms", "Jaib", "عروض جديدة", 0)) is Decision.Send)
    }

    // ---------- النص المعروض ----------
    @Test fun composeTitleAndText() {
        assertEquals("جيب\nتم إيداع 5000", NotificationText.compose("جيب", "تم إيداع 5000"))
        assertEquals("تم إيداع 5000", NotificationText.compose("", "تم إيداع 5000"))
        assertEquals("إيداع من جيب: 5000", NotificationText.compose("جيب", "إيداع من جيب: 5000"))
    }

    @Test fun channelFormatMarksAppSource() {
        val out = MessageFormatter.format(Category.CREDIT, "Jaib", "x", 0, "تلفون محمد", 0, IncomingMessage.SOURCE_NOTIFICATION)
        assertTrue(out.startsWith("💰 <b>جيب</b> · 🔔 تطبيق\n<blockquote>x</blockquote>"))
        val sms = MessageFormatter.format(Category.CREDIT, "Jaib", "x", 0, "p")
        assertTrue(sms.startsWith("💰 <b>جيب</b> · 📩 SMS\n"))
        assertFalse(sms.contains("🔔"))
    }

    @Test fun statusShowsNotificationLine() {
        assertTrue(StatusText.build("p", StatusText.Health.OK, 0, 0, true, 3, true).contains("🔔 إشعارات التطبيقات: تعمل (3)"))
        assertTrue(StatusText.build("p", StatusText.Health.OK, 0, 0, true, 2, false).contains("🔴 إشعارات التطبيقات: صلاحية القراءة ناقصة"))
        assertFalse(StatusText.build("p", StatusText.Health.OK, 0, 0, true).contains("🔔"))
    }

    @Test fun bankAppSuggestions() {
        assertTrue(BankApps.isLikely("com.kuraimi.mobile", "Kuraimi"))
        assertTrue(BankApps.isLikely("com.example.x", "محفظة جيب"))
        assertFalse(BankApps.isLikely("com.whatsapp", "WhatsApp"))
        assertFalse(BankApps.isLikely("com.android.chrome", "Chrome"))
    }
}
