package com.radar.hawalat.core

/** التطبيع للمطابقة فقط — النص الأصلي هو الذي يُرسل. */
object TextNormalizer {
    // ZWSP/ZWNJ/ZWJ/LRM/RLM, محارف الاتجاه، ALM، BOM، soft hyphen، word joiner
    private val INVISIBLE = Regex("[​-‏‪-‮⁠-⁤⁦-⁩؜﻿­]")
    private val SPACES = Regex("""[\s   ]+""")

    fun stripInvisible(s: String): String = INVISIBLE.replace(s, "")

    fun normalize(s: String): String = SPACES.replace(stripInvisible(s), " ").trim()
}
