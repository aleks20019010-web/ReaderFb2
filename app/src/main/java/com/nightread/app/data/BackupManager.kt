package com.nightread.app.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object BackupManager {
    private const val TAG = "BackupManager"

    data class RestoreResult(
        val booksRestored: Int,
        val notesRestored: Int,
        val bookmarksRestored: Int
    )

    suspend fun createBackupJson(context: Context): String = withContext(Dispatchers.IO) {
        val db = AppDatabase.getDatabase(context)
        val books = db.bookDao().getBooksForBackup()
        val notes = db.noteDao().getAllNotesSync()
        val bookmarks = BookmarkDatabase.getDatabase(context).bookmarkDao().getAllBookmarksSync()

        val root = JSONObject()
        root.put("version", 2)
        root.put("timestamp", System.currentTimeMillis())
        root.put("exportDate", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))

        val booksArray = JSONArray()
        for (b in books) {
            val bookObj = JSONObject().apply {
                put("sha1", b.sha1)
                put("title", b.title)
                put("author", b.author ?: "")
                put("series", b.series ?: "")
                put("seriesIndex", b.seriesIndex ?: 0)
                put("currentProgressChar", b.currentProgressChar)
                put("currentPageIndex", b.currentPageIndex)
                put("totalCharacters", b.totalCharacters)
                put("lastReadTime", b.lastReadTime)
                put("isFavorite", b.isFavorite)
                put("isWantToRead", b.isWantToRead)
                put("category", b.category)
                put("language", b.language ?: "")
            }
            booksArray.put(bookObj)
        }
        root.put("books", booksArray)

        val notesArray = JSONArray()
        for (n in notes) {
            val noteObj = JSONObject().apply {
                put("id", n.id)
                put("bookId", n.bookId)
                put("bookTitle", n.bookTitle)
                put("selectedText", n.selectedText)
                put("noteText", n.noteText)
                put("timestamp", n.timestamp)
                put("charOffset", n.charOffset)
                put("locatorJson", n.locatorJson ?: "")
                put("color", n.color)
                put("syncUuid", n.syncUuid)
                put("updatedAt", n.updatedAt)
                put("anchorSnippet", n.anchorSnippet)
            }
            notesArray.put(noteObj)
        }
        root.put("notes", notesArray)

        val bookmarksArray = JSONArray()
        for (bm in bookmarks) {
            val bmObj = JSONObject().apply {
                put("bookSha1", bm.bookSha1)
                put("bookTitle", bm.bookTitle)
                put("charOffset", bm.charOffset)
                put("pageIndex", bm.pageIndex)
                put("snippet", bm.snippet)
                put("timestamp", bm.timestamp)
                put("syncUuid", bm.syncUuid)
                put("updatedAt", bm.updatedAt)
                put("anchorSnippet", bm.anchorSnippet)
            }
            bookmarksArray.put(bmObj)
        }
        root.put("bookmarks", bookmarksArray)

        root.toString(2)
    }

    suspend fun saveBackupToFile(context: Context): File = withContext(Dispatchers.IO) {
        val json = createBackupJson(context)
        val backupDir = File(context.filesDir, "backups").apply { if (!exists()) mkdirs() }
        val dateStr = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(backupDir, "NightRead_Backup_$dateStr.json")
        file.writeText(json, Charsets.UTF_8)
        file
    }

    suspend fun restoreBackupFromJson(context: Context, jsonString: String): RestoreResult = withContext(Dispatchers.IO) {
        try {
            val root = JSONObject(jsonString)
            val db = AppDatabase.getDatabase(context)
            val bookDao = db.bookDao()
            val noteDao = db.noteDao()

            var booksRestored = 0
            var notesRestored = 0
            var bookmarksRestored = 0

            db.withTransaction {
                if (root.has("books")) {
                    val booksArray = root.getJSONArray("books")
                    val updates = ArrayList<BookEntity>(booksArray.length())
                    val existingBySha1 = bookDao.getAllBooksSync().associateBy { it.sha1 }
                    for (i in 0 until booksArray.length()) {
                        val obj = booksArray.getJSONObject(i)
                        val sha1 = obj.optString("sha1", "")
                        if (sha1.isNotEmpty()) {
                            val existing = existingBySha1[sha1]
                            if (existing != null) {
                                updates.add(
                                    existing.copy(
                                        currentProgressChar = obj.optInt("currentProgressChar", existing.currentProgressChar),
                                        currentPageIndex = obj.optInt("currentPageIndex", existing.currentPageIndex),
                                        totalCharacters = if (obj.optInt("totalCharacters", 0) > 0) obj.optInt("totalCharacters") else existing.totalCharacters,
                                        lastReadTime = maxOf(existing.lastReadTime, obj.optLong("lastReadTime", 0L)),
                                        isFavorite = obj.optBoolean("isFavorite", existing.isFavorite),
                                        isWantToRead = obj.optBoolean("isWantToRead", existing.isWantToRead)
                                    )
                                )
                            }
                        }
                    }
                    if (updates.isNotEmpty()) {
                        bookDao.updateBooks(updates)
                        booksRestored = updates.size
                    }
                }

                if (root.has("notes")) {
                    val notesArray = root.getJSONArray("notes")
                    val notesToInsert = mutableListOf<NoteEntity>()
                    val now = System.currentTimeMillis()
                    for (i in 0 until notesArray.length()) {
                        val obj = notesArray.getJSONObject(i)
                        val bookId = obj.optString("bookId", "")
                        val bookTitle = obj.optString("bookTitle", "Книга")
                        val selectedText = obj.optString("selectedText", "")
                        val noteText = obj.optString("noteText", "")
                        val charOffset = obj.optInt("charOffset", 0)
                        val ts = obj.optLong("timestamp", now)
                        val uuid = obj.optString("syncUuid", "").ifBlank {
                            NoteManager.deterministicLegacyUuid(bookTitle, charOffset, selectedText, noteText)
                        }
                        if (bookId.isNotEmpty()) {
                            notesToInsert.add(
                                NoteEntity(
                                    bookId = bookId,
                                    bookTitle = bookTitle,
                                    selectedText = selectedText,
                                    noteText = noteText,
                                    timestamp = ts,
                                    charOffset = charOffset,
                                    locatorJson = obj.optString("locatorJson", null),
                                    color = obj.optInt("color", 0xFFFFEE58.toInt()),
                                    syncUuid = uuid,
                                    updatedAt = obj.optLong("updatedAt", ts).coerceAtLeast(ts),
                                    isDeleted = false,
                                    anchorSnippet = obj.optString("anchorSnippet", "")
                                )
                            )
                            SyncOutboxManager.markNotesDirty(context, now, bookId)
                        }
                    }
                    if (notesToInsert.isNotEmpty()) {
                        noteDao.insertNotes(notesToInsert)
                        notesRestored = notesToInsert.size
                    }
                }
            }

            if (root.has("bookmarks")) {
                val bookmarksArray = root.getJSONArray("bookmarks")
                val bookmarkDao = BookmarkDatabase.getDatabase(context).bookmarkDao()
                val existingKeys = bookmarkDao.getAllBookmarksSync().mapTo(HashSet()) {
                    BookmarkSyncManager.buildSyncKey(it.bookTitle, it.charOffset, it.snippet)
                }
                val toInsert = mutableListOf<BookmarkEntity>()
                val now = System.currentTimeMillis()
                for (i in 0 until bookmarksArray.length()) {
                    val obj = bookmarksArray.getJSONObject(i)
                    val bookSha1 = obj.optString("bookSha1", "").trim()
                    if (bookSha1.isEmpty()) continue
                    val bookTitle = obj.optString("bookTitle", "Книга")
                    val charOffset = obj.optInt("charOffset", 0)
                    val pageIndex = obj.optInt("pageIndex", 0)
                    val snippet = obj.optString("snippet", "")
                    val timestamp = obj.optLong("timestamp", now)
                    val key = BookmarkSyncManager.buildSyncKey(bookTitle, charOffset, snippet)
                    if (key in existingKeys) continue
                    BookmarkSyncManager.unmarkDeletedKey(context, key)
                    val uuid = obj.optString("syncUuid", "").ifBlank {
                        BookmarkSyncManager.deterministicLegacyUuid(bookTitle, charOffset, snippet)
                    }
                    toInsert.add(
                        BookmarkEntity(
                            bookSha1 = bookSha1,
                            bookTitle = bookTitle,
                            charOffset = charOffset,
                            pageIndex = pageIndex,
                            snippet = snippet,
                            timestamp = timestamp,
                            syncUuid = uuid,
                            updatedAt = obj.optLong("updatedAt", timestamp).coerceAtLeast(timestamp),
                            isDeleted = false,
                            anchorSnippet = obj.optString("anchorSnippet", "")
                        )
                    )
                    existingKeys.add(key)
                    SyncOutboxManager.markBookmarksDirty(context, now, bookSha1)
                }
                if (toInsert.isNotEmpty()) {
                    bookmarkDao.insertBookmarks(toInsert)
                    bookmarksRestored = toInsert.size
                    com.nightread.app.service.ProgressSyncWorker.schedulePendingSync(context)
                }
            }

            RestoreResult(booksRestored, notesRestored, bookmarksRestored)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to restore backup", e)
            throw e
        }
    }
}
