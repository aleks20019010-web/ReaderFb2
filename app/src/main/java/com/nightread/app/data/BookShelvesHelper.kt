package com.nightread.app.data

import java.util.Locale

/**
 * Помощник для работы с пользовательскими книжными полками (хранятся в BookEntity.tags).
 */
object BookShelvesHelper {

    val DEFAULT_PRESET_SHELVES = listOf(
        "Перечитать",
        "В дорогу",
        "На вечер",
        "Любимое"
    )

    private val SPLIT_REGEX = Regex("[,;|]")

    fun sanitizeShelfName(raw: String): String {
        return raw
            .replace(SPLIT_REGEX, " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(32)
    }

    fun parseShelves(tags: String?): List<String> {
        if (tags.isNullOrBlank()) return emptyList()
        val seen = HashSet<String>()
        val result = ArrayList<String>()
        tags.split(SPLIT_REGEX).forEach { part ->
            val cleaned = sanitizeShelfName(part)
            if (cleaned.isNotEmpty()) {
                val key = cleaned.lowercase(Locale.ROOT)
                if (seen.add(key)) {
                    result.add(cleaned)
                }
            }
        }
        return result
    }

    fun formatShelves(shelves: Collection<String>): String? {
        if (shelves.isEmpty()) return null
        val seen = HashSet<String>()
        val cleaned = ArrayList<String>()
        shelves.forEach { raw ->
            val norm = sanitizeShelfName(raw)
            if (norm.isNotEmpty()) {
                val key = norm.lowercase(Locale.ROOT)
                if (seen.add(key)) {
                    cleaned.add(norm)
                }
            }
        }
        return if (cleaned.isEmpty()) null else cleaned.joinToString(", ")
    }

    fun hasShelf(book: BookEntity, shelfName: String): Boolean {
        val target = sanitizeShelfName(shelfName).lowercase(Locale.ROOT)
        if (target.isEmpty()) return false
        return parseShelves(book.tags).any { it.lowercase(Locale.ROOT) == target }
    }

    fun addShelf(tags: String?, shelfName: String): String? {
        val cleaned = sanitizeShelfName(shelfName)
        if (cleaned.isEmpty()) return formatShelves(parseShelves(tags))
        val list = parseShelves(tags).toMutableList()
        if (list.none { it.equals(cleaned, ignoreCase = true) }) {
            list.add(cleaned)
        }
        return formatShelves(list)
    }

    fun removeShelf(tags: String?, shelfName: String): String? {
        val target = sanitizeShelfName(shelfName)
        if (target.isEmpty()) return formatShelves(parseShelves(tags))
        val filtered = parseShelves(tags).filterNot { it.equals(target, ignoreCase = true) }
        return formatShelves(filtered)
    }

    fun toggleShelf(tags: String?, shelfName: String): String? {
        val target = sanitizeShelfName(shelfName)
        if (target.isEmpty()) return formatShelves(parseShelves(tags))
        val current = parseShelves(tags)
        return if (current.any { it.equals(target, ignoreCase = true) }) {
            removeShelf(tags, target)
        } else {
            addShelf(tags, target)
        }
    }

    fun collectAllShelves(books: List<BookEntity>): List<String> {
        val counts = LinkedHashMap<String, Int>()
        val canonicalNames = LinkedHashMap<String, String>()
        for (book in books) {
            for (shelf in parseShelves(book.tags)) {
                val key = shelf.lowercase(Locale.ROOT)
                counts[key] = (counts[key] ?: 0) + 1
                canonicalNames.putIfAbsent(key, shelf)
            }
        }
        return counts.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Int>> { it.value }
                    .thenBy { canonicalNames[it.key]?.lowercase(Locale.ROOT) ?: it.key }
            )
            .mapNotNull { canonicalNames[it.key] }
    }
}
