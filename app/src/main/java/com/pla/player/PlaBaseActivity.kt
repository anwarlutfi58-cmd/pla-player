package com.pla.player

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.appcompat.app.AppCompatActivity

/**
 * Base activity for ALL PLA Player screens: applies the user's
 * overall text size (Pengaturan → Ukuran Teks) as the configuration
 * fontScale, so every text on every screen follows the choice.
 */
abstract class PlaBaseActivity : AppCompatActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(TextSizeApplier.wrap(newBase))
    }

    /** Apply the chosen accent color to this screen's red-tinted buttons. */
    protected fun applyAccentToButtons() {
        ThemeApplier.applyToButtons(window.decorView, Store.accentColor(this).colorInt)
    }
}

/** Wraps a context with the persisted fontScale (pure enough to test). */
object TextSizeApplier {
    fun wrap(base: Context): Context {
        val scale = Store.textSize(base).fontScale
        if (scale == 1.0f) return base
        val config = Configuration(base.resources.configuration)
        config.fontScale = scale
        return base.createConfigurationContext(config)
    }
}

/** Accent-color application: re-tints buttons that carry the default red tint. */
object ThemeApplier {
    private const val DEFAULT_RED = 0xFFFF0000.toInt()

    fun applyToButtons(root: View, accent: Int) {
        if (root is Button) {
            val tint = root.backgroundTintList
            if (tint != null && tint.defaultColor == DEFAULT_RED) {
                root.backgroundTintList = ColorStateList.valueOf(accent)
            }
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) applyToButtons(root.getChildAt(i), accent)
        }
    }
}
