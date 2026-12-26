package com.nightread.app.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class RoomDatabaseAndMigrationsTest {

    private lateinit var context: Context
    private lateinit var appDb: AppDatabase
    private lateinit var bookmarkDb: BookmarkDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        appDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        bookmarkDb = Room.inMemoryDatabaseBuilder(context, BookmarkDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        appDb.close()
        bookmarkDb.close()
    }

    @Test
    fun bookDao_importBatchDeduplicatesAndReturnsDuplicatePaths() = runBlocking {
        val bookDao = appDb.bookDao()

        val initial = BookEntity(
            sha1 = "sha-orig",
            title = "Дюна",
            author = "Фрэнк Герберт",
            filePath = "/books/dune.fb2",
            fileSize = 500_000L,
            currentProgressChar = 1200,
            totalCharacters = 10_000
        )
        assertTrue(bookDao.importOrUpdateBookReturningIsNew(initial))
        assertFalse(bookDao.insertBookIfUnique(initial))

        val incomingDuplicateByMeta = BookEntity(
            sha1 = "sha-dup-meta",
            title = "Дюна",
            author = "Фрэнк Герберт",
            filePath = "/downloads/dune_copy.epub",
            fileSize = 500_000L,
            currentProgressChar = 0,
            totalCharacters = 10_000
        )
        val newUnique = BookEntity(
            sha1 = "sha-2",
            title = "Мессия Дюны",
            author = "Фрэнк Герберт",
            filePath = "/books/dune_messiah.fb2",
            fileSize = 320_000L
        )

        val result = bookDao.importOrUpdateBooksWithResult(listOf(incomingDuplicateByMeta, newUnique))

        assertEquals(1, result.addedCount)
        assertEquals(2, bookDao.getBooksCount())
        assertTrue(result.duplicateFilePaths.isNotEmpty())
        assertNotNull(bookDao.getBookBySha1("sha-2"))
    }

    @Test
    fun bookDao_readingAndFinishedQueriesRespect98PercentBoundaryAndSeriesOrder() = runBlocking {
        val bookDao = appDb.bookDao()

        val readingBook = BookEntity(
            sha1 = "reading-1",
            title = "Том 2",
            author = "Автор А",
            series = "Хроники",
            seriesIndex = 2,
            currentProgressChar = 9_700,
            totalCharacters = 10_000, // 97.0% -> reading
            lastReadTime = 2000L
        )
        val finishedBook = BookEntity(
            sha1 = "finished-1",
            title = "Том 1",
            author = "Автор А",
            series = "Хроники",
            seriesIndex = 1,
            currentProgressChar = 9_800,
            totalCharacters = 10_000, // 98.0% -> read/finished
            lastReadTime = 3000L
        )
        val nullIndexBook = BookEntity(
            sha1 = "series-null",
            title = "Приложение",
            author = "Автор А",
            series = "Хроники",
            seriesIndex = null,
            currentProgressChar = 0,
            totalCharacters = 10_000,
            lastReadTime = 1000L
        )

        bookDao.insertBooks(listOf(readingBook, finishedBook, nullIndexBook))

        val readingList = bookDao.getReadingBooks().first()
        val finishedList = bookDao.getReadBooks().first()
        assertEquals(listOf("reading-1"), readingList.map { it.sha1 })
        assertEquals(listOf("finished-1"), finishedList.map { it.sha1 })

        bookDao.updateProgressAndPage("reading-1", charOffset = 9_900, pageIndex = 42, totalChars = 10_000, timestamp = 5000L)
        assertEquals(emptyList<String>(), bookDao.getReadingBooks().first().map { it.sha1 })
        assertEquals(listOf("reading-1", "finished-1"), bookDao.getReadBooks().first().map { it.sha1 })

        val bySeries = bookDao.getBooksBySeriesSync("Хроники")
        assertEquals(listOf("finished-1", "reading-1", "series-null"), bySeries.map { it.sha1 })

        val searched = bookDao.searchBooks("%Том%").first()
        assertEquals(2, searched.size)
    }

    @Test
    fun bookDao_applyDeduplicationBatchUpdatesSurvivorsAndDeletesDuplicates() = runBlocking {
        val bookDao = appDb.bookDao()
        val survivor = BookEntity(sha1 = "s1", title = "Выжившая", isFavorite = false)
        val dup1 = BookEntity(sha1 = "d1", title = "Дубль 1")
        val dup2 = BookEntity(sha1 = "d2", title = "Дубль 2")
        bookDao.insertBooks(listOf(survivor, dup1, dup2))

        bookDao.applyDeduplicationBatch(
            survivorsToUpdate = listOf(survivor.copy(isFavorite = true)),
            duplicateSha1sToDelete = listOf("d1", "d2")
        )

        assertEquals(1, bookDao.getBooksCount())
        val updated = bookDao.getBookBySha1("s1")
        assertNotNull(updated)
        assertTrue(updated!!.isFavorite)
        assertNull(bookDao.getBookBySha1("d1"))
        assertNull(bookDao.getBookBySha1("d2"))
    }

    @Test
    fun noteDao_softDeleteAndPurgeRespectTombstoneCutoff() = runBlocking {
        val noteDao = appDb.noteDao()
        val oldDeletedId = noteDao.insertNote(
            NoteEntity(
                bookId = "b1",
                bookTitle = "Книга 1",
                selectedText = "Старая цитата",
                noteText = "",
                charOffset = 10,
                syncUuid = "uuid-old",
                updatedAt = 1_000L,
                isDeleted = false
            )
        ).toInt()
        val recentDeletedId = noteDao.insertNote(
            NoteEntity(
                bookId = "b1",
                bookTitle = "Книга 1",
                selectedText = "Свежая цитата",
                noteText = "Комментарий",
                charOffset = 20,
                syncUuid = "uuid-recent",
                updatedAt = 5_000L,
                isDeleted = false
            )
        ).toInt()
        noteDao.insertNote(
            NoteEntity(
                bookId = "b1",
                bookTitle = "Книга 1",
                selectedText = "Активная цитата",
                noteText = "Важно",
                charOffset = 30,
                syncUuid = "uuid-active",
                updatedAt = 6_000L,
                isDeleted = false
            )
        )

        noteDao.softDeleteNoteById(oldDeletedId, deletedAt = 1_500L)
        noteDao.softDeleteNoteById(recentDeletedId, deletedAt = 9_500L)

        assertEquals(listOf("uuid-active"), noteDao.getAllNotesSync().map { it.syncUuid })
        assertEquals(3, noteDao.getAllNotesIncludingDeletedSync().size)
        assertNotNull(noteDao.getNoteBySyncUuid("uuid-active"))

        noteDao.purgeOldDeletedNotes(cutoffMs = 5_000L)

        val remainingAll = noteDao.getAllNotesIncludingDeletedSync().map { it.syncUuid }.toSet()
        assertEquals(setOf("uuid-recent", "uuid-active"), remainingAll)
    }

    @Test
    fun bookmarkDao_softDeleteAtOffsetAndPurgeWorkAsExpected() = runBlocking {
        val dao = bookmarkDb.bookmarkDao()
        dao.insertBookmarks(
            listOf(
                BookmarkEntity(
                    bookSha1 = "b1",
                    bookTitle = "Книга",
                    charOffset = 100,
                    pageIndex = 2,
                    snippet = "Первый отрывок",
                    syncUuid = "bm-1",
                    updatedAt = 1_000L
                ),
                BookmarkEntity(
                    bookSha1 = "b1",
                    bookTitle = "Книга",
                    charOffset = 200,
                    pageIndex = 4,
                    snippet = "Второй отрывок",
                    syncUuid = "bm-2",
                    updatedAt = 9_000L
                )
            )
        )

        dao.softDeleteBookmarkAtOffset("b1", 100, deletedAt = 2_000L)
        assertEquals(listOf("bm-2"), dao.getAllBookmarksSync().map { it.syncUuid })
        assertEquals(2, dao.getAllBookmarksIncludingDeletedSync().size)

        dao.purgeOldDeletedBookmarks(cutoffMs = 5_000L)
        assertEquals(listOf("bm-2"), dao.getAllBookmarksIncludingDeletedSync().map { it.syncUuid })
    }

    @Test
    fun databaseMigrations_15To18PreserveProgressCreateIndexesAndBackfillNoteSyncFields() {
        val dbFile = File(context.filesDir, "migration_test_15_18.db").apply { delete() }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : SupportSQLiteOpenHelper.Callback(15) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `books` (
                                `sha1` TEXT NOT NULL PRIMARY KEY,
                                `title` TEXT NOT NULL,
                                `author` TEXT,
                                `coverGradientStart` TEXT NOT NULL DEFAULT '#FF6B6B',
                                `coverGradientEnd` TEXT NOT NULL DEFAULT '#4D96FF',
                                `category` TEXT NOT NULL DEFAULT 'Классика',
                                `currentProgressChar` INTEGER NOT NULL DEFAULT 0,
                                `totalCharacters` INTEGER NOT NULL DEFAULT 0,
                                `lastReadTime` INTEGER NOT NULL DEFAULT 0,
                                `filePath` TEXT,
                                `series` TEXT,
                                `language` TEXT,
                                `fileSize` INTEGER NOT NULL DEFAULT 0,
                                `review` TEXT,
                                `isFavorite` INTEGER NOT NULL DEFAULT 0,
                                `coverPath` TEXT,
                                `seriesIndex` INTEGER,
                                `annotation` TEXT,
                                `currentPageIndex` INTEGER NOT NULL DEFAULT 0,
                                `isNew` INTEGER NOT NULL DEFAULT 0,
                                `summary` TEXT,
                                `characters` TEXT,
                                `chapterDescriptions` TEXT,
                                `tags` TEXT,
                                `isWantToRead` INTEGER NOT NULL DEFAULT 0,
                                `dateAdded` INTEGER NOT NULL DEFAULT 0
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `notes` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `bookId` TEXT NOT NULL,
                                `bookTitle` TEXT NOT NULL,
                                `selectedText` TEXT NOT NULL,
                                `noteText` TEXT NOT NULL,
                                `charOffset` INTEGER NOT NULL,
                                `timestamp` INTEGER NOT NULL,
                                `locatorJson` TEXT,
                                `color` INTEGER NOT NULL DEFAULT -4264
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `reading_progress` (
                                `bookId` INTEGER PRIMARY KEY,
                                `pageIndex` INTEGER NOT NULL,
                                `totalPages` INTEGER NOT NULL,
                                `timestamp` INTEGER NOT NULL,
                                `textOffset` INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        try {
            val db = helper.writableDatabase
            db.execSQL("INSERT INTO reading_progress (bookId, pageIndex, totalPages, timestamp, textOffset) VALUES (42, 7, 100, 123456, 789)")
            db.execSQL("INSERT INTO notes (bookId, bookTitle, selectedText, noteText, charOffset, timestamp) VALUES ('b42', 'Название', 'Цитата', 'Заметка', 55, 777000)")

            val migrations = DatabaseMigrations.getAllMigrations()
            val m15to16 = migrations.first { it.startVersion == 15 && it.endVersion == 16 }
            val m16to17 = migrations.first { it.startVersion == 16 && it.endVersion == 17 }
            val m17to18 = migrations.first { it.startVersion == 17 && it.endVersion == 18 }

            m15to16.migrate(db)
            m16to17.migrate(db)
            m17to18.migrate(db)

            db.query("SELECT bookId, pageIndex, totalPages, timestamp, textOffset FROM reading_progress").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("42", c.getString(0))
                assertEquals(7, c.getInt(1))
                assertEquals(100, c.getInt(2))
                assertEquals(123456L, c.getLong(3))
                assertEquals(789, c.getInt(4))
            }

            db.query("SELECT syncUuid, updatedAt, isDeleted, anchorSnippet FROM notes").use { c ->
                assertTrue(c.moveToFirst())
                val uuid = c.getString(0)
                assertTrue(uuid.isNotBlank() && uuid.contains("-"))
                assertEquals(777000L, c.getLong(1))
                assertEquals(0, c.getInt(2))
                assertEquals("", c.getString(3))
            }

            val indexNames = HashSet<String>()
            db.query("SELECT name FROM sqlite_master WHERE type='index'").use { c ->
                while (c.moveToNext()) indexNames.add(c.getString(0))
            }
            assertTrue("index_books_lastReadTime" in indexNames)
            assertTrue("index_books_title" in indexNames)
            assertTrue("index_notes_bookId_charOffset" in indexNames)
            assertTrue("index_notes_syncUuid" in indexNames)
        } finally {
            helper.close()
            dbFile.delete()
        }
    }

    @Test
    fun databaseProvider_backupDatabaseBeforeUpgradeCreatesBackupOnlyOnVersionMismatch() {
        val dir = File(context.filesDir, "backup_upgrade_test").apply {
            deleteRecursively()
            mkdirs()
        }
        val dbFile = File(dir, "books_test.db")
        val sqlite = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            sqlite.execSQL("CREATE TABLE t(id INTEGER PRIMARY KEY)")
            sqlite.execSQL("PRAGMA user_version = 16")
        } finally {
            sqlite.close()
        }

        // Same version -> no backup created
        DatabaseProvider.backupDatabaseBeforeUpgradeIfNeeded(dbFile, targetVersion = 16)
        assertFalse(File(dir, "books_test.db.pre_v16.bak").exists())

        // Higher target version -> backup created
        DatabaseProvider.backupDatabaseBeforeUpgradeIfNeeded(dbFile, targetVersion = 18)
        val backup = File(dir, "books_test.db.pre_v16.bak")
        assertTrue(backup.exists())
        assertTrue(backup.length() >= 100L)

        dir.deleteRecursively()
    }
}
