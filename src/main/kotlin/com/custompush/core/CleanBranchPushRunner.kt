package com.custompush.core

/**
 * Push runner for clean branch groups.
 *
 * A group that could not be prepared (conflict, error or cancelled) has no clean
 * tip to push, so it is reported as [PushStatus.FAILED] before any git command
 * runs. [PushCoordinator] then applies its usual serial stop/continueOnError
 * behaviour, exactly like a real push failure.
 */
class CleanBranchPushRunner(private val delegate: PushRunner) : PushRunner {

    override fun run(command: PushCommand, isCancelled: () -> Boolean): PushAttemptResult {
        command.preparationError?.let { return PushAttemptResult(PushStatus.FAILED, null, it) }
        return delegate.run(command, isCancelled)
    }
}
