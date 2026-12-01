package com.nightread.app.data

import android.content.Context
import androidx.room.Room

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
    }

    private fun buildDatabase(): AppDatabase {
        return Room.databaseBuilder(
            context.applicationContext,
            AppDatabase::class.java,
            DATABASE_NAME
        )
            .addMigrations(*DatabaseMigrations.getAllMigrations())
            .setQueryExecutor(DatabaseExecutors.queryExecutor)
            .setTransactionExecutor(DatabaseExecutors.transactionExecutor)
            .fallbackToDestructiveMigration()
            .build()
    }
}
