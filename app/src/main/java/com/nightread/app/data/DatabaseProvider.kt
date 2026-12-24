package com.nightread.app.data

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File
import java.io.RandomAccessFile

/**
 * Провайдер базы данных с правильным управлением внутренним хранилищем.
 */
class DatabaseProvider(private val context: Context) {

    companion object {
        private const val TAG = "DatabaseProvider"
        private const val DATABASE_NAME = "books.db"
        private const val TARGET_DB_VERSION = 18

        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val LOCK = Any()

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(LOCK) {
                INSTANCE ?: DatabaseProvider(context).buildDatabase().also {
                    INSTANCE = it
                }
            }
        }

        internal fun clearInstance() {
            synchronized(LOCK) {
                INSTANCE = null
            }
        }

        internal fun backupDatabaseBeforeUpgradeIfNeeded(
            dbFile: File,
            targetVersion: Int,
            tag: String = TAG
        ) {
            if (!dbFile.exists() || dbFile.length() < 100L) return
            val diskVersion = readSqliteUserVersion(dbFile)
            if (diskVersion <= 0 || diskVersion == targetVersion) return

            val parent = dbFile.parentFile ?: return
            val backupFile = File(parent, "${dbFile.name}.pre_v${diskVersion}.bak")
            val tmpFile = File(parent, "${dbFile.name}.pre_v${diskVersion}.tmp")
            try {
                if (!backupFile.exists() || backupFile.length() == 0L) {
                    dbFile.copyTo(tmpFile, overwrite = true)
                    if (backupFile.exists()) backupFile.delete()
                    if (!tmpFile.renameTo(backupFile)) {
                        tmpFile.delete()
                    }
                    val walFile = File(parent, "${dbFile.name}-wal")
                    if (walFile.exists() && walFile.length() > 0L) {
                        walFile.copyTo(File(parent, "${dbFile.name}-wal.pre_v${diskVersion}.bak"), overwrite = true)
                    }
                    Log.i(tag, "Created pre-migration backup for ${dbFile.name} (v$diskVersion -> v$targetVersion)")
                }
            } catch (e: Throwable) {
                Log.w(tag, "Failed creating pre-migration backup for ${dbFile.name}", e)
                runCatching { tmpFile.delete() }
            }
        }

        private fun readSqliteUserVersion(dbFile: File): Int {
            return try {
                RandomAccessFile(dbFile, "r").use { raf ->
                    if (raf.length() < 64L) return 0
                    raf.seek(60L)
                    raf.readInt()
                }
            } catch (_: Throwable) {
                0
            }
        }
    }

    private fun buildDatabase(): AppDatabase {
        val appContext = context.applicationContext
        backupDatabaseBeforeUpgradeIfNeeded(
            dbFile = appContext.getDatabasePath(DATABASE_NAME),
            targetVersion = TARGET_DB_VERSION,
            tag = TAG
        )

        return Room.databaseBuilder(
            appContext,
            AppDatabase::class.java,
            DATABASE_NAME
        )
            .addMigrations(*DatabaseMigrations.getAllMigrations())
            .fallbackToDestructiveMigration()
            .fallbackToDestructiveMigrationOnDowngrade()
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .addCallback(object : RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    super.onOpen(db)
                    runCatching { db.query("PRAGMA busy_timeout = 5000").close() }
                    runCatching { db.execSQL("PRAGMA synchronous = NORMAL") }
                    runCatching { db.execSQL("PRAGMA temp_store = MEMORY") }
                    runCatching { db.execSQL("PRAGMA cache_size = -8000") }
                }
            })
            .setQueryExecutor(DatabaseExecutors.queryExecutor)
            .setTransactionExecutor(DatabaseExecutors.transactionExecutor)
            .build()
    }
}
