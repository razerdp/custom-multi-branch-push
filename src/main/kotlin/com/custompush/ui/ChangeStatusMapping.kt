package com.custompush.ui

import com.custompush.core.ChangeCategory
import com.custompush.core.ChangeStatus
import com.custompush.core.CommitFileChange
import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.vcs.FileStatus
import javax.swing.Icon

/** Native IntelliJ FileStatus colours and file-type icons for a changed file. */
object ChangeStatusMapping {
    fun fileStatus(change: CommitFileChange): FileStatus = when (ChangeStatus.category(change.status)) {
        ChangeCategory.ADDED -> FileStatus.ADDED
        ChangeCategory.DELETED -> FileStatus.DELETED
        ChangeCategory.RENAMED, ChangeCategory.COPIED, ChangeCategory.MODIFIED -> FileStatus.MODIFIED
    }

    /**
     * Uses the IDE file-type icon, like the VCS changed-files views; the status
     * itself is carried by the text colour from [fileStatus].
     */
    fun icon(change: CommitFileChange): Icon {
        val fileName = change.path.substringAfterLast('/').ifEmpty { change.path }
        val fileType = FileTypeManager.getInstance().getFileTypeByFileName(fileName)
        return fileType.icon ?: AllIcons.FileTypes.Any_type
    }
}
