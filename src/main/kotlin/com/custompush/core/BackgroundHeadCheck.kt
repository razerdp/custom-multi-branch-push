package com.custompush.core

import java.util.concurrent.Executor

/**
 * Runs the live HEAD read on a background executor and delivers the result
 * through [uiDispatch], so the dialog can keep its EDT responsive.
 *
 * Both collaborators are injected: production wires the IntelliJ pooled thread
 * and EDT, while tests use a plain executor and a direct dispatcher to prove the
 * read never runs on the calling thread.
 */
class BackgroundHeadCheck<T>(
    private val executor: Executor,
    private val uiDispatch: (Runnable) -> Unit,
    private val readHead: () -> T?,
) {
    fun start(onResult: (T?) -> Unit) {
        try {
            executor.execute {
                val head = runCatching { readHead() }.getOrNull()
                uiDispatch { onResult(head) }
            }
        } catch (t: Throwable) {
            uiDispatch { onResult(null) }
        }
    }
}
