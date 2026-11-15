package com.radar.hawalat.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class DateHelpersTest {
    private fun at(d: Int, h: Int, m: Int) =
        LocalDateTime.of(2026, 11, d, h, m).atZone(ZoneId.of("Asia/Aden")).toInstant().toEpochMilli()

    @Test fun dayLabels() {
        val now = at(8, 10, 0)
        assertEquals("اليوم", MessageFormatter.dayLabel(at(8, 0, 5), now))
        assertEquals("أمس", MessageFormatter.dayLabel(at(7, 23, 59), now))
        assertEquals("05/11/2026", MessageFormatter.dayLabel(at(5, 12, 0), now))
    }

    @Test fun sameDayUsesAdenTime() {
        // 23:30 و 00:30 بتوقيت عدن يومان مختلفان حتى لو كانا نفس اليوم بتوقيت UTC
        assertFalse(MessageFormatter.sameDay(at(7, 23, 30), at(8, 0, 30)))
        assertTrue(MessageFormatter.sameDay(at(8, 0, 1), at(8, 23, 59)))
    }

    @Test fun clockAndAgo() {
        assertEquals("08:23 م", MessageFormatter.formatClock(at(8, 20, 23)))
        val now = at(8, 12, 0)
        assertEquals("الآن", MessageFormatter.ago(now - 30_000, now))
        assertEquals("منذ 5 د", MessageFormatter.ago(now - 5 * 60_000, now))
        assertEquals("منذ 2 س", MessageFormatter.ago(now - 125 * 60_000, now))
        assertEquals("منذ 3 يوم", MessageFormatter.ago(now - 3L * 24 * 3600_000, now))
    }
}
