package myandroidtools.next.core.ui.theme

import android.content.SharedPreferences
import android.widget.ProgressBar
import androidx.annotation.DrawableRes
import androidx.annotation.StyleRes
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import myandroidtools.next.MatApp
import myandroidtools.next.R

/**
 * Управление цветовым акцентом приложения (Мятный / Синий) поверх
 * системного светлого/тёмного режима. Значение кэшируется в памяти при старте
 * процесса в [MatApp.onCreate], чтобы Activity.onCreate не читали диск на main-потоке.
 */
object ThemeHelper {
    const val PREF_ACCENT_BLUE = "accent_blue"

    @Volatile
    private var cachedBlueAccent: Boolean = false

    fun cacheAccent(prefs: SharedPreferences) {
        cachedBlueAccent = prefs.getBoolean(PREF_ACCENT_BLUE, false)
    }

    fun isBlueAccent(): Boolean = cachedBlueAccent

    fun setBlueAccent(blue: Boolean) {
        if (cachedBlueAccent == blue) return
        cachedBlueAccent = blue
        MatApp.defaultPrefs.edit { putBoolean(PREF_ACCENT_BLUE, blue) }
    }

    @StyleRes
    fun getMainThemeRes(isDark: Boolean): Int {
        return when {
            isDark && cachedBlueAccent -> R.style.AppThemeDark_Blue
            isDark -> R.style.AppThemeDark
            cachedBlueAccent -> R.style.AppTheme_Blue
            else -> R.style.AppTheme
        }
    }

    @StyleRes
    fun getBaseThemeRes(isDark: Boolean): Int {
        return when {
            isDark && cachedBlueAccent -> R.style.AppBaseThemeDark_Blue
            isDark -> R.style.AppBaseThemeDark
            cachedBlueAccent -> R.style.AppBaseTheme_Blue
            else -> R.style.AppBaseTheme
        }
    }

    @StyleRes
    fun getAppInfoThemeRes(isDark: Boolean): Int {
        return when {
            isDark && cachedBlueAccent -> R.style.AppThemeDark_Blue_AppInfoTheme
            isDark -> R.style.AppThemeDark_AppInfoTheme
            cachedBlueAccent -> R.style.AppTheme_Blue_AppInfoTheme
            else -> R.style.AppTheme_AppInfoTheme
        }
    }

    @DrawableRes
    fun getAppLogoRes(isDark: Boolean): Int {
        return when {
            isDark && cachedBlueAccent -> R.drawable.ic_logo_blue_dark
            isDark -> R.mipmap.ic_launcher_dark
            cachedBlueAccent -> R.drawable.ic_logo_blue
            else -> R.mipmap.ic_launcher
        }
    }

    @DrawableRes
    fun getProgressDrawableRes(isDark: Boolean): Int {
        return when {
            isDark && cachedBlueAccent -> R.drawable.progress_blue_dark
            isDark -> R.drawable.progress_dark
            cachedBlueAccent -> R.drawable.progress_blue
            else -> R.drawable.progress
        }
    }

    fun applyProgressDrawable(progressBar: ProgressBar?, isDark: Boolean) {
        val bar = progressBar ?: return
        bar.indeterminateDrawable = ContextCompat.getDrawable(
            bar.context,
            getProgressDrawableRes(isDark)
        )
    }
}
