package com.sza.knc.desktop.game

import com.sza.knc.desktop.DesktopLog
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Writes saves off the UI thread. Requests coalesce: a burst of moves writes only the newest state,
 * and [close] waits for the last pending write so that closing the window never loses a turn.
 */
class DesktopSaveQueue(private val write: (DesktopSavedState) -> Unit) : AutoCloseable {
    private val pending = AtomicReference<DesktopSavedState?>(null)
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, THREAD_NAME).apply { isDaemon = true }
    }

    fun submit(saved: DesktopSavedState) {
        if (pending.getAndSet(saved) != null) return
        try {
            executor.execute { drain() }
        } catch (exception: RejectedExecutionException) {
            DesktopLog.warn("A save was requested after the save queue closed", exception)
        }
    }

    override fun close() {
        executor.shutdown()
        try {
            if (!executor.awaitTermination(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                DesktopLog.warn("The last save did not finish within $CLOSE_TIMEOUT_SECONDS seconds")
            }
        } catch (exception: InterruptedException) {
            Thread.currentThread().interrupt()
            DesktopLog.warn("Waiting for the last save was interrupted", exception)
        }
    }

    private fun drain() {
        val next = pending.getAndSet(null) ?: return
        try {
            write(next)
        } catch (exception: IOException) {
            DesktopLog.warn("The game could not be saved", exception)
        }
    }

    private companion object {
        const val THREAD_NAME = "knc-desktop-save"
        const val CLOSE_TIMEOUT_SECONDS = 5L
    }
}
