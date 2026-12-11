package com.pla.player

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.ExecutionException

/**
 * Connects an activity to [PlaybackService] and KEEPS TRYING when the
 * connection fails.
 *
 * The previous version built the MediaController future exactly once and
 * swallowed any failure in an empty catch block, leaving `controller`
 * null forever — every song tap then dead-ended at "Pemutar belum siap".
 * This version:
 *  - records the real error (logcat tag `PLA-Playback` + [lastError]),
 *  - retries automatically with growing delays (1s, 2.5s, 5s),
 *  - exposes [reconnect] so a song tap can force a fresh attempt,
 *  - calls [onFailed] once all attempts are exhausted so the UI can fall
 *    back to local playback with an honest explanation.
 */
class PlayerConnection(
    context: Context,
    private val onConnected: (MediaController) -> Unit,
    private val onFailed: (String) -> Unit = {}
) {
    private val appContext: Context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())

    private var future: ListenableFuture<MediaController>? = null
    private var attempt = 0
    private var connecting = false
    private var released = false

    var controller: MediaController? = null
        private set

    /** Short human-readable cause of the most recent connection failure. */
    var lastError: String? = null
        private set

    init {
        if (isRobolectric) {
            // Robolectric cannot host a real MediaSessionService bind:
            // its ShadowInstrumentation delivers onServiceConnected with a
            // null ComponentName, which crashes INSIDE Media3
            // (MediaControllerImplBase$SessionServiceConnection) — proven
            // by the BottomNavTest/ClickAndServiceTest stack traces after
            // the manifest action was fixed. UI tests therefore skip the
            // bind; the real connection is proven by the emulator
            // instrumentation test (PlaybackConnectionTest) instead.
            lastError = "Koneksi service dilewati di lingkungan tes Robolectric"
            handler.post { if (!released) onFailed(lastError!!) }
        } else {
            connect()
        }
    }

    /** Force a fresh connection cycle (used when a song is tapped). */
    fun reconnect() {
        if (isRobolectric) return
        if (released || controller != null || connecting) return
        attempt = 0
        connect()
    }

    private fun connect() {
        if (released || controller != null || connecting) return
        connecting = true
        attempt++
        val f = try {
            MediaController.Builder(
                appContext,
                SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
            ).setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    // Service berhenti bersih (notifikasi digeser hilang /
                    // tombol Berhenti / lagu selesai): sambung ulang supaya
                    // ketukan lagu berikutnya tetap bekerja. Service yang
                    // hidup lagi dalam keadaan diam TIDAK menampilkan
                    // notifikasi — notifikasi yang digeser tetap hilang.
                    if (this@PlayerConnection.controller === controller) {
                        this@PlayerConnection.controller = null
                    }
                    Log.i(TAG, "Controller terputus dari service; menyambung ulang.")
                    handler.postDelayed({ reconnect() }, 500L)
                }
            }).buildAsync()
        } catch (e: Exception) {
            onAttemptFailed(shortMessage(e))
            return
        }
        future = f
        f.addListener({
            try {
                val c = f.get()
                connecting = false
                attempt = 0
                lastError = null
                controller = c
                if (!released) onConnected(c)
            } catch (e: Exception) {
                onAttemptFailed(shortMessage(unwrap(e)))
            }
        }, ContextCompat.getMainExecutor(appContext))
    }

    private fun onAttemptFailed(message: String) {
        connecting = false
        lastError = message
        Log.e(TAG, "Koneksi MediaController gagal (percobaan $attempt/$MAX_ATTEMPTS): $message")
        if (released) return
        if (attempt < MAX_ATTEMPTS) {
            val delay = BACKOFF_MS.getOrElse(attempt - 1) { BACKOFF_MS.last() }
            handler.postDelayed({ connect() }, delay)
        } else {
            Log.e(TAG, "Koneksi MediaController menyerah setelah $MAX_ATTEMPTS percobaan: $message")
            onFailed(message)
        }
    }

    private fun unwrap(e: Exception): Throwable =
        if (e is ExecutionException && e.cause != null) e.cause!! else e

    private fun shortMessage(t: Throwable): String {
        val name = t.javaClass.simpleName
        val msg = t.message?.take(120)
        return if (msg.isNullOrBlank()) name else "$name: $msg"
    }

    fun release() {
        released = true
        handler.removeCallbacksAndMessages(null)
        controller = null
        try {
            future?.let { MediaController.releaseFuture(it) }
        } catch (_: Exception) {
        }
        future = null
    }

    companion object {
        const val TAG = "PLA-Playback"
        const val MAX_ATTEMPTS = 4
        private val BACKOFF_MS = longArrayOf(1_000L, 2_500L, 5_000L)

        /** True when running under Robolectric (unit tests). */
        private val isRobolectric: Boolean by lazy {
            try {
                Class.forName("org.robolectric.Robolectric")
                true
            } catch (_: Throwable) {
                false
            }
        }
    }
}
