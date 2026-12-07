package com.custompush.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities

class BackgroundHeadCheckTest {

    @Test
    fun slowHeadReadRunsOffTheEdtAndKeepsTheEventQueueAlive() {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "head-check-test")
        }
        try {
            val readStarted = CountDownLatch(1)
            val releaseRead = CountDownLatch(1)
            val callbackDone = CountDownLatch(1)
            val edtTick = CountDownLatch(1)
            val readWasEdt = AtomicBoolean(false)
            val callbackWasEdt = AtomicBoolean(false)
            val dispatched = AtomicBoolean(false)
            val result = AtomicReference<String?>()
            val check = BackgroundHeadCheck<String>(
                executor = executor,
                uiDispatch = {
                    dispatched.set(true)
                    SwingUtilities.invokeLater(it)
                },
                readHead = {
                    readWasEdt.set(SwingUtilities.isEventDispatchThread())
                    readStarted.countDown()
                    assertTrue("slow read was not released", releaseRead.await(5, TimeUnit.SECONDS))
                    "abc123"
                },
            )

            val startedAt = System.nanoTime()
            SwingUtilities.invokeAndWait {
                check.start {
                    callbackWasEdt.set(SwingUtilities.isEventDispatchThread())
                    result.set(it)
                    callbackDone.countDown()
                }
                // If start() blocked the EDT, this marker would not run until the
                // slow read finished.
                SwingUtilities.invokeLater { edtTick.countDown() }
            }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

            assertTrue("start() blocked the EDT for ${elapsedMs}ms", elapsedMs < 500)
            assertTrue("read did not start", readStarted.await(2, TimeUnit.SECONDS))
            assertFalse("HEAD read ran on the EDT", readWasEdt.get())
            assertTrue("the EDT was blocked during the slow read", edtTick.await(2, TimeUnit.SECONDS))
            assertFalse("callback arrived before the slow read finished", callbackDone.await(150, TimeUnit.MILLISECONDS))

            releaseRead.countDown()
            assertTrue("callback did not arrive", callbackDone.await(3, TimeUnit.SECONDS))
            assertEquals("abc123", result.get())
            assertTrue("result was not dispatched through uiDispatch", dispatched.get())
            assertTrue("callback was not delivered on the EDT", callbackWasEdt.get())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun readFailureIsReportedAsNullWithoutThrowing() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            val callbackDone = CountDownLatch(1)
            val result = AtomicReference<String?>()
            val check = BackgroundHeadCheck<String>(
                executor = executor,
                uiDispatch = { it.run() },
                readHead = { error("git unavailable") },
            )
            check.start {
                result.set(it)
                callbackDone.countDown()
            }
            assertTrue(callbackDone.await(3, TimeUnit.SECONDS))
            assertEquals(null, result.get())
        } finally {
            executor.shutdownNow()
        }
    }
}
