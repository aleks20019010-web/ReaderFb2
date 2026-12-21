package com.nightread.app.data.opds

import com.nightread.app.data.BookEntity

data class OpdsCatalog(
    val id: String,
    val name: String,
    val url: String,
    val username: String = "",
    val password: String = "",
    val isBuiltIn: Boolean = false
)

data class OpdsLink(
    val href: String,
    val rel: String,
    val type: String,
    val title: String = ""
)

data class OpdsAcquisition(
    val href: String,
    val type: String,
    val formatLabel: String,
    val extension: String,
    val rel: String
)

data class OpdsEntry(
    val id: String,
    val title: String,
    val authors: String,
    val summary: String,
    val updated: String,
    val coverUrl: String?,
    val thumbnailUrl: String?,
    val navigationHref: String?,
    val acquisitions: List<OpdsAcquisition>
) {
    val isBookEntry: Boolean
        get() = acquisitions.isNotEmpty()
}

data class OpdsFeed(
    val title: String,
    val feedUrl: String,
    val searchTemplateUrl: String?,
    val openSearchDescriptorUrl: String?,
    val nextPageUrl: String?,
    val entries: List<OpdsEntry>
)

data class OpdsDownloadResult(
    val success: Boolean,
    val book: BookEntity? = null,
    val alreadyInLibrary: Boolean = false,
    val message: String = ""
)
