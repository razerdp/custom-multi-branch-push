package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PushOptionSelectionTest {

    @Test
    fun noneEmitsNoTargetOption() {
        val selection = PushOptionSelection(
            pushOptionValues = listOf("merge_request.create", "ci.skip"),
            mrTarget = null,
        )

        assertNull(selection.resolvedMrTarget())
        assertEquals(
            listOf("merge_request.create", "ci.skip"),
            selection.toPushOptionValues(),
        )
    }

    @Test
    fun oneTargetIsEmittedLastAndInCanonicalForm() {
        val selection = PushOptionSelection(
            pushOptionValues = listOf("merge_request.create", "ci.skip"),
            mrTarget = "formal",
        )

        assertEquals("formal", selection.resolvedMrTarget())
        assertEquals(
            listOf("merge_request.create", "ci.skip", "merge_request.target=formal"),
            selection.toPushOptionValues(),
        )
    }

    @Test
    fun explicitTargetWinsOverALegacyTargetValue() {
        val selection = PushOptionSelection(
            pushOptionValues = listOf("ci.skip", "merge_request.target=hotfix"),
            mrTarget = "formal",
        )

        assertEquals(
            listOf("ci.skip", "merge_request.target=formal"),
            selection.toPushOptionValues(),
        )
    }

    @Test
    fun legacyTargetValueIsStillReadWhenNoExplicitTargetIsSet() {
        val selection = PushOptionSelection(
            pushOptionValues = listOf("ci.skip", "mr.target=release/1.0"),
        )

        assertEquals("release/1.0", selection.resolvedMrTarget())
        assertEquals(
            listOf("ci.skip", "merge_request.target=release/1.0"),
            selection.toPushOptionValues(),
        )
    }
}
