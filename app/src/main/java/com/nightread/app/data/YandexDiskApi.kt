package com.nightread.app.data

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.*

@JsonClass(generateAdapter = true)
data class UserInfo(
    @Json(name = "login") val login: String,
    @Json(name = "display_name") val displayName: String? = null
)

@JsonClass(generateAdapter = true)
data class DiskInfoResponse(
    @Json(name = "total_space") val totalSpace: Long,
    @Json(name = "used_space") val usedSpace: Long,
    @Json(name = "user") val user: UserInfo? = null
)

@JsonClass(generateAdapter = true)
data class ResourceResponse(
    @Json(name = "type") val type: String? = null,
    @Json(name = "name") val name: String? = null,
    @Json(name = "path") val path: String? = null,
    @Json(name = "size") val size: Long? = null,
    @Json(name = "modified") val modified: String? = null,
    @Json(name = "_embedded") val embedded: EmbeddedResources? = null,
    @Json(name = "_links") val links: Map<String, LinkResponse>? = null
)

@JsonClass(generateAdapter = true)
data class EmbeddedResources(
    @Json(name = "items") val items: List<ResourceItem> = emptyList(),
    @Json(name = "limit") val limit: Int? = null,
    @Json(name = "offset") val offset: Int? = null,
    @Json(name = "total") val total: Int? = null,
    @Json(name = "_links") val links: Map<String, LinkResponse>? = null
)

@JsonClass(generateAdapter = true)
data class ResourceItem(
    @Json(name = "name") val name: String = "",
    @Json(name = "type") val type: String = "file", // "dir" or "file"
    @Json(name = "path") val path: String = "",
    @Json(name = "size") val size: Long? = null,
    @Json(name = "md5") val md5: String? = null,
    @Json(name = "sha1") val sha1: String? = null,
    @Json(name = "sha256") val sha256: String? = null,
    @Json(name = "modified") val modified: String? = null
)

typealias YandexFile = ResourceItem

@JsonClass(generateAdapter = true)
data class LinkResponse(
    @Json(name = "href") val href: String,
    @Json(name = "method") val method: String,
    @Json(name = "templated") val templated: Boolean? = null
)

@JsonClass(generateAdapter = true)
data class ProgressHistoryPoint(
    @Json(name = "charOffset") val charOffset: Int,
    @Json(name = "page") val page: Int = 0,
    @Json(name = "progress") val progress: Int = 0,
    @Json(name = "totalChars") val totalChars: Int = 0,
    @Json(name = "timestamp") val timestamp: Long = System.currentTimeMillis(),
    @Json(name = "anchorSnippet") val anchorSnippet: String = "",
    @Json(name = "deviceName") val deviceName: String = "",
    @Json(name = "reason") val reason: String = "read"
)

@JsonClass(generateAdapter = true)
data class BookProgressPayload(
    @Json(name = "sha1") val sha1: String,
    @Json(name = "page") val page: Int,
    @Json(name = "charOffset") val charOffset: Int,
    @Json(name = "progress") val progress: Int,
    @Json(name = "lastReadTime") val lastReadTime: Long,
    @Json(name = "totalChars") val totalChars: Int,
    @Json(name = "title") val title: String? = null,
    @Json(name = "author") val author: String? = null,
    @Json(name = "anchorSnippet") val anchorSnippet: String = "",
    @Json(name = "deviceId") val deviceId: String = "",
    @Json(name = "deviceName") val deviceName: String = "",
    @Json(name = "history") val history: List<ProgressHistoryPoint> = emptyList()
)

@JsonClass(generateAdapter = true)
data class SyncManifestPayload(
    @Json(name = "version") val version: Int = 1,
    @Json(name = "lastUpdated") val lastUpdated: Long = System.currentTimeMillis(),
    @Json(name = "items") val items: List<BookProgressPayload> = emptyList(),
    @Json(name = "metaVersion") val metaVersion: Int = 2,
    @Json(name = "metaRevisions") val metaRevisions: Map<String, Long> = emptyMap(),
    @Json(name = "profileUpdatedAt") val profileUpdatedAt: Long = 0L,
    @Json(name = "libraryFlagsUpdatedAt") val libraryFlagsUpdatedAt: Long = 0L,
    @Json(name = "ttsDictionaryUpdatedAt") val ttsDictionaryUpdatedAt: Long = 0L,
    @Json(name = "readingStatsUpdatedAt") val readingStatsUpdatedAt: Long = 0L,
    @Json(name = "bookMetadataUpdatedAt") val bookMetadataUpdatedAt: Long = 0L
)

