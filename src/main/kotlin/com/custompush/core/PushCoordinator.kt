package com.custompush.core

enum class PushStatus { SUCCESS, FAILED, SKIPPED, CANCELLED }

/**
 * One `git push` to run.
 *
 * @param mergeRequestTarget set when the push requests a merge request, so the
 *        result dialog can show the target branch
 * @param cleanTip tip of the prepared clean chain for a clean branch push
 * @param preparationError a clean group that could not be prepared; the push
 *        fails without running git (see [CleanBranchPushRunner])
 * @param mergeRequestTitle candidate title for a newly created merge request:
 *        the newest selected commit's subject for this target branch. It is
 *        applied as `merge_request.title` only when MR creation is requested and
 *        no explicit title option is present (see [MergeRequestTitle])
 */
data class PushCommand(
    val branch: String,
    val refspec: String,
    val commitCount: Int,
    val mergeRequestTarget: String? = null,
    val cleanTip: String? = null,
    val preparationError: String? = null,
    val mergeRequestTitle: String? = null,
)

data class PushAttemptResult(
    val status: PushStatus,
    val exitCode: Int? = null,
    val details: String = "",
)

data class PushCommandResult(
    val command: PushCommand,
    val status: PushStatus,
    val exitCode: Int?,
    val details: String,
)

fun interface PushRunner {
    fun run(command: PushCommand, isCancelled: () -> Boolean): PushAttemptResult
}

/**
 * Sequential, non atomic push state machine. Successful branches are never rolled
 * back; a failure stops the remaining commands unless [continueOnError] is set.
 */
class PushCoordinator(
    private val continueOnError: Boolean,
    private val runner: PushRunner,
) {
    fun execute(commands: List<PushCommand>, isCancelled: () -> Boolean = { false }): List<PushCommandResult> {
        val results = mutableListOf<PushCommandResult>()
        var stopped = false
        var stoppedStatus = PushStatus.SKIPPED
        var stopReason = "Skipped because an earlier branch failed."

        for (command in commands) {
            if (stopped) {
                results += PushCommandResult(command, stoppedStatus, null, stopReason)
                continue
            }
            if (isCancelled()) {
                results += PushCommandResult(command, PushStatus.CANCELLED, null, "Cancelled before this branch was pushed.")
                stopped = true
                stoppedStatus = PushStatus.CANCELLED
                stopReason = "Skipped because the push operation was cancelled."
                continue
            }

            val attempt = try {
                runner.run(command, isCancelled)
            } catch (t: Throwable) {
                PushAttemptResult(PushStatus.FAILED, null, t.message ?: t.toString())
            }
            results += PushCommandResult(command, attempt.status, attempt.exitCode, attempt.details)

            when (attempt.status) {
                PushStatus.SUCCESS -> {
                    if (isCancelled()) {
                        stopped = true
                        stoppedStatus = PushStatus.CANCELLED
                        stopReason = "Not pushed because the operation was cancelled."
                    }
                }
                PushStatus.FAILED -> {
                    if (!continueOnError) {
                        stopped = true
                        stoppedStatus = PushStatus.SKIPPED
                        stopReason = "Skipped because an earlier branch failed."
                    }
                }
                PushStatus.CANCELLED -> {
                    stopped = true
                    stoppedStatus = PushStatus.CANCELLED
                    stopReason = "Skipped because the push operation was cancelled."
                }
                PushStatus.SKIPPED -> {
                    stopped = true
                    stoppedStatus = PushStatus.SKIPPED
                    stopReason = "Skipped because an earlier branch was skipped."
                }
            }
        }
        return results
    }
}
