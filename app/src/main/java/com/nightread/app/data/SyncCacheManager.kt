package com.nightread.app.data

class SyncCacheManager(private val dao: CloudFileDao) {

    suspend fun save(sha1: String, fileName: String, lastModified: String, size: Long = 0L) {
        val entity = CloudFileEntity(
            path = fileName,
            sha1 = sha1,
            size = size,
            lastModified = lastModified
        )
        dao.insert(entity)
    }

    suspend fun getAllSha1s(): Set<String> {
        return dao.getAll().map { it.sha1 }.toSet()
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

    suspend fun clearAll() {
        dao.clearAll()
    }

    suspend fun getAllEntries(): List<CloudFileEntity> {
        return dao.getAll()
    }
}
