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
                val dbFile = AppDatabase.getDatabaseFile(context, "bookmarks.db")
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    BookmarkDatabase::class.java,
                    dbFile.absolutePath
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration()
                    .fallbackToDestructiveMigrationOnDowngrade()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