@JsonClass(generateAdapter = true)
data class NoteSyncPayload(
    @Json(name = "syncKey") val syncKey: String,
    @Json(name = "bookId") val bookId: String,
    @Json(name = "bookTitle") val bookTitle: String,
    @Json(name = "selectedText") val selectedText: String,
    @Json(name = "noteText") val noteText: String,
    @Json(name = "charOffset") val charOffset: Int,
    @Json(name = "timestamp") val timestamp: Long,
    @Json(name = "locatorJson") val locatorJson: String? = null,
    @Json(name = "color") val color: Int = 0xFFFFEE58.toInt(),
    @Json(name = "syncUuid") val syncUuid: String = "",
    @Json(name = "updatedAt") val updatedAt: Long = 0L,
    @Json(name = "isDeleted") val isDeleted: Boolean = false,
    @Json(name = "anchorSnippet") val anchorSnippet: String = ""
)

@JsonClass(generateAdapter = true)
data class SyncNotesBundlePayload(
    @Json(name = "version") val version: Int = 1,
    @Json(name = "lastUpdated") val lastUpdated: Long = System.currentTimeMillis(),
    @Json(name = "notes") val notes: List<NoteSyncPayload> = emptyList()
)

@JsonClass(generateAdapter = true)
data class BookmarkSyncPayload(
    @Json(name = "syncKey") val syncKey: String,
    @Json(name = "bookSha1") val bookSha1: String,
    @Json(name = "bookTitle") val bookTitle: String,
    @Json(name = "charOffset") val charOffset: Int,
    @Json(name = "pageIndex") val pageIndex: Int,
    @Json(name = "snippet") val snippet: String,
    @Json(name = "timestamp") val timestamp: Long,
    @Json(name = "syncUuid") val syncUuid: String = "",
    @Json(name = "updatedAt") val updatedAt: Long = 0L,
    @Json(name = "isDeleted") val isDeleted: Boolean = false,
    @Json(name = "anchorSnippet") val anchorSnippet: String = ""
)

@JsonClass(generateAdapter = true)
data class SyncBookmarksBundlePayload(
    @Json(name = "version") val version: Int = 1,
    @Json(name = "lastUpdated") val lastUpdated: Long = System.currentTimeMillis(),
    @Json(name = "bookmarks") val bookmarks: List<BookmarkSyncPayload> = emptyList()
)

@JsonClass(generateAdapter = true)
data class BookMetaBundlePayload(
    @Json(name = "version") val version: Int = 2,
    @Json(name = "syncKey") val syncKey: String,
    @Json(name = "bookSha1") val bookSha1: String = "",
    @Json(name = "bookTitle") val bookTitle: String = "",
    @Json(name = "lastUpdated") val lastUpdated: Long = System.currentTimeMillis(),
    @Json(name = "notes") val notes: List<NoteSyncPayload> = emptyList(),
    @Json(name = "bookmarks") val bookmarks: List<BookmarkSyncPayload> = emptyList()
)

