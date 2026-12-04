package com.custompush.git

import org.junit.Assert.assertEquals
import org.junit.Test

class GitSnapshotTest {

    @Test
    fun knownTargetBranchesMergesRemoteLocalAndFallback() {
        val snapshot = GitSnapshot(
            repositoryName = "demo-project",
            repositoryRootPath = "/workspace/demo-project",
            currentBranch = "master",
            headOid = "0123456789abcdef0123456789abcdef01234567",
            upstreamLocalName = "origin/master",
            upstreamBranchName = "master",
            defaultRemote = "origin",
            remoteNames = listOf("origin"),
            branchesByRemote = mapOf("origin" to listOf("formal", "master")),
            localBranchNames = listOf("hotfix", "master"),
            defaultTargetBranch = "master",
            commits = emptyList(),
        )
        assertEquals(listOf("formal", "hotfix", "master"), snapshot.knownTargetBranches)
    }
}
