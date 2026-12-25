package com.phoneuse.virtual

import android.annotation.SuppressLint
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Parcel
import android.util.Log

/**
 * v0.0.90 (Mika's `DisplayOrientationWatch` + `CoalescedScan`): while our virtual display is up, watches for the
 * orientation the top task on it asks for and for task/window changes, and calls [sync] (which reads the top task
 * and freezes the display rotation).
 *
 * It reads no app content and never moves the task focus. A task-stack listener (the hidden
 * `android.app.ITaskStackListener$Stub`, reflected) gives the exact callback when it can be registered; when it
 * cannot, a 500 ms poll runs only while [active] is true. Callbacks and polls are coalesced: a burst of events runs
 * one scan 50 ms after the first. The watch stops with [close] when the last display is released, and the poll also
 * stops by itself when [active] turns false (the display was released).
 */
@SuppressLint("PrivateApi")
internal class DisplayOrientationWatch(
    private val taskManager: Any,
    private val active: () -> Boolean,
    private val onRequestedOrientation: (taskId: Int, orientation: Int) -> Unit = { _, _ -> },
    private val onTaskRemoved: (taskId: Int) -> Unit = {},
    private val sync: () -> Unit,
) {
    private val thread = HandlerThread("daisy-display-orientation").apply { start() }
    private val handler = Handler(thread.looper)
    @Volatile private var closed = false

    /** CoalescedScan: a burst of events schedules one scan 50 ms after the first; later events do not push it back. */
    private val scanRunnable = Runnable {
        synchronized(scanLock) { scanQueued = false }
        if (!closed) runCatching(sync).onFailure { Log.w(TAG, "display orientation scan failed", it) }
    }
    private val scanLock = Any()
    private var scanQueued = false
    private fun requestScan() {
        if (closed) return
        synchronized(scanLock) {
            if (scanQueued) return
            scanQueued = true
        }
        handler.postDelayed(scanRunnable, SCAN_DELAY_MS)
    }

    private val requestedOrientationTransactions = setOfNotNull(
        transactionCode("onActivityRequestedOrientationChanged"),
        transactionCode("onTaskRequestedOrientationChanged"),
    )
    private val taskRemovedTransaction = transactionCode("onTaskRemoved")

    private val signal = object : Binder() {
        init {
            attachInterface(null, TASK_LISTENER)
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code in requestedOrientationTransactions) {
                runCatching {
                    data.enforceInterface(TASK_LISTENER)
                    onRequestedOrientation(data.readInt(), data.readInt())
                }.onFailure { Log.w(TAG, "display orientation callback rejected", it) }
                requestScan()
                return true
            }
            if (code == taskRemovedTransaction) {
                runCatching {
                    data.enforceInterface(TASK_LISTENER)
                    onTaskRemoved(data.readInt())
                }.onFailure { Log.w(TAG, "task removal callback rejected", it) }
                requestScan()
                return true
            }
            if (code in IBinder.FIRST_CALL_TRANSACTION..IBinder.LAST_CALL_TRANSACTION) {
                requestScan()
                return true
            }
            return super.onTransact(code, data, reply, flags)
        }
    }

    private val listener = runCatching {
        Class.forName("android.app.ITaskStackListener\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, signal)
    }.getOrNull()

    private val listening = listener != null && runCatching {
        taskManager.javaClass.methods.first { it.name == "registerTaskStackListener" }.invoke(taskManager, listener)
    }.isSuccess

    private val poll = object : Runnable {
        override fun run() {
            if (closed || !active()) return
            requestScan()
            handler.postDelayed(this, POLL_MS)
        }
    }

    init {
        if (listening) requestScan() else handler.post(poll)
    }

    fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        if (listening) runCatching {
            taskManager.javaClass.methods.first { it.name == "unregisterTaskStackListener" }.invoke(taskManager, listener)
        }
        thread.quitSafely()
    }

    private companion object {
        const val TAG = "PhoneUse"
        const val POLL_MS = 500L
        const val SCAN_DELAY_MS = 50L
        const val TASK_LISTENER = "android.app.ITaskStackListener"

        fun transactionCode(callback: String): Int? = runCatching {
            Class.forName("android.app.ITaskStackListener\$Stub")
                .getDeclaredField("TRANSACTION_$callback").apply { isAccessible = true }.getInt(null)
        }.getOrNull()
    }
}
