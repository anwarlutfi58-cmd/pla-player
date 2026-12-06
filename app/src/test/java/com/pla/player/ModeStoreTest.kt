package com.pla.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The continuation mode persists across reads (default Campur). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModeStoreTest {

    @Test
    fun nextModePersistsAndDefaultsToMix() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        Store.setNextMode(ctx, NextMode.MIX)
        assertEquals(NextMode.MIX, Store.nextMode(ctx))
        Store.setNextMode(ctx, NextMode.CHANNEL)
        assertEquals(NextMode.CHANNEL, Store.nextMode(ctx))
        Store.setNextMode(ctx, NextMode.SHUFFLE)
        assertEquals(NextMode.SHUFFLE, Store.nextMode(ctx))
        Store.setNextMode(ctx, NextMode.MIX)
    }

    @Test
    fun searchHistoryPersistsViaStore() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        Store.clearSearchHistory(ctx)
        Store.addSearchTerm(ctx, "Separuh Aku")
        Store.addSearchTerm(ctx, "lutfi anwar")
        Store.addSearchTerm(ctx, "separuh aku")
        assertEquals(listOf("separuh aku", "lutfi anwar"), Store.searchHistory(ctx))
        Store.removeSearchTerm(ctx, "LUTfi Anwar")
        assertEquals(listOf("separuh aku"), Store.searchHistory(ctx))
        Store.clearSearchHistory(ctx)
        assertEquals(emptyList<String>(), Store.searchHistory(ctx))
    }
}
