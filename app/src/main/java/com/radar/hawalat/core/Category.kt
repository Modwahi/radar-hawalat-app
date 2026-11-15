package com.radar.hawalat.core

enum class Category(val emoji: String, val sendable: Boolean, val labelAr: String) {
    IGNORE("", false, "مرسل غير مالي"),
    BLOCK_SECRET("🔒", false, "رمز محجوب"),
    PENDING("📥", true, "حوالة منتظرة"),
    CREDIT("💰", true, "إيداع"),
    BLOCK_DEBIT("⛔", false, "خصم (لا يُرسل)"),
    OTHER("ℹ️", true, "أخرى"),
}
