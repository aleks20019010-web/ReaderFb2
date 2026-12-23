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
        color: Int = 0xFFFFEE58.toInt(),
        anchorSnippet: String = ""
    ): Long {
        return withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val uuid = java.util.UUID.randomUUID().toString()
            val entity = NoteEntity(
                bookId = bookId,
                bookTitle = bookTitle,
                selectedText = selectedText,
                noteText = noteText,
                charOffset = charOffset,
                timestamp = now,
                locatorJson = locatorJson,
                color = color,
                syncUuid = uuid,
                updatedAt = now,
                isDeleted = false,
                anchorSnippet = anchorSnippet
            )
            unmarkDeletedKey(appContext, buildSyncKey(bookTitle, charOffset, selectedText, noteText))
            val id = noteDao.insertNote(entity)
            SyncOutboxManager.markNotesDirty(appContext, now, bookId)
            id
        }
    }

    suspend fun deleteNote(noteId: Int) {
        withContext(Dispatchers.IO) {
            val existing = noteDao.getNoteById(noteId)
            if (existing != null) {
                val now = System.currentTimeMillis()
                markDeletedKey(
                    appContext,
                    buildSyncKey(existing.bookTitle, existing.charOffset, existing.selectedText, existing.noteText)
                )
                if (existing.syncUuid.isBlank()) {
                    val ensuredUuid = deterministicLegacyUuid(
                        existing.bookTitle,
                        existing.charOffset,
                        existing.selectedText,
                        existing.noteText
                    )
                    noteDao.updateSyncMetadata(existing.id, ensuredUuid, now)
                }
                noteDao.softDeleteNoteById(noteId, now)
                SyncOutboxManager.markNotesDirty(appContext, now, existing.bookId)
            } else {
                noteDao.deleteNoteById(noteId)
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
            val now = System.currentTimeMillis()
            val ensuredUuid = note.syncUuid.takeIf { it.isNotBlank() }
                ?: deterministicLegacyUuid(note.bookTitle, note.charOffset, note.selectedText, note.noteText)
            unmarkDeletedKey(appContext, buildSyncKey(note.bookTitle, note.charOffset, note.selectedText, newNoteText))
            val updated = note.copy(
                noteText = newNoteText,
                color = newColor,
                timestamp = now,
                syncUuid = ensuredUuid,
                updatedAt = now,
                isDeleted = false
            )
            noteDao.insertNote(updated)
            SyncOutboxManager.markNotesDirty(appContext, now, note.bookId)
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

        fun buildContentIdentityKey(
            bookTitle: String,
            charOffset: Int,
            selectedText: String,
            noteText: String = ""
        ): String {
            val sel = selectedText.trim()
            val basis = if (sel.isNotEmpty()) sel else noteText.trim()
            return "${bookTitle.trim().lowercase(Locale.ROOT)}|$charOffset|$basis"
        }

        fun deterministicLegacyUuid(
            bookTitle: String,
            charOffset: Int,
            selectedText: String,
            noteText: String
        ): String {
            val seed = "nr_note_v1|${buildSyncKey(bookTitle, charOffset, selectedText, noteText)}"
            return java.util.UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString()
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
