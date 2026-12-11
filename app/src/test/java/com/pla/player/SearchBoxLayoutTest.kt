package com.pla.player

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Permintaan Lutfi 2026-12-12: tombol Cari di DALAM kolom pencarian
 * (ujung dalam kolom), bukan tombol terpisah di sebelah luarnya —
 * di Beranda maupun halaman pencarian. Label tetap jelas "Cari"
 * dan urutan jelajah pembaca layar: kolom dulu, lalu tombolnya.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SearchBoxLayoutTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun assertSearchButtonInsideBox(layoutRes: Int) {
        val themed = ContextThemeWrapper(ctx, R.style.Theme_PLAPlayer)
        val root = LayoutInflater.from(themed).inflate(layoutRes, null) as ViewGroup
        val box = root.findViewById<ViewGroup>(R.id.searchBox)
        val input = root.findViewById<EditText>(R.id.searchInput)
        val button = root.findViewById<Button>(R.id.searchButton)
        assertSame("Kolom harus di dalam wadah pencarian", box, input.parent)
        assertSame("Tombol Cari harus DI DALAM kolom pencarian", box, button.parent)
        assertEquals("Cari", button.contentDescription.toString())
        assertEquals("Cari", button.text.toString())
        // Jelajah pembaca layar: tombol sesudah kolom.
        assertEquals(R.id.searchInput, button.accessibilityTraversalAfter)
        // Teks ketikan tidak tertutup tombol: padding akhir kolom
        // harus memberi ruang untuk tombol di ujung dalam.
        assertTrue(input.paddingEnd > button.paddingEnd)
    }

    @Test
    fun homeSearchButtonInsideSearchBox() {
        assertSearchButtonInsideBox(R.layout.activity_main)
    }

    @Test
    fun searchPageButtonInsideSearchBox() {
        assertSearchButtonInsideBox(R.layout.activity_search)
    }
}
