package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MrTargetReminderTest {

    @Test
    fun readsTheTargetFromPresetsAndFreeFormArguments() {
        assertEquals(
            "formal",
            MrTargetReminder.targetBranch(
                PushOptions(pushOptionValues = listOf("merge_request.create", "merge_request.target=formal")),
            ),
        )
        assertEquals(
            "hotfix",
            MrTargetReminder.targetBranch(PushOptions(otherArgs = listOf("-o", "merge_request.target=hotfix"))),
        )
        assertEquals(
            "release/1.0",
            MrTargetReminder.targetBranch(
                PushOptions(otherArgs = listOf("--push-option=merge_request.target=release/1.0")),
            ),
        )
        assertEquals(
            "mr-alias",
            MrTargetReminder.targetBranch(PushOptions(otherArgs = listOf("-o=mr.target=mr-alias"))),
        )
        assertEquals(
            "attached",
            MrTargetReminder.targetBranch(PushOptions(otherArgs = listOf("-omerge_request.target=attached"))),
        )
    }

    @Test
    fun canonicalOptionValueRoundTripsThroughTheSingleSelectModel() {
        assertEquals("formal", MrTargetReminder.targetInOption("merge_request.target=formal"))
        assertEquals("release/1.0", MrTargetReminder.targetInOption("mr.target=release/1.0"))
        assertNull(MrTargetReminder.targetInOption("merge_request.create"))
        assertEquals("merge_request.target=formal", MrTargetReminder.optionFor(" formal "))
    }

    @Test
    fun freeFormTargetWinsBecauseItRunsLastOnTheCommandLine() {
        val options = PushOptions(
            pushOptionValues = listOf("merge_request.target=formal"),
            otherArgs = listOf("-o", "mr.target=hotfix"),
        )
        assertEquals("hotfix", MrTargetReminder.targetBranch(options))
    }

    @Test
    fun equalTargetAndUpstreamNeedsNoReminder() {
        val options = PushOptions(pushOptionValues = listOf("merge_request.target=master"))
        assertNull(MrTargetReminder.mismatch(options, "origin/master", "origin"))
        assertNull(MrTargetReminder.mismatch(options, "master"))
        assertNull(MrTargetReminder.mismatch(options, "refs/heads/master"))
    }

    @Test
    fun differentTargetNeedsReminder() {
        val options = PushOptions(pushOptionValues = listOf("merge_request.target=formal"))
        val mismatch = MrTargetReminder.mismatch(options, "origin/master", "origin")
        assertEquals(MrTargetReminder.Mismatch(target = "formal", upstream = "master"), mismatch)
    }

    @Test
    fun noTargetOrNoUpstreamSkipsTheReminder() {
        assertNull(
            MrTargetReminder.mismatch(
                PushOptions(pushOptionValues = listOf("merge_request.create")),
                "origin/master",
                "origin",
            ),
        )
        assertNull(
            MrTargetReminder.mismatch(
                PushOptions(pushOptionValues = listOf("merge_request.target=formal")),
                null,
                "origin",
            ),
        )
        assertNull(
            MrTargetReminder.mismatch(
                PushOptions(pushOptionValues = listOf("merge_request.target=formal")),
                "   ",
                "origin",
            ),
        )
    }

    @Test
    fun dontAskAgainSuppressesTheReminder() {
        val options = PushOptions(pushOptionValues = listOf("merge_request.target=formal"))
        assertEquals(
            MrTargetReminder.Mismatch("formal", "master"),
            MrTargetReminder.check(options, "origin/master", "origin", dontAsk = false),
        )
        assertNull(MrTargetReminder.check(options, "origin/master", "origin", dontAsk = true))
    }

    @Test
    fun cleanModeAlwaysTargetsTheUpstreamBaseSoNoReminderIsShown() {
        val base = PushOptions(
            runHooks = false,
            forceWithLease = true,
            pushOptionValues = listOf("merge_request.target=formal"),
        )
        val clean = CleanPushOptions.forCleanBranch(base, "master")

        assertNull(MrTargetReminder.mismatch(clean, "origin/master", "origin"))
    }
}
