package com.pla.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure tests for search-history storage logic. */
class SearchHistoryTest {

    @Test
    fun newestFirstNoDuplicates() {
        var list = emptyList<String>()
        list = SearchHistory.add(list, "Separuh Aku")
        list = SearchHistory.add(list, "lutfi anwar")
        assertEquals(listOf("lutfi anwar", "Separuh Aku"), list)
        // Re-adding (any case) moves it to the top without duplicating.
        list = SearchHistory.add(list, "SEPARUH AKU")
        assertEquals(2, list.size)
        assertEquals("SEPARUH AKU", list[0])
    }

    @Test
    fun blankIgnoredAndCapEnforced() {
        var list = emptyList<String>()
        list = SearchHistory.add(list, "   ")
        assertTrue(list.isEmpty())
        repeat(30) { list = SearchHistory.add(list, "kata $it") }
        assertEquals(SearchHistory.MAX_ITEMS, list.size)
        assertEquals("kata 29", list[0])
    }

    @Test
    fun removeAndFilter() {
        val list = listOf("lutfi anwar", "Separuh Aku", "lagu lama")
        assertEquals(listOf("Separuh Aku", "lagu lama"), SearchHistory.remove(list, "LUTFI ANWAR"))
        assertEquals(list, SearchHistory.filter(list, ""))
        assertEquals(listOf("Separuh Aku"), SearchHistory.filter(list, "separuh"))
        assertTrue(SearchHistory.filter(list, "zzz").isEmpty())
    }
}
