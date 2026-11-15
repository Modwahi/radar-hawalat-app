package com.radar.hawalat.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateTest {
    @Test fun versionComparison() {
        assertTrue(AppUpdate.isNewer("v1.4", "1.3"))
        assertTrue(AppUpdate.isNewer("1.10", "1.9"))
        assertTrue(AppUpdate.isNewer("2.0", "1.99"))
        assertTrue(AppUpdate.isNewer("1.3.1", "1.3"))
        assertFalse(AppUpdate.isNewer("v1.3", "1.3"))
        assertFalse(AppUpdate.isNewer("1.2", "1.3"))
        assertFalse(AppUpdate.isNewer("garbage", "1.3"))
    }

    @Test fun shaFromNotes() {
        val sha = "ab".repeat(32)
        val body = "• ميزة جديدة\n\nSHA-256: `$sha`"
        assertEquals(sha, AppUpdate.sha256FromNotes(body))
        assertEquals(sha, AppUpdate.sha256FromNotes("SHA256: ${sha.uppercase()}"))
        assertNull(AppUpdate.sha256FromNotes("لا توجد بصمة"))
        assertEquals("• ميزة جديدة", AppUpdate.cleanNotes(body))
    }
}
