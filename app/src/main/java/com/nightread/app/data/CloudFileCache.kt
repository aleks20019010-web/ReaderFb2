package com.nightread.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * Модель для кэширования информации о файлах в облаке (Яндекс Диск).
 * Используется для быстрой проверки изменений и дедупликации по SHA-1 без скачивания файлов.
 */
@Entity(tableName = "cloud_file_cache")
data class CloudFileEntity(
    @PrimaryKey val path: String,       // Полный путь файла на Яндекс Диске (например, "/Books/MyBook.fb2")
    val sha1: String,                   // SHA-1 хэш содержимого файла
    val size: Long,                     // Размер файла в байтах
    val lastModified: String            // Дата последнего изменения от API Яндекса
)

/**
 * DAO для управления кэшем облачных файлов.
 */
@Dao
interface CloudFileDao {

    @Query("SELECT * FROM cloud_file_cache WHERE path = :path LIMIT 1")
    suspend fun getByPath(path: String): CloudFileEntity?

    @Query("SELECT * FROM cloud_file_cache WHERE sha1 = :sha1")
    suspend fun getBySha1(sha1: String): List<CloudFileEntity>

    @Query("SELECT * FROM cloud_file_cache WHERE sha1 IN (:sha1s)")
    suspend fun getBySha1s(sha1s: List<String>): List<CloudFileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: CloudFileEntity)

    @Query("SELECT * FROM cloud_file_cache")
    suspend fun getAll(): List<CloudFileEntity>

    @Query("DELETE FROM cloud_file_cache")
    suspend fun clearAll()

    @Query("DELETE FROM cloud_file_cache WHERE path = :path")
    suspend fun deleteByPath(path: String)
}

/**
 * Кэш для быстрого доступа к информации о файлах в облаке.
 */
class CloudFileCache(private val dao: CloudFileDao) {

    companion object {
        const val NON_BOOK_MARKER = "__NON_BOOK__"
    }

    suspend fun save(sha1: String, fileName: String, modified: String) {
        save(sha1, fileName, modified, 0L)
    }

    suspend fun save(sha1: String, fileName: String, modified: String, size: Long) {
        val entity = CloudFileEntity(
            path = fileName,
            sha1 = sha1,
            size = size,
            lastModified = modified
        )
        dao.insert(entity)
    }

    suspend fun getAllSha1s(): List<String> {
        return dao.getAll().map { it.sha1 }.filter { it.isNotBlank() && it != NON_BOOK_MARKER }
    }

    suspend fun getByPath(path: String): CloudFileEntity? {
        return dao.getByPath(path)
    }

    suspend fun getBySha1(sha1: String): List<CloudFileEntity> {
        return dao.getBySha1(sha1)
    }

    suspend fun getBySha1s(sha1s: List<String>): List<CloudFileEntity> {
        if (sha1s.isEmpty()) return emptyList()
        return dao.getBySha1s(sha1s)
    }

    suspend fun deleteByPath(path: String) {
        dao.deleteByPath(path)
    }

    suspend fun clear() {
        dao.clearAll()
    }
}
