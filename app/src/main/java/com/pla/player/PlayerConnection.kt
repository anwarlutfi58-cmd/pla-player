package com.pla.player

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture

/** Small helper that connects an activity to [PlaybackService]. */
class PlayerConnection(
    context: Context,
    private val onConnected: (MediaController) -> Unit
) {
    private val future: ListenableFuture<MediaController> = try {
        MediaController.Builder(
            context,
            SessionToken(context, ComponentName(context, PlaybackService::class.java))
        ).buildAsync()
    } catch (e: Exception) {
        // E.g. under Robolectric there is no real media service to bind to.
        SettableFuture.create()
    }

    var controller: MediaController? = null
        private set

    init {
        future.addListener({
            try {
                controller = future.get()
                controller?.let(onConnected)
            } catch (_: Exception) {
                // Playback service unavailable; UI stays usable for browsing.
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun release() {
        controller = null
        try {
            MediaController.releaseFuture(future)
        } catch (_: Exception) {
        }
    }
}
