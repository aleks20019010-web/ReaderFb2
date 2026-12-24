package com.nightread.app.data

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Провайдер базы данных с правильным управлением внутренним хранилищем.
 */
class DatabaseProvider(private val context: Context) {

    companion object {
        private const val DATABASE_NAME = "books.db"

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
    }

    private fun buildDatabase(): AppDatabase {
        return Room.databaseBuilder(
            context.applicationContext,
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
                    runCatching { db.execSQL("PRAGMA temp_store = MEMORY") }
                    runCatching { db.execSQL("PRAGMA cache_size = -8000") }
                }
            })
            .setQueryExecutor(DatabaseExecutors.queryExecutor)
            .setTransactionExecutor(DatabaseExecutors.transactionExecutor)
            .build()
    }
}
