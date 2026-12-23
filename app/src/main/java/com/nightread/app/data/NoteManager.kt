package com.nightread.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.util.Locale

class NoteManager(private val context: Context) {
    private val appContext = context.applicationContext
    private val db = AppDatabase.getDatabase(appContext)
    private val noteDao = db.noteDao()

    fun getNotesForBook(bookId: String): Flow<List<NoteEntity>> {
        return noteDao.getNotesForBook(bookId)
    }

    fun getAllNotes(): Flow<List<NoteEntity>> {
        return noteDao.getAllNotes()
    }

    suspend fun addNote(
        bookId: String,
        bookTitle: String,
        selectedText: String,
        noteText: String,
        charOffset: Int = 0,
        locatorJson: String? = null,
        color: Int = 0xFFFFEE58.toInt()
    ): Long {
        return withContext(Dispatchers.IO) {
            val entity = NoteEntity(
                bookId = bookId,
                bookTitle = bookTitle,
                selectedText = selectedText,
                noteText = noteText,
                charOffset = charOffset,
                timestamp = System.currentTimeMillis(),
                locatorJson = locatorJson,
                color = color
            )
            unmarkDeletedKey(appContext, buildSyncKey(bookTitle, charOffset, selectedText, noteText))
            val id = noteDao.insertNote(entity)
            SyncOutboxManager.markNotesDirty(appContext, entity.timestamp)
            id
        }
    }

    suspend fun deleteNote(noteId: Int) {
        withContext(Dispatchers.IO) {
            val existing = noteDao.getNoteById(noteId)
            if (existing != null) {
                markDeletedKey(
                    appContext,
                    buildSyncKey(existing.bookTitle, existing.charOffset, existing.selectedText, existing.noteText)
                )
            }
            noteDao.deleteNoteById(noteId)
            if (existing != null) {
                SyncOutboxManager.markNotesDirty(appContext)
            }
        }
    }

    suspend fun getNoteById(noteId: Int): NoteEntity? {
        return withContext(Dispatchers.IO) {
            noteDao.getNoteById(noteId)
        }
    }

    suspend fun updateNoteText(noteId: Int, newNoteText: String) {
        withContext(Dispatchers.IO) {
            val note = noteDao.getNoteById(noteId) ?: return@withContext
            updateNote(noteId, newNoteText, note.color)
        }
    }

    suspend fun updateNote(noteId: Int, newNoteText: String, newColor: Int) {
        withContext(Dispatchers.IO) {
            val note = noteDao.getNoteById(noteId) ?: return@withContext
            val oldKey = buildSyncKey(note.bookTitle, note.charOffset, note.selectedText, note.noteText)
            val newKey = buildSyncKey(note.bookTitle, note.charOffset, note.selectedText, newNoteText)
            if (oldKey != newKey) {
                markDeletedKey(appContext, oldKey)
                unmarkDeletedKey(appContext, newKey)
            }
            val now = System.currentTimeMillis()
            val updated = note.copy(
                noteText = newNoteText,
                color = newColor,
                timestamp = now
            )
            noteDao.insertNote(updated)
            SyncOutboxManager.markNotesDirty(appContext, now)
        }
    }

    companion object {
        private const val SYNC_PREFS = "note_sync_prefs"
        private const val KEY_DELETED_NOTES = "deleted_note_keys"

        fun buildSyncKey(
            bookTitle: String,
            charOffset: Int,
            selectedText: String,
            noteText: String
        ): String {
            return "${bookTitle.trim().lowercase(Locale.ROOT)}|$charOffset|${selectedText.trim()}|${noteText.trim()}"
        }

        fun getDeletedKeys(context: Context): Set<String> {
            val prefs = context.applicationContext.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
            return prefs.getStringSet(KEY_DELETED_NOTES, emptySet())?.toSet() ?: emptySet()
        }

        fun markDeletedKey(context: Context, key: String) {
            val prefs = context.applicationContext.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
            val updated = prefs.getStringSet(KEY_DELETED_NOTES, emptySet())?.toMutableSet() ?: mutableSetOf()
            if (updated.add(key)) {
                prefs.edit().putStringSet(KEY_DELETED_NOTES, updated).apply()
            }
        }

        fun unmarkDeletedKey(context: Context, key: String) {
            val prefs = context.applicationContext.getSharedPreferences(SYNC_PREFS, Context.MODE_PRIVATE)
            val current = prefs.getStringSet(KEY_DELETED_NOTES, emptySet()) ?: return
            if (key in current) {
                val updated = current.toMutableSet().apply { remove(key) }
                prefs.edit().putStringSet(KEY_DELETED_NOTES, updated).apply()
            }
        }
    }
}