@JsonClass(generateAdapter = true)
data class ProfileSettingsSyncPayload(
    @Json(name = "version") val version: Int = 1,
    @Json(name = "updatedAt") val updatedAt: Long = 0L,
    @Json(name = "deviceName") val deviceName: String = "",
    @Json(name = "theme") val theme: String = "dark",
    @Json(name = "readingTheme") val readingTheme: String = "dark",
    @Json(name = "userPreferredDayTheme") val userPreferredDayTheme: String = "light",
    @Json(name = "userPreferredNightTheme") val userPreferredNightTheme: String = "dark",
    @Json(name = "appAutoTheme") val appAutoTheme: Boolean = false,
    @Json(name = "readerAutoTheme") val readerAutoTheme: Boolean = false,
    @Json(name = "fontSize") val fontSize: Float = 18f,
    @Json(name = "fontFamily") val fontFamily: String = "serif",
    @Json(name = "fontWeight") val fontWeight: String = "normal",
    @Json(name = "lineSpacing") val lineSpacing: Float = 1.6f,
    @Json(name = "letterSpacing") val letterSpacing: Float = 0f,
    @Json(name = "wordSpacing") val wordSpacing: Float = 0f,
    @Json(name = "paragraphIndent") val paragraphIndent: Int = 12,
    @Json(name = "textAlignment") val textAlignment: String = "justify",
    @Json(name = "sideMarginsDp") val sideMarginsDp: Int = 16,
    @Json(name = "hyphenationEnabled") val hyphenationEnabled: Boolean = true,
    @Json(name = "pageAnimation") val pageAnimation: String = "slide",
    @Json(name = "amberFilterEnabled") val amberFilterEnabled: Boolean = false,
    @Json(name = "amberFilterIntensity") val amberFilterIntensity: Int = 35,
    @Json(name = "extraDimEnabled") val extraDimEnabled: Boolean = false,
    @Json(name = "extraDimIntensity") val extraDimIntensity: Int = 0,
    @Json(name = "hapticFeedbackEnabled") val hapticFeedbackEnabled: Boolean = true,
    @Json(name = "silentModeEnabled") val silentModeEnabled: Boolean = false,
    @Json(name = "statusBarEnabled") val statusBarEnabled: Boolean = true,
    @Json(name = "statusBarShowTimeLeft") val statusBarShowTimeLeft: Boolean = true,
    @Json(name = "distractionFreeMode") val distractionFreeMode: Boolean = false,
    @Json(name = "footnotePopupEnabled") val footnotePopupEnabled: Boolean = true,
    @Json(name = "imageZoomEnabled") val imageZoomEnabled: Boolean = true,
    @Json(name = "tapZoneScheme") val tapZoneScheme: String = "classic",
    @Json(name = "sleepTimerEnabled") val sleepTimerEnabled: Boolean = false,
    @Json(name = "sleepTimerDuration") val sleepTimerDuration: Int = 30,
    @Json(name = "shakeToExtendEnabled") val shakeToExtendEnabled: Boolean = false,
    @Json(name = "autoScrollSecondsPerPage") val autoScrollSecondsPerPage: Int = 18,
    @Json(name = "readingCharsPerMinute") val readingCharsPerMinute: Int = 1350,
    @Json(name = "ttsSpeechRate") val ttsSpeechRate: Float = 1.0f,
    @Json(name = "ttsPitch") val ttsPitch: Float = 1.0f,
    @Json(name = "ttsVoiceName") val ttsVoiceName: String = "",
    @Json(name = "ttsHighlightEnabled") val ttsHighlightEnabled: Boolean = true,
    @Json(name = "ttsHighlightColor") val ttsHighlightColor: String = "gold",
    @Json(name = "ttsSleepFadeOutEnabled") val ttsSleepFadeOutEnabled: Boolean = true,
    @Json(name = "ttsStopAtChapterEnd") val ttsStopAtChapterEnd: Boolean = false,
    @Json(name = "ttsSmartCleanupEnabled") val ttsSmartCleanupEnabled: Boolean = true,
    @Json(name = "librarySortOption") val librarySortOption: String = "DATE_DESC",
    @Json(name = "libraryGroupSeries") val libraryGroupSeries: Boolean = false,
    @Json(name = "libraryGridView") val libraryGridView: Boolean = true,
    @Json(name = "showAllFormats") val showAllFormats: Boolean = true
)

@JsonClass(generateAdapter = true)
data class LibraryBookFlagSyncPayload(
    @Json(name = "syncKey") val syncKey: String,
    @Json(name = "sha1") val sha1: String = "",
    @Json(name = "title") val title: String = "",
    @Json(name = "author") val author: String? = null,
    @Json(name = "isFavorite") val isFavorite: Boolean = false,
    @Json(name = "isWantToRead") val isWantToRead: Boolean = false,
    @Json(name = "updatedAt") val updatedAt: Long = 0L
)

@JsonClass(generateAdapter = true)
data class SyncLibraryFlagsBundlePayload(
    @Json(name = "version") val version: Int = 1,
    @Json(name = "lastUpdated") val lastUpdated: Long = 0L,
    @Json(name = "items") val items: List<LibraryBookFlagSyncPayload> = emptyList()
)

@JsonClass(generateAdapter = true)
data class TtsRuleSyncPayload(
    @Json(name = "id") val id: String,
    @Json(name = "pattern") val pattern: String,
    @Json(name = "replacement") val replacement: String,
    @Json(name = "matchWholeWord") val matchWholeWord: Boolean = true,
    @Json(name = "ignoreCase") val ignoreCase: Boolean = true,
    @Json(name = "enabled") val enabled: Boolean = true,
    @Json(name = "updatedAt") val updatedAt: Long = 0L,
    @Json(name = "isDeleted") val isDeleted: Boolean = false
)

