package com.pla.player

import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Bottom navigation (pola YouTube, permintaan Lutfi 2026-12-07):
 * the old top tab row (HASIL / RIWAYAT / FAVORIT) moved to a fixed
 * bottom bar — Beranda / Riwayat / Favorit. Clicking each item must
 * swap the list + status label, and the active item must carry the
 * selected state TalkBack announces.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BottomNavTest {

    private fun song(id: String) =
        Song(id, "Judul $id", "Channel $id", 185, "", "https://www.youtube.com/watch?v=$id")

    @Test
    fun bottomNavSwitchesPagesLabelsAndSelectedState() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()

        val navHome = activity.findViewById<View>(R.id.navHome)
        val navHistory = activity.findViewById<View>(R.id.navHistory)
        val navFavorites = activity.findViewById<View>(R.id.navFavorites)
        val status = activity.findViewById<TextView>(R.id.statusText)
        val list = activity.findViewById<RecyclerView>(R.id.songList)

        // Clear labels for TalkBack.
        assertEquals("Beranda, hasil pencarian", navHome.contentDescription.toString())
        assertEquals("Riwayat putar", navHistory.contentDescription.toString())
        assertEquals("Lagu favorit", navFavorites.contentDescription.toString())

        // Beranda is the default selected page.
        assertTrue(navHome.isSelected)
        assertFalse(navHistory.isSelected)
        assertFalse(navFavorites.isSelected)

        // Seed one history entry and one favorite.
        val ctx = activity.applicationContext
        Store.addToHistory(ctx, song("h1"))
        Store.toggleFavorite(ctx, song("f1"))

        // Riwayat: list shows the seeded entry, status + selection follow.
        assertTrue(navHistory.performClick())
        assertTrue(navHistory.isSelected)
        assertFalse(navHome.isSelected)
        assertTrue(status.text.toString().contains("Riwayat putar: 1 lagu"))
        assertEquals(1, list.adapter?.itemCount)

        // Favorit: same behaviour.
        assertTrue(navFavorites.performClick())
        assertTrue(navFavorites.isSelected)
        assertFalse(navHistory.isSelected)
        assertTrue(status.text.toString().contains("Lagu favorit: 1 lagu"))
        assertEquals(1, list.adapter?.itemCount)

        // Back to Beranda (empty results -> ready label).
        assertTrue(navHome.performClick())
        assertTrue(navHome.isSelected)
        assertFalse(navFavorites.isSelected)
        assertEquals(activity.getString(R.string.status_ready), status.text.toString())
        assertEquals(0, list.adapter?.itemCount)

        controller.pause().stop().destroy()
    }
}
