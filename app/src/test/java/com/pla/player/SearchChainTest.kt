package com.pla.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Regression tests for the 2026-12-07 phone bug: a source returning an
 * EMPTY list must never be treated as the final answer — the chain has
 * to continue to the next source, and total failure must surface as an
 * honest [SearchFailedException], never as "no results".
 */
class SearchChainTest {

    @Test
    fun emptyResultFallsThroughToNextSource() {
        val tried = mutableListOf<String>()
        val (source, results) = SearchChain.firstNonEmpty(
            listOf(
                "First" to { tried.add("First"); emptyList<String>() },
                "Second" to { tried.add("Second"); listOf("lagu") },
                "Third" to { tried.add("Third"); listOf("lain") }
            )
        )
        assertEquals("Second", source)
        assertEquals(listOf("lagu"), results)
        // The chain stops at the first non-empty source.
        assertEquals(listOf("First", "Second"), tried)
    }

    @Test
    fun exceptionFallsThroughToNextSource() {
        val (source, results) = SearchChain.firstNonEmpty(
            listOf(
                "Broken" to { throw IllegalStateException("HTTP 403") },
                "Works" to { listOf("a", "b") }
            )
        )
        assertEquals("Works", source)
        assertEquals(2, results.size)
    }

    @Test
    fun allSourcesEmptyOrFailingThrowsHonestFailure() {
        try {
            SearchChain.firstNonEmpty(
                listOf(
                    "One" to { emptyList<String>() },
                    "Two" to { throw IllegalStateException("HTTP 530") }
                )
            )
            fail("Expected SearchFailedException")
        } catch (e: SearchFailedException) {
            assertTrue(e.message!!.contains("Pencarian gagal dari semua sumber"))
            assertTrue(e.message!!.contains("Periksa internet"))
            // Per-source detail is carried for diagnosis.
            assertTrue(e.details.contains("One: kosong"))
            assertTrue(e.details.contains("Two"))
            assertTrue(e.details.contains("530"))
        }
    }

    @Test
    fun audioChainSkipsFailuresAndBlankUrls() {
        val (source, url) = SearchChain.firstSuccess(
            listOf(
                "A" to { throw IllegalStateException("bot wall") },
                "B" to { "" },
                "C" to { "https://example.com/audio.webm" }
            )
        )
        assertEquals("C", source)
        assertEquals("https://example.com/audio.webm", url)
    }

    @Test
    fun audioChainAllFailingThrows() {
        try {
            SearchChain.firstSuccess(listOf("A" to { throw RuntimeException("x") }))
            fail("Expected SearchFailedException")
        } catch (e: SearchFailedException) {
            assertTrue(e.message!!.contains("Pencarian gagal dari semua sumber"))
        }
    }
}
