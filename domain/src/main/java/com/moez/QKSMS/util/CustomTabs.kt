/*
 * Copyright (C) 2026 Foxhole Messages contributors
 *
 * This file is part of QKSMS.
 *
 * QKSMS is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * QKSMS is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with QKSMS.  If not, see <http://www.gnu.org/licenses/>.
 */
package dev.octoshrimpy.quik.util

import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

/** A user-created inbox tab. [id] doubles as the category string stored on conversations/rules. */
data class CustomTab(val id: String, val name: String)

/**
 * Serialization and editing of the user's custom inbox tabs. Stored as a single string of
 * `id:urlEncodedName` entries separated by commas, so it needs no JSON library (which is
 * reflective and fragile under R8, see CLAUDE.md) and anything unreadable simply parses to nothing.
 */
object CustomTabs {

    const val ID_PREFIX = "CUSTOM_"
    const val MAX_TABS = 10
    const val MAX_NAME_LENGTH = 30

    fun newId(): String = ID_PREFIX + UUID.randomUUID().toString().replace("-", "")

    fun isCustomId(category: String?): Boolean = category?.startsWith(ID_PREFIX) == true

    fun cleanName(name: String): String = name.trim().take(MAX_NAME_LENGTH).trim()

    fun parse(serialized: String): List<CustomTab> = serialized.split(',')
        .mapNotNull { entry ->
            val parts = entry.split(':', limit = 2)
            if (parts.size != 2 || !isCustomId(parts[0])) return@mapNotNull null
            val name = try {
                cleanName(URLDecoder.decode(parts[1], "UTF-8"))
            } catch (e: Exception) {
                return@mapNotNull null
            }
            if (name.isEmpty()) null else CustomTab(parts[0], name)
        }
        .distinctBy { it.id }

    fun serialize(tabs: List<CustomTab>): String =
        tabs.joinToString(",") { "${it.id}:${URLEncoder.encode(it.name, "UTF-8")}" }

    /** Returns the new list, or the same list if [name] is blank or the tab limit is reached */
    fun add(tabs: List<CustomTab>, id: String, name: String): List<CustomTab> {
        val clean = cleanName(name)
        return if (clean.isEmpty() || tabs.size >= MAX_TABS) tabs else tabs + CustomTab(id, clean)
    }

    fun rename(tabs: List<CustomTab>, id: String, name: String): List<CustomTab> {
        val clean = cleanName(name)
        return if (clean.isEmpty()) tabs else tabs.map { if (it.id == id) it.copy(name = clean) else it }
    }

    fun remove(tabs: List<CustomTab>, id: String): List<CustomTab> = tabs.filter { it.id != id }
}
