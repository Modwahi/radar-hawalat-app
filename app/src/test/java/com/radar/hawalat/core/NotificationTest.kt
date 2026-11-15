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

    // ---------- صيغ حقيقية من إشعارات التطبيقات (لقطة الشاشة) ----------
    @Test fun floosakNotificationWithoutSpaceIsCredit() {
        // فلوسك في الإشعار يلصق رقم العملية بكلمة «أستلمت» بلا مسافة
        assertEquals(Category.CREDIT, c.classifyNotification("مشتريات", "رقم العملية: 93412279أستلمت 3500ر.ي من ع** ع** رصيدك 8000 ر.ي"))
        // وصيغة الـ SMS بالمسافة ما زالت تعمل
        assertEquals(Category.CREDIT, c.classify("Floosak", "رقم العملية: 86711213 أستلمت 2500 ر.ي من حسام رصيدك 52895 ر.ي"))
        assertEquals(Category.CREDIT, c.classify("Floosak", "رقم العملية: 86711213أستلمت 2500 ر.ي من حسام رصيدك 52895 ر.ي"))
    }

    @Test fun cryptoWalletReceivedIsCreditSentIsNot() {
        assertEquals(Category.CREDIT, c.classifyNotification("Trust Wallet", "💰 Received: 199.99 USDT\nFrom 0xA010...3bf4"))
        assertEquals(Category.OTHER, c.classifyNotification("Trust Wallet", "💸 Sent: 99 USDT\nTo 0x4154...B7fB"))
        // القاعدة خاصة بالإشعارات: SMS بنفس النص لا يتأثر
        assertEquals(Category.OTHER, c.classify("Jaib", "Received: 5 USDT"))
    }

    @Test fun kuraimiJawalPurchaseStaysBlocked() {
        assertEquals(Category.BLOCK_DEBIT, c.classifyNotification("Kuraimi Jawal", "تم خصم مبلغ YER 5,000.00\nمقابل مشترياتك من 1585201\nالمرجع: 63105453"))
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
