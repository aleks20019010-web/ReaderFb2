package com.nightread.app.data

/**
 * Статистика синхронизации, вычисляемая перед запуском копирования/загрузки.
 */
data class SyncStats(
    val booksOnDisk: Int,                      // Общее число книг на Яндекс Диске
    val booksLocal: Int,                       // Общее число книг локально на устройстве
    val toDownload: List<CloudFileEntity>,     // Список книг в облаке, которых нет локально (по SHA-1)
    val toUpload: List<BookEntity>,            // Список локальных книг, которых нет в облаке (по SHA-1 и имени)
    val duplicates: Int,                       // Количество пропущенных (уже существующих) книг
    val cloudProgressItems: List<ResourceItem> // Файлы прогресса чтения на диске
)

/**
 * Отчет анализа синхронизации для подтверждения пользователем.
 */
data class SyncReport(
    val booksOnDisk: Int,                   // Всего книг в облачной папке
    val booksLocal: Int,                    // Всего книг в локальной БД
    val duplicatesCount: Int,               // Книги, которые есть и в облаке, и локально (совпадают по SHA-1)
    val toDownload: List<CloudFileEntity>,  // Книги, которых нет локально (будут скачаны)
    val toUpload: List<BookEntity>,         // Книги, которых нет в облаке (будут загружены)
    val stats: SyncStats                    // Ссылка на исходную статистику
)
