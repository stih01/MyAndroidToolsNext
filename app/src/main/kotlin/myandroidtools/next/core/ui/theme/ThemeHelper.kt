package myandroidtools.next.core.ui.theme

import android.content.SharedPreferences
import android.widget.ProgressBar
import androidx.annotation.DrawableRes
import androidx.annotation.StyleRes
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import myandroidtools.next.MatApp
import myandroidtools.next.R

/**
 * Управление цветовым акцентом приложения (Мятный / Синий / Графит) поверх
 * системного светлого/тёмного режима. Значение кэшируется в памяти при старте
 * процесса в [MatApp.onCreate], чтобы Activity.onCreate не читали диск на main-потоке.
 */
object ThemeHelper {
    const val PREF_ACCENT = "accent"
    const val PREF_ACCENT_BLUE = "accent_blue"

    enum class Accent(val key: String) {
        MINT("mint"),
        BLUE("blue"),
        GRAPHITE("graphite");

        companion object {
            fun fromKey(key: String?): Accent = entries.firstOrNull { it.key == key } ?: MINT
        }
    }

    @Volatile
    private var cachedAccent: Accent = Accent.MINT

    fun cacheAccent(prefs: SharedPreferences) {
        cachedAccent = if (prefs.contains(PREF_ACCENT)) {
            Accent.fromKey(prefs.getString(PREF_ACCENT, null))
        } else if (prefs.getBoolean(PREF_ACCENT_BLUE, false)) {
            Accent.BLUE
        } else {
            Accent.MINT
        }
    }

    fun getAccent(): Accent = cachedAccent

    fun setAccent(accent: Accent) {
        if (cachedAccent == accent) return
        cachedAccent = accent
        MatApp.defaultPrefs.edit {
            putString(PREF_ACCENT, accent.key)
            putBoolean(PREF_ACCENT_BLUE, accent == Accent.BLUE)
        }
    }

    @StyleRes
    fun getMainThemeRes(isDark: Boolean): Int {
        return when (cachedAccent) {
            Accent.MINT -> if (isDark) R.style.AppThemeDark else R.style.AppTheme
            Accent.BLUE -> if (isDark) R.style.AppThemeDark_Blue else R.style.AppTheme_Blue
            Accent.GRAPHITE -> if (isDark) R.style.AppThemeDark_Graphite else R.style.AppTheme_Graphite
        }
    }

    @StyleRes
    fun getBaseThemeRes(isDark: Boolean): Int {
        return when (cachedAccent) {
            Accent.MINT -> if (isDark) R.style.AppBaseThemeDark else R.style.AppBaseTheme
            Accent.BLUE -> if (isDark) R.style.AppBaseThemeDark_Blue else R.style.AppBaseTheme_Blue
            Accent.GRAPHITE -> if (isDark) R.style.AppBaseThemeDark_Graphite else R.style.AppBaseTheme_Graphite
        }
    }

    @StyleRes
    fun getAppInfoThemeRes(isDark: Boolean): Int {
        return when (cachedAccent) {
            Accent.MINT -> if (isDark) R.style.AppThemeDark_AppInfoTheme else R.style.AppTheme_AppInfoTheme
            Accent.BLUE -> if (isDark) R.style.AppThemeDark_Blue_AppInfoTheme else R.style.AppTheme_Blue_AppInfoTheme
            Accent.GRAPHITE -> if (isDark) R.style.AppThemeDark_Graphite_AppInfoTheme else R.style.AppTheme_Graphite_AppInfoTheme
        }
    }

    @DrawableRes
    fun getAppLogoRes(isDark: Boolean): Int {
        return when (cachedAccent) {
            Accent.MINT -> if (isDark) R.mipmap.ic_launcher_dark else R.mipmap.ic_launcher
            Accent.BLUE -> if (isDark) R.drawable.ic_logo_blue_dark else R.drawable.ic_logo_blue
            Accent.GRAPHITE -> if (isDark) R.drawable.ic_logo_graphite_dark else R.drawable.ic_logo_graphite
        }
    }

    @DrawableRes
    fun getProgressDrawableRes(isDark: Boolean): Int {
        return when (cachedAccent) {
            Accent.MINT -> if (isDark) R.drawable.progress_dark else R.drawable.progress
            Accent.BLUE -> if (isDark) R.drawable.progress_blue_dark else R.drawable.progress_blue
            Accent.GRAPHITE -> if (isDark) R.drawable.progress_graphite_dark else R.drawable.progress_graphite
        }
    }

    fun applyProgressDrawable(progressBar: ProgressBar?, isDark: Boolean) {
        val bar = progressBar ?: return
        bar.indeterminateDrawable = ContextCompat.getDrawable(
            bar.context,
            getProgressDrawableRes(isDark)
        )
    }

    @DrawableRes
    fun getSwitchThumbRes(isDark: Boolean, showManifestDisabledMark: Boolean): Int {
        return if (showManifestDisabledMark) {
            if (isDark) R.drawable.switch_thumb_manifest_disabled_dark
            else R.drawable.switch_thumb_manifest_disabled_light
        } else {
            if (isDark) R.drawable.switch_thumb_dark else R.drawable.switch_thumb_light
        }
    }

    /** Устанавливает бегунок [SwitchCompat] с учётом темы и необходимости пометки `enabled="false"`. */
    fun applySwitchThumb(
        switchView: SwitchCompat?,
        isDark: Boolean,
        showManifestDisabledMark: Boolean
    ) {
        val view = switchView ?: return
        view.thumbDrawable = ContextCompat.getDrawable(
            view.context,
            getSwitchThumbRes(isDark, showManifestDisabledMark)
        )
    }
}
