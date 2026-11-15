package com.radar.hawalat.core

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** اختبار القبول: كل الحالات الـ 888 في sms_test_cases.json يجب أن تعطي expected. */
class AcceptanceTest {

    @Test
    fun allCasesMatchExpected() {
        // الملف يحوي رسائل حقيقية، لذلك هو مشفّر في secure/ ويُفك داخل GitHub Actions فقط.
        val res = javaClass.classLoader!!.getResource("sms_test_cases.json")
            ?: error("sms_test_cases.json غير موجود: فكّ تشفير secure/sms_test_cases.json.enc بالسر RADAR_SECRETS_KEY (انظر README_AR.md)")
        val json = res.readText(Charsets.UTF_8)
        val cases = JSONArray(json)
        assertEquals("عدد الحالات", 888, cases.length())

        val classifier = Classifier()
        val failures = mutableListOf<String>()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val expected = Category.valueOf(c.getString("expected"))
            val actual = classifier.classify(c.getString("sender"), c.getString("body"))
            if (actual != expected) failures += "#$i ${c.getString("sender")}: expected=$expected actual=$actual :: ${c.getString("body").take(80)}"
        }
        println("Acceptance: ${cases.length() - failures.size}/${cases.length()} passed")
        if (failures.isNotEmpty()) fail("${failures.size} حالة فشلت:\n" + failures.joinToString("\n"))
    }
}
