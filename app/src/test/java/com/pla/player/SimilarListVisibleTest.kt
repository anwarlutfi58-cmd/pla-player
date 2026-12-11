package com.pla.player

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Perbaikan 2026-12-11 — tangkapan layar Lutfi: di layar Sedang Diputar
 * ("Melati - Fira Cantika") di bawah tombol MODE LANJUT kosong hitam,
 * daftar lagu serupa tidak muncul sama sekali.
 *
 * Akar masalah layout lama: LinearLayout match_parent TANPA gulir;
 * konten tetap di atas daftar sudah ±764dp sehingga RecyclerView
 * lagu serupa (layout_weight=1) mendapat tinggi sisa ~0 dan judul +
 * daftarnya terdorong keluar layar. Status memuat/gagal juga ditulis
 * ke status yang sama dengan "Memutar: ..." lalu tertimpa.
 *
 * Tes ini membuktikan: layar bisa digulir, bagian Lagu Serupa tepat
 * di bawah Mode Lanjut, daftar terisi & terlihat (tinggi > 0), baris
 * bisa diketuk untuk memutar, dan keadaan gagal menampilkan status
 * jujur + tombol "Coba Lagi Muat Lagu Serupa" yang benar-benar bekerja.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SimilarListVisibleTest {

    private fun song(id: String, title: String, channel: String) =
        Song(id, title, channel, 380, "", "https://www.youtube.com/watch?v=$id")

    private val melati = song("melati1", "Melati", "Fira Cantika")
    private val fakeSimilar = listOf(
        song("serupa1", "Tresno Tekan Mati", "Fira Cantika"),
        song("serupa2", "LDR (Langgeng Dayaning Rasa)", "Denny Caknan"),
        song("serupa3", "Sugeng Dalu", "Denny Caknan")
    )

    @After
    fun tearDown() {
        NowPlayingActivity.similarFetcherOverride = null
        QueueManager.clear()
    }

    /** Tunggu keadaan UI terpenuhi (pengambilan serupa berjalan di IO). */
    private fun awaitUi(description: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (condition()) return
            Thread.sleep(50)
        }
        ShadowLooper.idleMainLooper()
        assertTrue("Menunggu terlalu lama: $description", condition())
    }

    private fun collectIds(root: View, out: MutableList<Int>) {
        out.add(root.id)
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) collectIds(root.getChildAt(i), out)
        }
    }

    @Test
    fun similarListFilledAndVisibleBelowModeButton() {
        NowPlayingActivity.similarFetcherOverride = { fakeSimilar }
        QueueManager.setQueue(listOf(melati), startIndex = 0)
        val controller = Robolectric.buildActivity(NowPlayingActivity::class.java).setup()
        val activity = controller.get()

        val list = activity.findViewById<RecyclerView>(R.id.npSimilarList)
        val similarStatus = activity.findViewById<TextView>(R.id.npSimilarStatus)
        val retry = activity.findViewById<Button>(R.id.npSimilarRetry)

        awaitUi("daftar lagu serupa terisi") { (list.adapter?.itemCount ?: 0) == fakeSimilar.size }
        assertTrue(
            "status serupa menyebut jumlahnya: ${similarStatus.text}",
            similarStatus.text.contains("${fakeSimilar.size} lagu serupa")
        )
        assertEquals(View.GONE, retry.visibility)

        // Urutan di layar: Mode Lanjut -> judul Lagu Serupa -> status -> daftar.
        val ids = mutableListOf<Int>()
        collectIds(activity.window.decorView, ids)
        val modeAt = ids.indexOf(R.id.npMode)
        val titleAt = ids.indexOf(R.id.npSimilarTitle)
        val statusAt = ids.indexOf(R.id.npSimilarStatus)
        val listAt = ids.indexOf(R.id.npSimilarList)
        assertTrue("Mode Lanjut ada", modeAt >= 0)
        assertTrue("judul Lagu Serupa tepat sesudah Mode Lanjut", titleAt > modeAt)
        assertTrue("status serupa sesudah judulnya", statusAt > titleAt)
        assertTrue("daftar serupa sesudah statusnya", listAt > statusAt)

        // Layar bisa digulir dan daftar TIDAK terjepit tinggi nol
        // (inilah cacat tangkapan layar Lutfi).
        val scroll = activity.findViewById<ScrollView>(R.id.npScroll)
        val decor = activity.window.decorView
        // Ukuran layar HP dalam dp (kepadatan Robolectric 1.0): isi
        // layar memang lebih tinggi dari layarnya, seperti di HP Lutfi.
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY)
        )
        decor.layout(0, 0, 360, 640)
        ShadowLooper.idleMainLooper()
        assertTrue(
            "isi layar lebih tinggi dari layar, jadi bisa digulir: " +
                "isi=${scroll.getChildAt(0).height} layar=${scroll.height}",
            scroll.getChildAt(0).height > scroll.height
        )
        assertTrue("daftar lagu serupa punya tinggi nyata: ${list.height}", list.height > 0)
        assertTrue("baris lagu serupa benar-benar tampil", list.childCount > 0)

        // Ketuk baris pertama: lagu serupa itu yang diputar, antrean
        // mengikuti daftar lagu serupa.
        val firstRow = list.getChildAt(0)
        assertTrue(
            "baris mengumumkan judulnya: ${firstRow.contentDescription}",
            firstRow.contentDescription.contains("Tresno Tekan Mati")
        )
        assertTrue(firstRow.performClick())
        assertEquals("serupa1", QueueManager.current?.id)
        assertEquals(fakeSimilar.map { it.id }, QueueManager.queue.map { it.id })

        controller.pause().stop().destroy()
    }

    @Test
    fun similarFailureShowsHonestStatusAndRetryWorks() {
        NowPlayingActivity.similarFetcherOverride = {
            throw IllegalStateException("jaringan putus (tes)")
        }
        QueueManager.setQueue(listOf(melati), startIndex = 0)
        val controller = Robolectric.buildActivity(NowPlayingActivity::class.java).setup()
        val activity = controller.get()

        val list = activity.findViewById<RecyclerView>(R.id.npSimilarList)
        val similarStatus = activity.findViewById<TextView>(R.id.npSimilarStatus)
        val retry = activity.findViewById<Button>(R.id.npSimilarRetry)

        // Gagal TIDAK boleh jadi ruang kosong diam: status jujur terbaca
        // + tombol coba lagi tampil.
        awaitUi("tombol coba lagi tampil sesudah gagal") { retry.visibility == View.VISIBLE }
        assertTrue(
            "status gagal jujur: ${similarStatus.text}",
            similarStatus.text.contains("Gagal memuat lagu serupa")
        )
        assertEquals(0, list.adapter?.itemCount ?: -1)
        assertEquals("Coba Lagi Muat Lagu Serupa", retry.text.toString())

        // Coba lagi sesudah jaringan pulih: daftar terisi, tombol hilang.
        NowPlayingActivity.similarFetcherOverride = { fakeSimilar }
        assertTrue(retry.performClick())
        awaitUi("daftar terisi sesudah coba lagi") {
            (list.adapter?.itemCount ?: 0) == fakeSimilar.size
        }
        assertEquals(View.GONE, retry.visibility)
        assertTrue(similarStatus.text.contains("${fakeSimilar.size} lagu serupa"))

        controller.pause().stop().destroy()
    }

    @Test
    fun similarEmptyShowsHonestStatusAndRetry() {
        NowPlayingActivity.similarFetcherOverride = { emptyList() }
        QueueManager.setQueue(listOf(melati), startIndex = 0)
        val controller = Robolectric.buildActivity(NowPlayingActivity::class.java).setup()
        val activity = controller.get()

        val similarStatus = activity.findViewById<TextView>(R.id.npSimilarStatus)
        val retry = activity.findViewById<Button>(R.id.npSimilarRetry)

        awaitUi("tombol coba lagi tampil saat kosong") { retry.visibility == View.VISIBLE }
        assertTrue(
            "status kosong jujur: ${similarStatus.text}",
            similarStatus.text.contains("Belum ada lagu serupa")
        )

        controller.pause().stop().destroy()
    }
}
