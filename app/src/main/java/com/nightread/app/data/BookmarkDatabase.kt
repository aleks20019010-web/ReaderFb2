package com.nightread.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [BookmarkEntity::class], version = 2, exportSchema = false)
abstract class BookmarkDatabase : RoomDatabase() {
    abstract fun bookmarkDao(): BookmarkDao

    companion object {
        @Volatile
        private var INSTANCE: BookmarkDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `syncUuid` TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `updatedAt` INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `isDeleted` INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `anchorSnippet` TEXT NOT NULL DEFAULT ''")
                database.execSQL("UPDATE `bookmarks` SET `updatedAt` = `timestamp` WHERE `updatedAt` = 0")
                database.execSQL(
                    "UPDATE `bookmarks` SET `syncUuid` = lower(" +
                        "hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)), 2) || " +
                        "'-a' || substr(hex(randomblob(2)), 2) || '-' || hex(randomblob(6))" +
                        ") WHERE `syncUuid` = ''"
                )
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_bookSha1` ON `bookmarks` (`bookSha1`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_syncUuid` ON `bookmarks` (`syncUuid`)")
            }
        }

        fun getDatabase(context: Context): BookmarkDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: run {
                    val appContext = context.applicationContext
                    val dbFile = AppDatabase.getDatabaseFile(appContext, "bookmarks.db")
                    DatabaseProvider.backupDatabaseBeforeUpgradeIfNeeded(
                        dbFile = dbFile,
                        targetVersion = 2,
                        tag = "BookmarkDatabase"
                    )
                    val instance = Room.databaseBuilder(
                        appContext,
                        BookmarkDatabase::class.java,
                        dbFile.absolutePath
                    )
                        .addMigrations(MIGRATION_1_2)
                        .fallbackToDestructiveMigration()
                        .fallbackToDestructiveMigrationOnDowngrade()
                        .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                        .addCallback(object : RoomDatabase.Callback() {
                            override fun onOpen(db: SupportSQLiteDatabase) {
                                super.onOpen(db)
                                runCatching { db.query("PRAGMA busy_timeout = 5000").close() }
                                runCatching { db.execSQL("PRAGMA synchronous = NORMAL") }
                                runCatching { db.execSQL("PRAGMA temp_store = MEMORY") }
                                runCatching { db.execSQL("PRAGMA cache_size = -4000") }
                            }
                        })
                        .setQueryExecutor(DatabaseExecutors.queryExecutor)
                        .setTransactionExecutor(DatabaseExecutors.transactionExecutor)
                        .build()
                    INSTANCE = instance
                    instance
                }
            }
        }
    }
}