@JsonClass(generateAdapter = true)
data class SyncTtsDictionaryBundlePayload(
    @Json(name = "version") val version: Int = 1,
    @Json(name = "lastUpdated") val lastUpdated: Long = 0L,
    @Json(name = "rules") val rules: List<TtsRuleSyncPayload> = emptyList()
)

@JsonClass(generateAdapter = true)
data class SyncReadingStatsPayload(
    @Json(name = "version") val version: Int = 1,
    @Json(name = "lastUpdated") val lastUpdated: Long = 0L,
    @Json(name = "dailyGoalMinutes") val dailyGoalMinutes: Int = 30,
    @Json(name = "dailyGoalUpdatedAt") val dailyGoalUpdatedAt: Long = 0L,
    @Json(name = "yearlyGoalBooks") val yearlyGoalBooks: Int = 12,
    @Json(name = "yearlyGoalUpdatedAt") val yearlyGoalUpdatedAt: Long = 0L,
    @Json(name = "bestStreakDays") val bestStreakDays: Int = 0,
    @Json(name = "activeDays") val activeDays: List<String> = emptyList(),
    @Json(name = "daySeconds") val daySeconds: Map<String, Int> = emptyMap()
)

@JsonClass(generateAdapter = true)
data class BookMetadataOverrideSyncPayload(
    @Json(name = "syncKey") val syncKey: String,
    @Json(name = "sha1") val sha1: String = "",
    @Json(name = "matchTitle") val matchTitle: String = "",
    @Json(name = "matchAuthor") val matchAuthor: String? = null,
    @Json(name = "title") val title: String? = null,
    @Json(name = "author") val author: String? = null,
    @Json(name = "series") val series: String? = null,
    @Json(name = "seriesIndex") val seriesIndex: Int? = null,
    @Json(name = "language") val language: String? = null,
    @Json(name = "annotation") val annotation: String? = null,
    @Json(name = "coverState") val coverState: String = "default",
    @Json(name = "coverHash") val coverHash: String? = null,
    @Json(name = "metaUpdatedAt") val metaUpdatedAt: Long = 0L,
    @Json(name = "tags") val tags: String? = null,
    @Json(name = "tagsUpdatedAt") val tagsUpdatedAt: Long = 0L
)

@JsonClass(generateAdapter = true)
data class SyncBookMetadataBundlePayload(
    @Json(name = "version") val version: Int = 1,
    @Json(name = "lastUpdated") val lastUpdated: Long = 0L,
    @Json(name = "items") val items: List<BookMetadataOverrideSyncPayload> = emptyList()
)

interface YandexDiskApi {

    @GET("v1/disk")
    suspend fun getDiskInfo(
        @Header("Authorization") token: String
    ): DiskInfoResponse

    @GET("v1/disk/resources")
    suspend fun getResource(
        @Header("Authorization") token: String,
        @Query("path") path: String,
        @Query("limit") limit: Int = 1000,
        @Query("offset") offset: Int = 0,
        @Query("fields") fields: String? = null
    ): ResourceResponse

    @GET
    suspend fun getResourcesByUrl(
        @Header("Authorization") token: String,
        @Url url: String
    ): ResourceResponse

    @PUT("v1/disk/resources")
    suspend fun createDirectory(
        @Header("Authorization") token: String,
        @Query("path") path: String
    ): Response<Unit>

    @GET("v1/disk/resources/upload")
    suspend fun getUploadLink(
        @Header("Authorization") token: String,
        @Query("path") path: String,
        @Query("overwrite") overwrite: Boolean = true
    ): LinkResponse

    @GET("v1/disk/resources/download")
    suspend fun getDownloadLink(
        @Header("Authorization") token: String,
        @Query("path") path: String
    ): LinkResponse

    @PUT
    suspend fun uploadFile(
        @Url url: String,
        @Body file: RequestBody
    ): Response<Unit>

    @GET
    @Streaming
    suspend fun downloadFile(
        @Url url: String
    ): ResponseBody

    @DELETE("v1/disk/resources")
    suspend fun deleteResource(
        @Header("Authorization") token: String,
        @Query("path") path: String,
        @Query("permanently") permanently: Boolean = true
    ): Response<Unit>
}
