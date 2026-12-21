package com.nightread.app.data.opds

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object OpdsCatalogStore {
    private const val PREFS_NAME = "opds_catalogs_prefs"
    private const val KEY_CATALOGS_JSON = "catalogs_json"

    private val defaultCatalogs = listOf(
        OpdsCatalog(
            id = "preset_standard_ebooks",
            name = "Standard Ebooks",
            url = "https://standardebooks.org/feeds/opds",
            isBuiltIn = true
        ),
        OpdsCatalog(
            id = "preset_gutenberg",
            name = "Project Gutenberg",
            url = "https://m.gutenberg.org/ebooks.opds/",
            isBuiltIn = true
        ),
        OpdsCatalog(
            id = "preset_feedbooks_pd",
            name = "Feedbooks Public Domain",
            url = "https://catalog.feedbooks.com/publicdomain/browse/top.atom",
            isBuiltIn = true
        )
    )

    fun getCatalogs(context: Context): List<OpdsCatalog> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_CATALOGS_JSON, null)
        if (raw.isNullOrBlank()) {
            saveAll(context, defaultCatalogs)
            return defaultCatalogs
        }
        return try {
            val arr = JSONArray(raw)
            val result = mutableListOf<OpdsCatalog>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { UUID.randomUUID().toString() }
                val name = obj.optString("name").trim()
                val url = obj.optString("url").trim()
                if (name.isNotEmpty() && url.isNotEmpty()) {
                    result.add(
                        OpdsCatalog(
                            id = id,
                            name = name,
                            url = url,
                            username = obj.optString("username", ""),
                            password = obj.optString("password", ""),
                            isBuiltIn = obj.optBoolean("isBuiltIn", false)
                        )
                    )
                }
            }
            if (result.isEmpty()) defaultCatalogs else result
        } catch (_: Throwable) {
            defaultCatalogs
        }
    }

    fun upsertCatalog(
        context: Context,
        id: String? = null,
        name: String,
        url: String,
        username: String = "",
        password: String = ""
    ): List<OpdsCatalog> {
        val cleanUrl = normalizeCatalogUrl(url)
        val cleanName = name.trim()
        val list = getCatalogs(context).toMutableList()
        val existingIdx = if (!id.isNullOrBlank()) list.indexOfFirst { it.id == id } else -1
        if (existingIdx >= 0) {
            val old = list[existingIdx]
            list[existingIdx] = old.copy(
                name = cleanName,
                url = cleanUrl,
                username = username.trim(),
                password = password
            )
        } else {
            list.add(
                0,
                OpdsCatalog(
                    id = UUID.randomUUID().toString(),
                    name = cleanName,
                    url = cleanUrl,
                    username = username.trim(),
                    password = password,
                    isBuiltIn = false
                )
            )
        }
        saveAll(context, list)
        return list
    }

    fun deleteCatalog(context: Context, id: String): List<OpdsCatalog> {
        val updated = getCatalogs(context).filterNot { it.id == id }
        saveAll(context, updated)
        return updated
    }

    fun resetDefaults(context: Context): List<OpdsCatalog> {
        saveAll(context, defaultCatalogs)
        return defaultCatalogs
    }

    private fun normalizeCatalogUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        return "https://$trimmed"
    }

    private fun saveAll(context: Context, catalogs: List<OpdsCatalog>) {
        val arr = JSONArray()
        catalogs.forEach { cat ->
            arr.put(
                JSONObject().apply {
                    put("id", cat.id)
                    put("name", cat.name)
                    put("url", cat.url)
                    put("username", cat.username)
                    put("password", cat.password)
                    put("isBuiltIn", cat.isBuiltIn)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CATALOGS_JSON, arr.toString())
            .apply()
    }
}
