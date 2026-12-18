package dev.octoshrimpy.quik.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomTabsTest {

    @Test
    fun roundTripKeepsNamesWithPunctuation() {
        val tabs = listOf(CustomTab("CUSTOM_a", "Work, Stuff: 100%"), CustomTab("CUSTOM_b", "Família ☕"))
        assertEquals(tabs, CustomTabs.parse(CustomTabs.serialize(tabs)))
    }

    @Test
    fun garbageParsesToEmpty() {
        assertTrue(CustomTabs.parse("").isEmpty())
        assertTrue(CustomTabs.parse("nonsense,PERSONAL:x,CUSTOM_z").isEmpty())
    }

    @Test
    fun addTrimsCapsAndRejectsBlank() {
        assertTrue(CustomTabs.add(emptyList(), "CUSTOM_a", "   ").isEmpty())
        val added = CustomTabs.add(emptyList(), "CUSTOM_a", "  " + "x".repeat(100) + "  ")
        assertEquals(CustomTabs.MAX_NAME_LENGTH, added.single().name.length)
    }

    @Test
    fun addStopsAtLimit() {
        var tabs = emptyList<CustomTab>()
        repeat(CustomTabs.MAX_TABS + 3) { tabs = CustomTabs.add(tabs, "CUSTOM_$it", "t$it") }
        assertEquals(CustomTabs.MAX_TABS, tabs.size)
    }

    @Test
    fun renameAndRemove() {
        val tabs = listOf(CustomTab("CUSTOM_a", "A"), CustomTab("CUSTOM_b", "B"))
        assertEquals("Z", CustomTabs.rename(tabs, "CUSTOM_b", " Z ")[1].name)
        assertEquals(tabs, CustomTabs.rename(tabs, "CUSTOM_b", " "))
        assertEquals(listOf(tabs[0]), CustomTabs.remove(tabs, "CUSTOM_b"))
    }
}
