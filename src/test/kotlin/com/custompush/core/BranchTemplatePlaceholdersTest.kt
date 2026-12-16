package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BranchTemplatePlaceholdersTest {

    @Test
    fun catalogueListsEveryRendererPlaceholderWithDescriptionAndExample() {
        assertEquals(
            listOf("{user}", "{author}", "{baseBranch}", "{group}", "{shortHash}", "{date}"),
            BranchTemplatePlaceholders.ALL.map { it.token },
        )
        assertTrue(BranchTemplatePlaceholders.ALL.all { it.description.isNotBlank() })
        assertTrue(BranchTemplatePlaceholders.ALL.all { it.example.isNotBlank() })
        assertEquals(
            BranchTemplatePlaceholders.ALL.size,
            BranchTemplatePlaceholders.ALL.map { it.token }.distinct().size,
        )
    }

    @Test
    fun everyCatalogueTokenIsUnderstoodByTheRendererInOrder() {
        val template = BranchTemplatePlaceholders.ALL.joinToString("_") { it.token }

        val rendered = AutoBranchNaming.renderBranch(
            template = template,
            user = "demo_user",
            author = "Demo Maintainer",
            baseBranch = "master",
            group = "222591",
            shortHash = "a1b2c3d",
            dateText = "20261216",
        )

        assertEquals("demo_user_Demo_Maintainer_master_222591_a1b2c3d_20261216", rendered)
        assertFalse(rendered.orEmpty().contains("{"))
    }

    @Test
    fun insertPlacesTokenAtCaretAndReturnsCaretAfterIt() {
        val insertion = BranchTemplatePlaceholders.insert(
            text = "a_{group}",
            selectionStart = 2,
            selectionEnd = 2,
            token = BranchTemplatePlaceholders.USER,
        )

        assertEquals("a_{user}{group}", insertion.text)
        assertEquals(8, insertion.caret)
        assertEquals("{user}", insertion.text.substring(2, insertion.caret))
    }

    @Test
    fun insertReplacesSelectedRangeInsteadOfDuplicatingIt() {
        val insertion = BranchTemplatePlaceholders.insert(
            text = "prefix_OLD_suffix",
            selectionStart = 7,
            selectionEnd = 10,
            token = BranchTemplatePlaceholders.DATE,
        )

        assertEquals("prefix_{date}_suffix", insertion.text)
        assertEquals(13, insertion.caret)
        assertEquals("{date}", insertion.text.substring(7, insertion.caret))
    }

    @Test
    fun insertClampsOutOfRangePositionsAndAcceptsReversedSelectionBounds() {
        val atEnd = BranchTemplatePlaceholders.insert("abc", 99, 99, "{group}")
        assertEquals("abc{group}", atEnd.text)
        assertEquals(10, atEnd.caret)

        val reversed = BranchTemplatePlaceholders.insert("abc", 3, 1, "{user}")
        assertEquals("a{user}", reversed.text)
        assertEquals(7, reversed.caret)

        val clamped = BranchTemplatePlaceholders.insert("abc", -5, 99, "{date}")
        assertEquals("{date}", clamped.text)
        assertEquals(6, clamped.caret)
    }

    @Test
    fun insertRejectsUnknownTokens() {
        assertThrows(IllegalArgumentException::class.java) {
            BranchTemplatePlaceholders.insert("text", 0, 0, "{unknown}")
        }
    }
}
