package com.custompush.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Properties

/**
 * Reads the two .properties files directly so the assertions do not depend on
 * the JDK's default locale (Gradle may run with a Chinese system locale).
 */
class CustomPushBundleTest {

    private val keys = listOf(
        "mr.target.mismatch.title",
        "mr.target.mismatch.message",
        "mr.target.mismatch.continue",
        "mr.target.mismatch.cancel",
        "mr.target.mismatch.doNotAsk",
    )

    private fun properties(fileName: String): Properties {
        val stream = requireNotNull(javaClass.classLoader.getResourceAsStream("messages/$fileName")) {
            "missing messages/$fileName"
        }
        return Properties().apply {
            stream.reader(Charsets.UTF_8).use { load(it) }
        }
    }

    @Test
    fun englishAndChineseBundlesExposeTheSameReminderKeys() {
        val english = properties("CustomPushBundle.properties")
        val chinese = properties("CustomPushBundle_zh.properties")

        for (key in keys) {
            assertTrue("missing EN $key", english.getProperty(key).orEmpty().isNotBlank())
            assertTrue("missing ZH $key", chinese.getProperty(key).orEmpty().isNotBlank())
        }
        assertEquals("Continue", english.getProperty("mr.target.mismatch.continue"))
        assertEquals("Cancel", english.getProperty("mr.target.mismatch.cancel"))
        assertEquals("继续", chinese.getProperty("mr.target.mismatch.continue"))
        assertEquals("取消", chinese.getProperty("mr.target.mismatch.cancel"))
        assertNotEquals(
            english.getProperty("mr.target.mismatch.title"),
            chinese.getProperty("mr.target.mismatch.title"),
        )
        assertNotEquals(
            english.getProperty("mr.target.mismatch.message"),
            chinese.getProperty("mr.target.mismatch.message"),
        )
    }

    @Test
    fun messageUsesTheTargetBranchAndUpstreamPlaceholders() {
        val message = properties("CustomPushBundle.properties")
            .getProperty("mr.target.mismatch.message")

        assertTrue(message!!.contains("{0}"))
        assertTrue(message.contains("{1}"))
        assertTrue(message.contains("{2}"))
    }

    @Test
    fun dontAskAgainIsLocalized() {
        assertEquals("Don't ask again", properties("CustomPushBundle.properties")
            .getProperty("mr.target.mismatch.doNotAsk"))
        assertEquals("不再询问", properties("CustomPushBundle_zh.properties")
            .getProperty("mr.target.mismatch.doNotAsk"))
    }
}
