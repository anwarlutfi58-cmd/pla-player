package com.pla.player

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pencatat "aplikasi tiba-tiba terhenti" (perbaikan A10s 2026-12-11).
 *
 * Sebelumnya tidak ada penangkap exception sama sekali: bila aplikasi
 * terhenti di HP orang lain, laporannya hanya "tiba-tiba terhenti"
 * tanpa bukti penyebab. Sekarang exception yang tidak tertangkap
 * dicatat ke berkas kecil di penyimpanan aplikasi SEBELUM aplikasi
 * benar-benar ditutup sistem, lalu saat aplikasi dibuka lagi catatan
 * itu ditampilkan sebagai status jujur di layar utama (sekali saja),
 * supaya pemilik HP bisa menyampaikan teks kesalahannya persis.
 *
 * Penangkap ini TIDAK menelan crash: setelah mencatat, exception
 * diteruskan ke penangkap bawaan sistem, aplikasi tetap tertutup
 * seperti biasa. Pencatatan dibuat sangat sederhana dan dibungkus
 * try/catch agar tidak pernah menimbulkan crash kedua.
 */
object CrashRecorder {

    const val FILE_NAME = "catatan-terhenti.txt"

    @Volatile
    private var installed = false

    /** Pasang penangkap global (dipanggil sekali dari PlaApplication). */
    fun install(context: Context) {
        if (installed) return
        installed = true
        val appCtx = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                write(appCtx, thread, error)
            } catch (_: Throwable) {
                // Pencatatan tidak boleh menimbulkan crash kedua.
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Tulis catatan crash terakhir (menimpa catatan sebelumnya). */
    fun write(context: Context, thread: Thread, error: Throwable) {
        val text = format(
            thread.name, error, System.currentTimeMillis(), deviceInfo(context)
        )
        File(context.filesDir, FILE_NAME).writeText(text)
    }

    /** Model HP + Android + kelas memori, supaya laporan berikutnya jelas. */
    private fun deviceInfo(context: Context): String = try {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE)
            as? android.app.ActivityManager
        val version = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        } catch (_: Throwable) {
            "?"
        }
        "HP: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, " +
            "Android ${android.os.Build.VERSION.RELEASE} " +
            "(SDK ${android.os.Build.VERSION.SDK_INT}), " +
            "kelas memori ${am?.memoryClass ?: -1} MB, " +
            "RAM kecil=${am?.isLowRamDevice}, PLA Player $version"
    } catch (_: Throwable) {
        ""
    }

    /**
     * Ambil catatan crash terakhir untuk ditampilkan SEKALI, lalu
     * hapus berkasnya agar tidak tampil lagi di pembukaan berikutnya.
     * Mengembalikan null bila tidak ada catatan.
     */
    fun consume(context: Context): String? {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return null
        val text = try {
            file.readText()
        } catch (_: Exception) {
            null
        }
        try {
            file.delete()
        } catch (_: Exception) {
        }
        return text?.takeIf { it.isNotBlank() }
    }

    /** Baris ringkas "Kesalahan: ..." dari catatan, untuk status layar. */
    fun summaryOf(note: String): String =
        note.lineSequence()
            .firstOrNull { it.startsWith("Kesalahan:") }
            ?.removePrefix("Kesalahan:")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "kesalahan tidak diketahui"

    /** Format catatan (logika murni, dites unit). */
    fun format(
        threadName: String,
        error: Throwable,
        timeMillis: Long,
        deviceInfo: String = ""
    ): String {
        val waktu = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(timeMillis))
        val sb = StringBuilder()
        sb.appendLine("PLA Player sebelumnya terhenti.")
        sb.appendLine("Waktu: $waktu")
        sb.appendLine("Bagian: $threadName")
        if (deviceInfo.isNotBlank()) sb.appendLine(deviceInfo)
        val pesan = error.message?.replace('\n', ' ')?.take(200)
        sb.appendLine(
            "Kesalahan: ${error.javaClass.simpleName}" +
                (if (pesan.isNullOrBlank()) "" else ": $pesan")
        )
        error.stackTrace.take(12).forEach { frame ->
            sb.appendLine("di ${frame.className}.${frame.methodName} (${frame.fileName}:${frame.lineNumber})")
        }
        var cause = error.cause
        var depth = 0
        while (cause != null && depth < 3) {
            sb.appendLine(
                "Sebab: ${cause.javaClass.simpleName}: " +
                    (cause.message?.replace('\n', ' ')?.take(200) ?: "")
            )
            cause.stackTrace.take(4).forEach { frame ->
                sb.appendLine(
                    "di ${frame.className}.${frame.methodName} " +
                        "(${frame.fileName}:${frame.lineNumber})"
                )
            }
            cause = cause.cause
            depth++
        }
        return sb.toString().take(3000)
    }
}
