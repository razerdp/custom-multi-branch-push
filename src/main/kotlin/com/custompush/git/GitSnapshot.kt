package com.custompush.git

import com.custompush.core.AutoBranchIdentity
import com.custompush.core.BranchSuggestions
import com.custompush.core.CommitInfo

/**
 * Local-repository view used to open the dialog and to build push plans.
 * Deliberately contains no IntelliJ types.
 */
data class GitSnapshot(
    val repositoryName: String,
    val repositoryRootPath: String,
    val currentBranch: String,
    val headOid: String,
    val upstreamLocalName: String?,
    val upstreamBranchName: String?,
    val defaultRemote: String,
    val remoteNames: List<String>,
    val branchesByRemote: Map<String, List<String>>,
    val localBranchNames: List<String> = emptyList(),
    val defaultTargetBranch: String,
    val commits: List<CommitInfo>,
    val identity: AutoBranchIdentity = AutoBranchIdentity(null, null),
) {
    /**
     * Branch names offered by the target-branch combo for the default remote,
     * including local branches (formal/hotfix are often local and remote) and
     * the current default target.
     */
    val knownTargetBranches: List<String>
        get() = BranchSuggestions.merge(
            branchesByRemote[defaultRemote].orEmpty(),
            localBranchNames,
            defaultTargetBranch,
        )
}
