package com.nightread.app

import android.app.Application
import android.util.Log
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import com.nightread.app.data.SettingsManager
import com.nightread.app.data.ThemeManager
import java.io.PrintWriter
import java.io.StringWriter
import kotlinx.coroutines.launch

class MainApplication : Application(), ImageLoaderFactory, androidx.work.Configuration.Provider {
    
    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()
    
    var bookScanner: com.nightread.app.scanner.LibraryScanner? = null

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(this.cacheDir.resolve("image_cache"))
                    .maxSizePercent(0.05)
                    .build()
            }
            .allowRgb565(true)
            .allowHardware(true)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .respectCacheHeaders(false)
            .crossfade(150)
            .build()
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        try {
            SettingsManager.applyLocale(this)
        } catch (e: Exception) {
            Log.e("MainApplication", "Error applying locale in attachBaseContext", e)
        }
    }

    override fun onCreate() {
        super.onCreate()
        
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                val pw = PrintWriter(sw)
                throwable.printStackTrace(pw)
                val crashLog = sw.toString()
                
                val prefs = getSharedPreferences("crash_prefs", Context.MODE_PRIVATE)
                prefs.edit().putString("last_crash", crashLog).commit()
            } catch (e: Exception) {
                // Ignore
            }
            defaultHandler?.uncaughtException(thread, throwable)
        }

        val prefs = getSharedPreferences("crash_prefs", Context.MODE_PRIVATE)
        if (prefs.contains("last_crash")) {
            // If there's a crash, we still want to initialize essentials like ThemeManager
        }

        Log.d("MainApplication", "MainApplication onCreate: Initializing app.")

        // Apply theme immediately on startup before first frame
        ThemeManager.applyTheme(this)

        // Defer non-blocking startup housekeeping (cache cleanup, WorkManager scheduling) to background IO
        val appCtx = applicationContext
        com.nightread.app.util.AppScopes.io.launch {
            try {
                androidx.work.WorkManager.getInstance(appCtx).cancelAllWorkByTag("YandexSyncWork")
                (appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager)?.cancel(2002)

                if (com.nightread.app.data.SyncSettingsManager.isSyncing(appCtx)) {
                    Log.w("SYNC_ERROR", "Detected interrupted sync during application startup. Resetting flag and cleaning cache.")
                    com.nightread.app.data.SyncSettingsManager.setSyncing(appCtx, false)
                    com.nightread.app.data.SyncSettingsManager.setInterruptedFlag(appCtx, true)
                    com.nightread.app.data.YandexSyncState.reset()

                    appCtx.cacheDir.listFiles()?.forEach { file ->
                        if (file.name.startsWith("temp_sha_") || file.name.startsWith("temp_down_")) {
                            file.delete()
                        }
                    }
                }
            } catch (e: Throwable) {
                Log.e("SYNC_ERROR", "Error during sync state cleanup on app startup", e)
            }

            runCatching { appCtx.deleteDatabase("sync_progress.db") }

            // Schedule automatic background book discovery (periodic + instant MediaStore watcher)
            runCatching {
                com.nightread.app.service.AutoDiscoveryWorker.schedule(appCtx)
                com.nightread.app.service.AutoDiscoveryWorker.scheduleContentTriggered(appCtx)
            }

            // Ensure scheduled auto-sync alarms/workers are active on app startup
            runCatching {
                if (SettingsManager.isAnyAutoSyncEnabled(appCtx)) {
                    com.nightread.app.service.AutoSyncScheduler.scheduleAutoSync(appCtx, forceReplace = false)
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        com.nightread.app.data.ReaderDocumentCache.onTrimMemory(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        com.nightread.app.data.ReaderDocumentCache.clear()
    }
}
