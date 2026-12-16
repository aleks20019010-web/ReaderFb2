package com.nightread.app.data

import okhttp3.Call
import okhttp3.EventListener
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Безопасное управление флагом отмены синхронизации и мгновенная отмена активных HTTP-запросов.
 */
object SyncCancellationManager {
    private val isCancelled = AtomicBoolean(false)
    private val activeCalls = ConcurrentHashMap.newKeySet<Call>()
    private const val TAG = "SYNC_CANCEL"

    fun setCancelled(value: Boolean) {
        isCancelled.set(value)
        if (value) {
            val snapshot = activeCalls.toList()
            activeCalls.clear()
            android.util.Log.d(TAG, "Sync cancellation requested; cancelling ${snapshot.size} active HTTP calls")
            for (call in snapshot) {
                runCatching { call.cancel() }
            }
        }
    }

    fun isCancelled(): Boolean = isCancelled.get()

    fun reset() {
        isCancelled.set(false)
        activeCalls.clear()
    }

    fun registerCall(call: Call) {
        if (isCancelled.get()) {
            runCatching { call.cancel() }
            return
        }
        activeCalls.add(call)
        if (isCancelled.get()) {
            activeCalls.remove(call)
            runCatching { call.cancel() }
        }
    }

    fun unregisterCall(call: Call) {
        activeCalls.remove(call)
    }

    fun newOkHttpEventListenerFactory(): EventListener.Factory {
        return EventListener.Factory { call ->
            object : EventListener() {
                override fun callStart(call: Call) {
                    registerCall(call)
                }

                override fun callEnd(call: Call) {
                    unregisterCall(call)
                }

                override fun callFailed(call: Call, ioe: IOException) {
                    unregisterCall(call)
                }

                override fun canceled(call: Call) {
                    unregisterCall(call)
                }
            }
        }
    }
}
