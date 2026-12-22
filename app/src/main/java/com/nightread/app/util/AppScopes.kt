package com.nightread.app.util

import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Shared supervised application scopes for short detached background operations
 * (widgets, shortcuts, preloading, sync cleanup) so work does not leak bare CoroutineScope instances.
 */
object AppScopes {
    private const val TAG = "AppScopes"

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Uncaught coroutine failure in supervised IO scope", throwable)
    }

    val io: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
}
