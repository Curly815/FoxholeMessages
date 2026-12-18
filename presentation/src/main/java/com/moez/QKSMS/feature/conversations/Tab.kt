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
package dev.octoshrimpy.quik.feature.conversations

import dev.octoshrimpy.quik.R
import dev.octoshrimpy.quik.util.CustomTabs

/**
 * An inbox tab: one of the four built-in ones, or a user-created one. Identity is the [id] alone,
 * so a tab keeps its place in maps/pages when a custom tab is renamed. The built-in ids are the
 * old enum names, which keeps the existing per-tab rename preferences working.
 *
 * For custom tabs the [category] is the tab's own id, which is what gets stored as a
 * conversation's override or a sender rule's category.
 */
class Tab private constructor(
    val id: String,
    val category: String?,
    val titleRes: Int?,
    val customName: String? = null
) {

    val name: String get() = id

    val isCustom: Boolean get() = customName != null

    override fun equals(other: Any?): Boolean = other is Tab && other.id == id

    override fun hashCode(): Int = id.hashCode()

    override fun toString(): String = "Tab($id)"

    companion object {
        val PERSONAL = Tab("PERSONAL", "PERSONAL", R.string.tab_personal)
        val TRANSACTIONS = Tab("TRANSACTIONS", "TRANSACTIONAL", R.string.tab_transactions)
        val PROMOTIONS = Tab("PROMOTIONS", "PROMOTIONAL", R.string.tab_promotions)
        val STARRED = Tab("STARRED", null, R.string.tab_starred)

        val builtIns = listOf(PERSONAL, TRANSACTIONS, PROMOTIONS, STARRED)

        /** Built-in tabs then custom tabs by default, rearranged by the user's saved order */
        fun all(serializedCustomTabs: String, serializedOrder: String = ""): List<Tab> {
            val tabs = builtIns + CustomTabs.parse(serializedCustomTabs).map { Tab(it.id, it.id, null, it.name) }
            // Tabs missing from the saved order (e.g. just created) keep their default spot
            // after the ones that are listed
            val order = serializedOrder.split(',').filter { it.isNotBlank() }
            return tabs.sortedBy { tab -> order.indexOf(tab.id).takeIf { it >= 0 } ?: Int.MAX_VALUE }
        }
    }
}
