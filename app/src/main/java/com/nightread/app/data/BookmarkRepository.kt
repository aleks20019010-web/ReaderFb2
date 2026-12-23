package com.nightread.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class BookmarkRepository(private val bookmarkDao: BookmarkDao) {

    fun getBookmarksForBook(bookSha1: String): Flow<List<BookmarkEntity>> {
        return bookmarkDao.getBookmarksForBook(bookSha1)
    }

    suspend fun insertBookmark(bookmark: BookmarkEntity): Long {
        return withContext(Dispatchers.IO) {
            bookmarkDao.insertBookmark(bookmark)
        }
    }

    suspend fun deleteBookmark(bookmark: BookmarkEntity) {
        withContext(Dispatchers.IO) {
            bookmarkDao.softDeleteBookmarkById(bookmark.id, System.currentTimeMillis())
        }
    }

    suspend fun deleteBookmarkAtOffset(bookSha1: String, charOffset: Int) {
        withContext(Dispatchers.IO) {
            bookmarkDao.softDeleteBookmarkAtOffset(bookSha1, charOffset, System.currentTimeMillis())
        }
    }
}
