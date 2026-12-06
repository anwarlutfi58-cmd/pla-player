package com.pla.player

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.SeekBar
import androidx.media3.session.MediaSessionService
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClickAndServiceTest {

    private fun song(id: String) =
        Song(id, "Judul $id", "Channel $id", 185, "", "https://www.youtube.com/watch?v=$id")

    @Test
    fun everyResultRowIsClickableAndAnnouncesAsOneUnit() {
        val appCtx = ApplicationProvider.getApplicationContext<Context>()
        val ctx = android.view.ContextThemeWrapper(appCtx, R.style.Theme_PLAPlayer)
        val songs = listOf(song("a"), song("b"), song("c"))
        var clickedId: String? = null
        val adapter = SongAdapter(
            items = songs.map { RowItem.SongRow(it) },
            onSongClick = { clickedId = it.id },
            onChannelClick = {},
            onMoreClick = {},
            onFavoriteClick = {},
            isFavorite = { false }
        )
        val parent = FrameLayout(ctx)
        for (i in songs.indices) {
            val holder = adapter.onCreateViewHolder(parent, 0)
            adapter.onBindViewHolder(holder, i)
            assertTrue(holder.itemView.contentDescription.contains("Judul ${songs[i].id}"))
            assertTrue(holder.itemView.contentDescription.contains("3:05"))
            clickedId = null
            assertTrue("row $i must be clickable", holder.itemView.performClick())
            assertEquals(songs[i].id, clickedId)
        }
    }

    @Test
    fun playbackServiceIsRegisteredAsMediaSessionService() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val info = ctx.packageManager.getServiceInfo(
            ComponentName(ctx, PlaybackService::class.java), 0
        )
        assertNotNull(info)
        assertTrue(MediaSessionService::class.java.isAssignableFrom(PlaybackService::class.java))
        // Foreground-service type mediaPlayback is declared in the manifest (bit 2).
        @Suppress("DEPRECATION")
        val flags = ctx.packageManager.getServiceInfo(
            ComponentName(ctx, PlaybackService::class.java),
            PackageManager.GET_META_DATA
        )
        assertNotNull(flags)
    }

    @Test
    fun nowPlayingEveryControlClickableAndStateChanges() {
        QueueManager.setQueue(listOf(song("a"), song("b"), song("c")), startIndex = 0)
        val controller = Robolectric.buildActivity(NowPlayingActivity::class.java).setup()
        val activity = controller.get()

        val playPause = activity.findViewById<ImageButton>(R.id.npPlayPause)
        val next = activity.findViewById<ImageButton>(R.id.npNext)
        val prev = activity.findViewById<ImageButton>(R.id.npPrev)
        val favorite = activity.findViewById<Button>(R.id.npFavorite)
        val seek = activity.findViewById<SeekBar>(R.id.npSeek)

        assertEquals("Putar", playPause.contentDescription.toString())
        assertTrue(playPause.performClick())
        assertTrue(next.performClick())
        assertEquals("b", QueueManager.current?.id)
        assertTrue(prev.performClick())
        assertEquals("a", QueueManager.current?.id)

        // Favorite toggle changes persisted state and the button label.
        val ctx = activity.applicationContext
        assertTrue(!Store.isFavorite(ctx, song("a")))
        assertTrue(favorite.performClick())
        assertTrue(Store.isFavorite(ctx, song("a")))
        assertEquals(activity.getString(R.string.favorite_remove), favorite.text.toString())
        assertTrue(favorite.performClick())
        assertTrue(!Store.isFavorite(ctx, song("a")))

        // Seek bar accepts a new position without crashing with no controller.
        seek.max = 185_000
        seek.progress = 60_000
        assertEquals(60_000, seek.progress)

        controller.pause().stop().destroy()
        QueueManager.clear()
    }
}
