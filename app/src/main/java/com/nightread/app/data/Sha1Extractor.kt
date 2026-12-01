package com.nightread.app.data

import android.util.Log
import java.io.File

class Sha1Extractor {
    private val TAG = "Sha1Extractor"

    fun extractSha1(file: File): String? {
        Log.d(TAG, "Extracting SHA-1 from ${file.name}")
        val lower = file.name.lowercase()
        if (lower.endsWith(".zip") && !lower.endsWith(".fb2.zip") && !lower.endsWith(".fb3.zip")) {
            if (!com.nightread.app.scanner.processors.ZipProcessor.hasSupportedBookInside(file)) {
                Log.d(TAG, "Skipping non-book zip archive: ${file.name}")
                return null
            }
        }
        return if (com.nightread.app.data.EpubIdentifierHelper.isEpub(file)) {
            com.nightread.app.data.EpubIdentifierHelper.getEpubMetadata(file)?.identifier
        } else {
            Sha1Helper.computeSha1FromContent(file)
        }
    }
}
