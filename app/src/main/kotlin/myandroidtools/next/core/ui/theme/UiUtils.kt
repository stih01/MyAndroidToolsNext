package myandroidtools.next.core.ui.theme

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.widget.Toast
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import myandroidtools.next.R
import kotlin.math.max

/**
 * Базовые UI-утилиты: определение ночной темы, переходы между Activity, insets системных панелей и чтение цветов из темы.
 */
object UiUtils {
    /** true, если в системе сейчас включён ночной режим. */
    @JvmStatic
    fun isSystemNightMode(context: Context): Boolean {
        return (context.resources.configuration.uiMode
                and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    /** Синхронизирует цвет иконок статус-бара (по яркости шапки) и панели навигации со светлой/тёмной темой. */
    @JvmStatic
    fun syncSystemBarAppearance(activity: Activity, isDark: Boolean) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        val headerStart = getColorFromAttr(activity, R.attr.matHeaderGradStartColor)
        controller.isAppearanceLightStatusBars = ColorUtils.calculateLuminance(headerStart) > 0.5
        controller.isAppearanceLightNavigationBars = !isDark
    }

    /**
     * Применяет отступы системных панелей в режиме edge-to-edge (Android 15+ / targetSdk 35+):
     * - [statusBarSpacer] растягивается до высоты статус-бара (чтобы фон шапки не заезжал под часы);
     * - [headerContainer] получает боковые отступы выреза/навигации;
     * - [contentContainer] получает боковые и нижний отступы (учитывая IME при [handleIme]).
     */
    @JvmStatic
    fun applySystemBarInsets(
        activity: Activity,
        isDark: Boolean,
        rootView: View,
        statusBarSpacer: View?,
        headerContainer: View?,
        contentContainer: View?,
        handleIme: Boolean = false
    ) {
        syncSystemBarAppearance(activity, isDark)
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val imeBottom = if (handleIme) {
                insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            } else {
                0
            }
            val bottom = max(bars.bottom, imeBottom)

            if (statusBarSpacer != null) {
                val lp = statusBarSpacer.layoutParams
                if (lp != null && lp.height != bars.top) {
                    lp.height = bars.top
                    statusBarSpacer.layoutParams = lp
                }
            }
            headerContainer?.setPadding(bars.left, 0, bars.right, 0)
            contentContainer?.setPadding(bars.left, 0, bars.right, bottom)
            insets
        }
        ViewCompat.requestApplyInsets(rootView)
    }

    /**
     * Совместимая замена deprecated Activity.overridePendingTransition().
     * На API 34+ используется новый метод overrideActivityTransition(OPEN),
     * на более старых — прежний overridePendingTransition().
     */
    @JvmStatic
    fun overrideActivityTransition(activity: Activity, enterAnim: Int, exitAnim: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_OPEN, enterAnim, exitAnim
            )
        } else {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(enterAnim, exitAnim)
        }
    }

    /** Извлекает цвет темы по атрибуту `?attr/...` с запасным значением по умолчанию. */
    @JvmStatic
    @ColorInt
    fun getColorFromAttr(context: Context, @AttrRes attr: Int): Int {
        val value = TypedValue()
        if (context.theme.resolveAttribute(attr, value, true)) {
            if (value.resourceId != 0) {
                return ContextCompat.getColor(context, value.resourceId)
            }
            if (value.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) {
                return value.data
            }
        }
        return ContextCompat.getColor(context, R.color.obsidian_light_subtext)
    }

    /** Копирует текст в системный буфер обмена и при необходимости показывает toast. */
    @JvmStatic
    fun copyToClipboard(
        context: Context,
        text: CharSequence,
        label: CharSequence? = null,
        @StringRes toastRes: Int? = R.string.copy_toast
    ) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        if (toastRes != null) {
            Toast.makeText(context, toastRes, Toast.LENGTH_SHORT).show()
        }
    }
}
