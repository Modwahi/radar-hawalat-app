package com.radar.hawalat.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class PipelineTest {

    // ---------- HTML escape ----------
    @Test fun escapeHtml() {
        assertEquals("a &amp; b &lt;c&gt; &amp;amp;", MessageFormatter.escapeHtml("a & b <c> &amp;"))
    }

    @Test fun formatEscapesBodyAndKeepsFullText() {
        val t = at(2026, 11, 1, 20, 23)
        val out = MessageFormatter.format(Category.CREDIT, "KuraimiIMB", "<#> & x رصيدك44,050.39YER", t, "تلفون محمد")
        assertEquals(
            "💰 <b>الكريمي</b> · 📩 SMS\n<blockquote>&lt;#&gt; &amp; x رصيدك44,050.39YER</blockquote>\n🕘 08:23 م · 01/11/2026 · 📱 تلفون محمد",
            out,
        )
    }

    @Test fun formatMorningAndEmojis() {
        val t = at(2026, 1, 5, 9, 5)
        assertTrue(MessageFormatter.format(Category.PENDING, "Jaib", "x", t, "p").startsWith("📥 <b>جيب</b>"))
        assertTrue(MessageFormatter.format(Category.OTHER, "EASY", "x", t, "p").startsWith("ℹ️ <b>EASY</b>"))
        assertTrue(MessageFormatter.formatTime(t) == "09:05 ص · 05/01/2026")
        assertEquals("12:00 م · 05/01/2026", MessageFormatter.formatTime(at(2026, 1, 5, 12, 0)))
        assertEquals("12:30 ص · 05/01/2026", MessageFormatter.formatTime(at(2026, 1, 5, 0, 30)))
    }

    @Test fun lateNoteOnlyAfterFiveMinutes() {
        val t = at(2026, 11, 1, 8, 0)
        assertFalse(MessageFormatter.format(Category.CREDIT, "Jaib", "x", t, "p", t + 5 * 60_000).contains("متأخرة"))
        assertTrue(MessageFormatter.format(Category.CREDIT, "Jaib", "x", t, "p", t + 5 * 60_000 + 1).endsWith("\n⏳ أُرسلت متأخرة"))
    }

    // ---------- multipart ----------
    @Test fun multipartIsAssembledBeforeClassification() {
        val parts = listOf(
            SmsPart("KuraimiIMB", "أودع/أحمد علي لحسابك3,000.00 ", 1000),
            SmsPart("KuraimiIMB", "YERرصيدك12,345.67YER", 1000),
        )
        val msgs = SmsAssembler.assemble(parts)
        assertEquals(1, msgs.size)
        assertEquals("أودع/أحمد علي لحسابك3,000.00 YERرصيدك12,345.67YER", msgs[0].body)
        assertEquals(Category.CREDIT, Classifier().classify(msgs[0].sender, msgs[0].body))
    }

    @Test fun multipartSecretSplitAcrossPartsStillBlocked() {
        // كلمة "التحقق" في الجزء الثاني: لو صُنّف الجزء الأول وحده لأُرسل كـ CREDIT
        val parts = listOf(SmsPart("Jaib", "أودع لحسابك 500. ", 1), SmsPart("Jaib", "رمز التحقق 9911", 1))
        val m = SmsAssembler.assemble(parts).single()
        assertEquals(Category.BLOCK_SECRET, Classifier().classify(m.sender, m.body))
    }

    @Test fun differentSendersInOneBroadcastStaySeparate() {
        val msgs = SmsAssembler.assemble(listOf(SmsPart("A", "1", 1), SmsPart("B", "2", 1), SmsPart("A", "3", 1)))
        assertEquals(listOf("A" to "13", "B" to "2"), msgs.map { it.sender to it.body })
    }

    // ---------- duplicates ----------
    @Test fun exactDuplicateWithinTwoMinutesSentOnce() {
        val p = processor()
        val body = "أودع/أحمد علي لحسابك3,000.00 YERرصيدك12,345.67YER"
        assertTrue(p.process(msg("KuraimiIMB", body, 0)) is Decision.Send)
        assertTrue(p.process(msg("KuraimiIMB", body, 119_000)) is Decision.Duplicate)
        assertTrue(p.process(msg("kuraimiimb", body, 120_000)) is Decision.Duplicate)
    }

    @Test fun duplicateAfterTwoMinutesIsSentAgain() {
        val p = processor()
        assertTrue(p.process(msg("Jaib", "تم إيداع 500", 0)) is Decision.Send)
        assertTrue(p.process(msg("Jaib", "تم إيداع 500", 120_001)) is Decision.Send)
    }

    @Test fun sameTextDifferentSenderIsNotDuplicate() {
        val p = processor()
        assertTrue(p.process(msg("BCash", "تم إيداع 500", 0)) is Decision.Send)
        assertTrue(p.process(msg("BCashWL", "تم إيداع 500", 1)) is Decision.Send)
    }

    @Test fun kuraimiTwoFormatsBothSent() {
        val p = processor()
        val a = p.process(msg("KuraimiIMB", "أودع/ سالم عبدالله صالح   1000  رصيدك الحالي  1500.25   YER ", 0))
        val b = p.process(msg("KuraimiIMB", "أودع/سالم صالح لحسابك مبلغ 1000 رصيدك 1500.25 YER", 2_000))
        assertTrue(a is Decision.Send && a.category == Category.CREDIT)
        assertTrue(b is Decision.Send && b.category == Category.CREDIT)
    }

    @Test fun blockedMessagesAreDroppedWithoutText() {
        val p = processor()
        assertEquals(Decision.Drop(Category.BLOCK_SECRET), p.process(msg("Jaib", "رمز التحقق 1234", 0)))
        assertEquals(Decision.Drop(Category.IGNORE), p.process(msg("+967700000000", "مرحبا", 0)))
        assertEquals(Decision.Drop(Category.BLOCK_DEBIT), p.process(msg("Jaib", "تم خصم 500", 0)))
    }

    @Test fun duplicateStateSurvivesReload() {
        val f1 = DuplicateFilter()
        assertTrue(f1.accept("Jaib", "x", 1_000))
        val f2 = DuplicateFilter().apply { load(f1.dump()) }
        assertFalse(f2.accept("Jaib", "x", 60_000))
        assertFalse(f1.dump().contains("x"))
    }

    private fun processor() = MessageProcessor(Classifier(), DuplicateFilter())
    private fun msg(s: String, b: String, t: Long) = IncomingMessage("sms", s, b, t)
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) =
        LocalDateTime.of(y, mo, d, h, mi).atZone(ZoneId.of("Asia/Aden")).toInstant().toEpochMilli()
}
