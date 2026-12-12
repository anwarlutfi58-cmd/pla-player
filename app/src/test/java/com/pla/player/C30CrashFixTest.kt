package com.pla.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Regresi crash Realme C30 (Android 11/API 30) 2026-12-12, terbukti
 * screenshot Lutfi: NoSuchMethodError URLDecoder.decode(String,
 * Charset) dari dalam NewPipeExtractor saat lagu mau diputar.
 * API itu baru ada di Android 13 (API 33); Error-nya dulu lolos dari
 * catch Exception dan aplikasi terhenti.
 */
class C30CrashFixTest {

    @Test
    fun extractorOnlyOnApi33AndAbove() {
        // C30 Android 11 = API 30, A10s Android 9-11 = API 28-30.
        assertFalse(ExtractorCompat.isSupported(28))
        assertFalse(ExtractorCompat.isSupported(30))
        assertFalse(ExtractorCompat.isSupported(32))
        assertTrue(ExtractorCompat.isSupported(33))
        assertTrue(ExtractorCompat.isSupported(34))
        try {
            ExtractorCompat.requireSupported(30)
            fail("Extractor di API 30 harus ditolak jujur")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("Android lama"))
        }
    }

    @Test
    fun noSuchMethodErrorFallsThroughToNextSource() {
        // Persis error screenshot: Error, bukan Exception.
        val (source, url) = SearchChain.firstSuccess(
            listOf(
                "NewPipe" to {
                    throw NoSuchMethodError(
                        "No static method decode(Ljava/lang/String;" +
                            "Ljava/nio/charset/Charset;)Ljava/lang/String; " +
                            "in class Ljava/net/URLDecoder;"
                    )
                },
                "InnerTube" to { "https://example.com/audio.m4a" }
            )
        )
        assertEquals("InnerTube", source)
        assertEquals("https://example.com/audio.m4a", url)
    }

    @Test
    fun outOfMemoryErrorFallsThroughSearchChain() {
        val (source, results) = SearchChain.firstNonEmpty(
            listOf(
                "Berat" to { throw OutOfMemoryError("heap habis") },
                "Ringan" to { listOf("lagu") }
            )
        )
        assertEquals("Ringan", source)
        assertEquals(listOf("lagu"), results)
    }

    @Test
    fun c30VariantsGetLowRamProfile() {
        // C30 RAM 2 GB dan 3 GB, juga kelas memori kecil Android Go.
        assertTrue(DeviceTuning.profile(2_000_000_000L, false).lowRam)
        assertTrue(DeviceTuning.profile(3_000_000_000L, false).lowRam)
        assertTrue(
            DeviceTuning.profile(4_000_000_000L, false, memoryClassMb = 128).lowRam
        )
        assertTrue(
            DeviceTuning.profile(4_000_000_000L, false, memoryClassMb = 192).lowRam
        )
        // HP normal Lutfi tidak ikut diringankan.
        assertFalse(
            DeviceTuning.profile(8_000_000_000L, false, memoryClassMb = 256).lowRam
        )
    }

    @Test
    fun crashNoteCarriesDeviceInfo() {
        val note = CrashRecorder.format(
            "main",
            NoSuchMethodError("decode Charset"),
            1_700_000_000_000L,
            "HP: realme RMX3581, Android 11 (SDK 30), kelas memori 128 MB"
        )
        assertTrue(note.contains("realme RMX3581"))
        assertTrue(note.contains("SDK 30"))
        assertTrue(
            CrashRecorder.summaryOf(note).contains("NoSuchMethodError")
        )
    }

    /**
     * Penjaga sumber: pola decode/encode dengan Charset (API 33+)
     * tidak boleh muncul lagi di kode aplikasi; overload lama
     * "UTF-8" yang dipakai. Juga API Java baru lain yang tidak ada
     * di minSdk 24 tanpa penjagaan.
     */
    @Test
    fun sourceHasNoNewApiPatterns() {
        val roots = listOf(
            File("src/main/java/com/pla/player"),
            File("app/src/main/java/com/pla/player")
        )
        val root = roots.firstOrNull { it.isDirectory }
        if (root == null) {
            fail("Folder sumber tidak ditemukan dari ${File(".").absolutePath}")
            return
        }
        val forbidden = listOf(
            Regex("""URLDecoder\.decode\([^)]*Charset"""),
            Regex("""URLEncoder\.encode\([^)]*Charset"""),
            Regex("""decode\([^)]*Charsets\."""),
            Regex("""encode\([^)]*Charsets\."""),
            Regex("""java\.util\.Base64"""),
            Regex("""readAllBytes|transferTo\("""),
            Regex("""java\.time\."""),
            Regex("""requireNonNullElse"""),
            Regex("""(?<!Immutable)List\.of\(|(?<!Immutable)Map\.of\(|Set\.of\(""")
        )
        val offenders = mutableListOf<String>()
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val text = file.readText()
                forbidden.forEach { pattern ->
                    if (pattern.containsMatchIn(text)) {
                        offenders.add("${file.name}: $pattern")
                    }
                }
            }
        assertTrue(
            "Pola API baru terlarang ditemukan: $offenders",
            offenders.isEmpty()
        )
    }
}
