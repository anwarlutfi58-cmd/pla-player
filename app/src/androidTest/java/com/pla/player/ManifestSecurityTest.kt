package com.pla.player

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Penjaga manifest GABUNGAN (termasuk komponen dari pustaka) di
 * emulator: komponen exported tanpa perlindungan izin hanya boleh
 * MainActivity (peluncur) dan PlaybackService (MediaSessionService).
 * Komponen pustaka yang exported wajib dilindungi izin (mis.
 * ProfileInstallReceiver berizin DUMP), kalau tidak tes ini merah
 * supaya ditinjau sadar, bukan lolos diam-diam.
 */
@RunWith(AndroidJUnit4::class)
class ManifestSecurityTest {

    @Test
    fun mergedManifestExportedComponentsAreJustified() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
                PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS
        )
        val allowedUnprotected = setOf(
            "com.pla.player.MainActivity",
            "com.pla.player.PlaybackService"
        )
        val offenders = mutableListOf<String>()
        fun check(kind: String, name: String, exported: Boolean, permission: String?) {
            if (exported && permission == null && name !in allowedUnprotected) {
                offenders.add("$kind $name exported tanpa izin")
            }
        }
        info.activities?.forEach { check("activity", it.name, it.exported, it.permission) }
        info.services?.forEach { check("service", it.name, it.exported, it.permission) }
        info.receivers?.forEach { check("receiver", it.name, it.exported, it.permission) }
        info.providers?.forEach {
            check("provider", it.name, it.exported, it.readPermission ?: it.writePermission)
        }
        assertTrue(
            "Komponen exported tanpa alasan/izin di manifest gabungan: $offenders",
            offenders.isEmpty()
        )
        // Cleartext mati juga di manifest gabungan.
        assertTrue(
            "usesCleartextTraffic harus mati",
            (info.applicationInfo.flags and
                android.content.pm.ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC) == 0
        )
    }
}
