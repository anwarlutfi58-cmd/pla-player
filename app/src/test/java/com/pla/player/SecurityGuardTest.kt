package com.pla.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Daftar periksa keamanan rilis (gaya MASVS) untuk manifest,
 * komponen exported, izin, dan cadangan data (2026-12-14).
 *
 * Aturannya: perubahan keamanan tidak boleh mundur diam-diam.
 * - Cadangan hanya daftar-izin prefs utama; data peka (riwayat
 *   putar/pencarian, posisi, cache Beranda, antrean) di prefs
 *   privat yang tidak pernah dicadangkan.
 * - Lalu lintas teks-biasa (cleartext) tetap mati.
 * - Komponen exported hanya yang beralasan tertulis di manifest.
 * - Izin persis daftar yang sudah ditinjau; izin baru = tes merah
 *   sampai alasannya ditulis dan daftar ini diperbarui sadar.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SecurityGuardTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun sourceFile(relative: String): File {
        val candidates = listOf(File(relative), File("app/$relative"))
        return candidates.firstOrNull { it.isFile }
            ?: fail("Berkas sumber tidak ditemukan: $relative dari ${File(".").absolutePath}")
                .let { File(relative) }
    }

    private fun manifest(): String =
        sourceFile("src/main/AndroidManifest.xml").readText()

    @Test
    fun backupIsAllowlistOnlyAndCleartextOff() {
        val m = manifest()
        assertTrue(
            "allowBackup hanya boleh true bersama aturan cadangan",
            m.contains("android:allowBackup=\"true\"") &&
                m.contains("android:fullBackupContent=\"@xml/backup_rules\"") &&
                m.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\"")
        )
        assertTrue(
            "usesCleartextTraffic harus tetap false",
            m.contains("android:usesCleartextTraffic=\"false\"")
        )
        assertFalse(
            "debuggable tidak boleh dinyalakan di manifest",
            m.contains("android:debuggable=\"true\"")
        )

        val backupRules = sourceFile("src/main/res/xml/backup_rules.xml").readText()
        val extraction =
            sourceFile("src/main/res/xml/data_extraction_rules.xml").readText()
        for ((name, rules) in listOf("backup_rules" to backupRules, "data_extraction_rules" to extraction)) {
            val includes = Regex("""<include\s+domain="([^"]+)"\s+path="([^"]+)"""")
                .findAll(rules).map { it.groupValues[1] to it.groupValues[2] }.toList()
            assertTrue("$name harus punya include daftar-izin", includes.isNotEmpty())
            assertTrue(
                "$name hanya boleh mencadangkan prefs utama, ketemu: $includes",
                includes.all { it == ("sharedpref" to "pla_player.xml") }
            )
        }
        // Cadangan awan DAN pindah perangkat sama-sama dibatasi.
        assertTrue(extraction.contains("<cloud-backup>"))
        assertTrue(extraction.contains("<device-transfer>"))
    }

    @Test
    fun exportedComponentsAreOnlyTheJustifiedOnes() {
        val m = manifest()
        val components = Regex(
            """<(activity|service|receiver|provider)\b[^>]*?android:name="([^"]+)"[^>]*?android:exported="(true|false)"""",
            RegexOption.DOT_MATCHES_ALL
        ).findAll(m).map { it.groupValues[2] to it.groupValues[3] }.toList()
        assertTrue("Komponen manifest tidak terbaca: $components", components.size >= 7)
        val exported = components.filter { it.second == "true" }.map { it.first }.toSet()
        assertEquals(
            "Exported hanya MainActivity (peluncur) dan PlaybackService " +
                "(MediaSessionService untuk kendali headset/notifikasi), " +
                "dengan alasan tertulis di manifest",
            setOf(".MainActivity", ".PlaybackService"),
            exported
        )
        // Semua komponen lain tegas exported=false, bukan bawaan.
        assertTrue(components.filter { it.second == "false" }.size >= 5)
    }

    @Test
    fun permissionsAreExactlyTheReviewedSet() {
        val m = manifest()
        val permissions = Regex("""<uses-permission\s+android:name="([^"]+)"""")
            .findAll(m).map { it.groupValues[1] }.toSet()
        assertEquals(
            "Izin berubah: tulis alasannya di manifest dan perbarui " +
                "daftar tinjauan ini dengan sadar",
            setOf(
                "android.permission.INTERNET",
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.FOREGROUND_SERVICE",
                "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK",
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.WAKE_LOCK",
                "android.permission.ACCESS_WIFI_STATE",
                "android.permission.CHANGE_WIFI_STATE"
            ),
            permissions
        )
    }

    private fun song(id: String) =
        Song(id, "Judul $id", "Channel", 185, "", "https://www.youtube.com/watch?v=$id")

    @Test
    fun sensitiveDataLivesInPrivatePrefsNotBackedUpPrefs() {
        // Data versi lama: semua masih di prefs utama (yang dicadangkan).
        val main = ctx.getSharedPreferences("pla_player", Context.MODE_PRIVATE)
        val historyArr = JSONArray().put(song("h1").toJson())
        val favArr = JSONArray().put(song("f1").toJson())
        main.edit()
            .putString("history", historyArr.toString())
            .putString("search_history", JSONArray().put("lagu lama").toString())
            .putString("last_positions", """{"h1":42000}""")
            .putInt("queue_state_index", 0)
            .putBoolean("want_playing", true)
            .putString("favorites", favArr.toString())
            .commit()

        // Akses Store apa pun memindahkan data peka keluar dari
        // berkas yang dicadangkan, tanpa kehilangan isinya.
        assertEquals(listOf("h1"), Store.history(ctx).map { it.id })
        assertEquals(listOf("lagu lama"), Store.searchHistory(ctx))
        assertTrue(Store.playbackWantPlaying(ctx))

        val mainAfter = ctx.getSharedPreferences("pla_player", Context.MODE_PRIVATE)
        for (key in listOf(
            "history", "search_history", "last_positions",
            "queue_state", "queue_state_index", "want_playing",
            "home_feed", "home_feed_at"
        )) {
            assertFalse(
                "Kunci peka '$key' tidak boleh tertinggal di prefs cadangan",
                mainAfter.contains(key)
            )
        }
        val priv = ctx.getSharedPreferences("pla_player_private", Context.MODE_PRIVATE)
        assertTrue(priv.contains("history"))
        assertTrue(priv.contains("search_history"))
        assertTrue(priv.contains("last_positions"))

        // Playlist tetap di prefs utama: pemulihan ke HP baru wajar.
        assertTrue(mainAfter.contains("favorites"))
        assertEquals(listOf("f1"), Store.favorites(ctx).map { it.id })

        // Tulisan baru juga langsung ke berkas privat.
        Store.addToHistory(ctx, song("h2"))
        Store.addSearchTerm(ctx, "lagu baru")
        assertFalse(mainAfter.contains("history"))
        assertFalse(mainAfter.contains("search_history"))
        assertEquals("h2", Store.history(ctx).first().id)
        assertTrue(Store.searchHistory(ctx).contains("lagu baru"))
    }
}
