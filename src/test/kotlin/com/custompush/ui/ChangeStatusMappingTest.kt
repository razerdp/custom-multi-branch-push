package com.custompush.ui

import com.custompush.core.ChangeCategory
import com.custompush.core.ChangeStatus
import com.custompush.core.CommitFileChange
import com.intellij.openapi.vcs.FileStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ChangeStatusMappingTest {

    private fun change(code: Char) = CommitFileChange("file.txt", null, code)

    @Test
    fun mapsGitStatusLettersToPlatformFileStatuses() {
        assertEquals(FileStatus.ADDED, ChangeStatusMapping.fileStatus(change('A')))
        assertEquals(FileStatus.DELETED, ChangeStatusMapping.fileStatus(change('D')))
        assertEquals(FileStatus.MODIFIED, ChangeStatusMapping.fileStatus(change('M')))
        assertEquals(FileStatus.MODIFIED, ChangeStatusMapping.fileStatus(change('R')))
        assertEquals(FileStatus.MODIFIED, ChangeStatusMapping.fileStatus(change('C')))

        assertEquals(ChangeCategory.ADDED, ChangeStatus.category('A'))
        assertEquals(ChangeCategory.DELETED, ChangeStatus.category('D'))
        assertEquals(ChangeCategory.RENAMED, ChangeStatus.category('R'))
        assertEquals(ChangeCategory.COPIED, ChangeStatus.category('C'))
        assertEquals(ChangeCategory.MODIFIED, ChangeStatus.category('M'))
        assertEquals(ChangeCategory.MODIFIED, ChangeStatus.category('T'))
    }

    @Test
    fun statusIconsArePlatformIcons() {
        listOf('A', 'M', 'D', 'R', 'C').forEach { code ->
            assertNotNull(ChangeStatusMapping.icon(change(code)))
        }
    }

    @Test
    fun labelsCoverRenameAndTypeChanges() {
        assertEquals("Renamed", ChangeStatus.label('R'))
        assertEquals("Copied", ChangeStatus.label('C'))
        assertEquals("Type changed", ChangeStatus.label('T'))
    }
}
