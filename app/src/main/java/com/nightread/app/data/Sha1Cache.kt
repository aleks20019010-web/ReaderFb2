package com.nightread.app.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/**
 * Модель записи кэша для хэшей SHA-1 файлов с Яндекс Диска.
 */
@Entity(
    tableName = "sha1_cache",
    indices = [Index(value = ["compositeKey"], unique = true)]
)
data class CacheEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val compositeKey: String, // Формат: "${accountId}_${filePath}_${fileSize}_${fileModifiedTime}"
    val accountId: String,
    val path: String,
    val size: Long,
    val modified: String,
    val sha1: String,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * DAO интерфейс для взаимодействия с таблицей sha1_cache.
 */
@Dao
interface Sha1CacheDao {

    @Query("SELECT * FROM sha1_cache WHERE compositeKey = :key LIMIT 1")
    suspend fun getByKey(key: String): CacheEntry?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: CacheEntry)

    @Query("DELETE FROM sha1_cache WHERE accountId = :accountId")
    suspend fun deleteByAccount(accountId: String)

    @Query("DELETE FROM sha1_cache")
    suspend fun deleteAll()

    @Query("DELETE FROM sha1_cache WHERE accountId = :accountId AND path = :path")
    suspend fun deleteByPath(accountId: String, path: String)

    @Query("SELECT * FROM sha1_cache WHERE accountId = :accountId")
    fun getByAccountFlow(accountId: String): Flow<List<CacheEntry>>
}
