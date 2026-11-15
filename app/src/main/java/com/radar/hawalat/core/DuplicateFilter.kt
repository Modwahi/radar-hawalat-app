package com.radar.hawalat.core

import java.security.MessageDigest

/**
 * يمنع الرسالة المكرّرة حرفياً (نفس المرسل ونفس النص) خلال نافذة زمنية (دقيقتان).
 * لا يحفظ النص نفسه، فقط بصمة SHA-256.
 */
class DuplicateFilter(private val windowMillis: Long = TWO_MINUTES) {
    private val seen = LinkedHashMap<String, Long>()

    /** يُرجع true إذا كانت الرسالة جديدة (ويسجّلها)، false إذا كانت تكراراً. */
    @Synchronized
    fun accept(sender: String, body: String, at: Long): Boolean {
        prune(at)
        val k = fingerprint(sender, body)
        val prev = seen[k]
        if (prev != null && at - prev in 0..windowMillis) return false
        seen[k] = at
        return true
    }

    private fun prune(now: Long) {
        val it = seen.entries.iterator()
        while (it.hasNext()) if (now - it.next().value > windowMillis) it.remove()
    }

    /** حفظ/استرجاع الحالة كأسطر "hash:time" لتبقى بعد موت العملية. */
    @Synchronized
    fun dump(): String = seen.entries.joinToString("\n") { "${it.key}:${it.value}" }

    @Synchronized
    fun load(state: String?) {
        seen.clear()
        state?.lineSequence()?.forEach { line ->
            val i = line.lastIndexOf(':')
            if (i > 0) line.substring(i + 1).toLongOrNull()?.let { seen[line.substring(0, i)] = it }
        }
    }

    companion object {
        const val TWO_MINUTES = 2 * 60 * 1000L
        const val ONE_DAY = 24 * 60 * 60 * 1000L

        fun fingerprint(sender: String, body: String): String {
            val md = MessageDigest.getInstance("SHA-256")
            val bytes = md.digest((Senders.key(sender) + "\u0000" + body).toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
