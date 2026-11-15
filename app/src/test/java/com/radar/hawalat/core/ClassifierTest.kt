package com.radar.hawalat.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassifierTest {
    private val c = Classifier()

    @Test fun unknownSenderIgnoredEvenIfCredit() =
        assertEquals(Category.IGNORE, c.classify("+967777123456", "أودع/محمد لحسابك 3000"))

    @Test fun nullSenderIgnored() = assertEquals(Category.IGNORE, c.classify(null, "أودع"))

    @Test fun senderMatchIgnoresCaseAndSpaces() {
        assertEquals(Category.CREDIT, c.classify("onecash", "تم إيداع 500"))
        assertEquals(Category.CREDIT, c.classify("ONE  CASH", "تم إيداع 500"))
        assertEquals(Category.CREDIT, c.classify("kuraimiimb", "أودع/محمد"))
    }

    @Test fun secretWinsOverEverything() {
        assertEquals(Category.BLOCK_SECRET, c.classify("Jaib", "أودع لحسابك 500 رمز التحقق 1234"))
        assertEquals(Category.BLOCK_SECRET, c.classify("Jaib", "Your OTP is 5521"))
        assertEquals(Category.BLOCK_SECRET, c.classify("Jaib", "your otp is 5521"))
        assertEquals(Category.BLOCK_SECRET, c.classify("KuraimiIMB", "<#> 1234 abc"))
    }

    @Test fun pendingBeforeCredit() =
        assertEquals(Category.PENDING, c.classify("KuraimiIMB", "لديك حوالة رقم 123 استلمها من أي صراف"))

    @Test fun creditOnlyAtStart() {
        assertEquals(Category.CREDIT, c.classify("KuraimiIMB", "   أودع/أحمد علي لحسابك3,000.00 YER"))
        assertEquals(Category.OTHER, c.classify("KuraimiIMB", "مرحبا أودع"))
    }

    @Test fun debitBlocked() = assertEquals(Category.BLOCK_DEBIT, c.classify("Jaib", "تم خصم 500 من حسابك"))

    @Test fun otherFallback() = assertEquals(Category.OTHER, c.classify("Jaib", "عروض جديدة لعملائنا"))

    @Test fun cashCheckmarkLiteral() {
        assertEquals(Category.CREDIT, c.classify("Cash", "تم√√ إضافة 1000"))
        assertEquals(Category.CREDIT, c.classify("Cash", "تم√√إضافة 1000"))
        assertEquals(Category.BLOCK_DEBIT, c.classify("Cash", "تم√√ سحب 1000"))
    }

    @Test fun invisibleCharsAreNormalisedForMatching() {
        // RLM + ZWJ في بداية النص لا تمنع مطابقة ^
        assertEquals(Category.CREDIT, c.classify("KuraimiIMB", "‏‍أودع/محمد"))
        // ZWJ داخل كلمة "رمز"
        assertEquals(Category.BLOCK_SECRET, c.classify("Jaib", "ر‍مز الدخول 1234"))
        assertEquals(Category.CREDIT, c.classify("Jaib", "تم  إيداع 500"))
    }

    @Test fun customSenderList() {
        val custom = Classifier(Senders(Senders.parse("NewBank\nOther Wallet")))
        assertEquals(Category.CREDIT, custom.classify("otherwallet", "أودع 5"))
        assertEquals(Category.IGNORE, custom.classify("Jaib", "أودع 5"))
    }

    @Test fun displayNames() {
        assertEquals("الكريمي", Senders.displayName("KURAIMI_IMB"))
        assertEquals("ون كاش", Senders.displayName("onecash"))
        assertEquals("EASY", Senders.displayName("EASY"))
        assertTrue(Senders.defaults().contains("Annajm.Ex"))
        assertFalse(Senders.defaults().contains("Annajm"))
    }
}
