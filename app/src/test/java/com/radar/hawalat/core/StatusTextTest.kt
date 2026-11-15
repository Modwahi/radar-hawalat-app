package com.radar.hawalat.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class StatusTextTest {
    private val t = LocalDateTime.of(2026, 11, 5, 22, 58).atZone(ZoneId.of("Asia/Aden")).toInstant().toEpochMilli()

    @Test fun okStatus() {
        val s = StatusText.build("تلفون محمد", StatusText.Health.OK, t, 0, batteryExempt = true)
        assertTrue(s.startsWith("🟢 تلفون محمد متصل ويعمل\n🕘 آخر اتصال: 10:58 م · 05/11/2026\n📤 في الطابور: 0"))
        assertTrue(s.contains("أكثر من 30 دقيقة"))
        assertFalse(s.contains("🟡"))
    }

    @Test fun problemsAreVisible() {
        assertTrue(StatusText.build("p", StatusText.Health.NO_SMS_PERMISSION, t, 3, true).startsWith("🔴 p: صلاحية SMS ناقصة"))
        assertTrue(StatusText.build("p", StatusText.Health.PAUSED, t, 0, true).startsWith("⏸️ p: الإرسال موقوف"))
        val s = StatusText.build("p", StatusText.Health.OK, t, 3, batteryExempt = false)
        assertTrue(s.contains("📤 في الطابور: 3\n🟡 التطبيق غير معفى من تحسين البطارية"))
    }

    @Test fun textChangesEveryMinuteSoEditIsNeverNoOp() {
        assertEquals(false, StatusText.build("p", StatusText.Health.OK, t, 0, true) == StatusText.build("p", StatusText.Health.OK, t + 60_000, 0, true))
    }
}
