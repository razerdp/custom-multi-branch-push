package com.custompush.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestGenerationTest {

    @Test
    fun onlyTheLatestTokenIsCurrent() {
        val generation = RequestGeneration()
        val first = generation.next()
        val second = generation.next()
        assertFalse(generation.isCurrent(first))
        assertTrue(generation.isCurrent(second))
        val third = generation.next()
        assertFalse(generation.isCurrent(second))
        assertTrue(generation.isCurrent(third))
    }
}
