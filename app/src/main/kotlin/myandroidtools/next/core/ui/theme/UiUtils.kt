package myandroidtools.next.core.ui.theme

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import androidx.fragment.app.Fragment
import androidx.viewpager.widget.ViewPager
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
     * - [contentContainer] получает нижний отступ (учитывая IME при [handleIme]) и, если задан
     *   [applyHorizontalPaddingToContent], боковые отступы выреза/навигации.
     */
    @JvmStatic
    fun applySystemBarInsets(
        activity: Activity,
        isDark: Boolean,
        rootView: View,
        statusBarSpacer: View?,
        headerContainer: View?,
        contentContainer: View?,
        handleIme: Boolean = false,
        applyHorizontalPaddingToContent: Boolean = true
    ) {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        syncSystemBarAppearance(activity, isDark)
        val headerPad = headerContainer?.let { PaddingSnapshot.capture(it) }
        val contentPad = contentContainer?.let { PaddingSnapshot.capture(it) }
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
            if (headerContainer != null && headerPad != null) {
                headerContainer.setPadding(
                    headerPad.left + bars.left,
                    headerPad.top,
                    headerPad.right + bars.right,
                    headerPad.bottom
                )
            }
            if (contentContainer != null && contentPad != null) {
                val hLeft = if (applyHorizontalPaddingToContent) bars.left else 0
                val hRight = if (applyHorizontalPaddingToContent) bars.right else 0
                contentContainer.setPadding(
                    contentPad.left + hLeft,
                    contentPad.top,
                    contentPad.right + hRight,
                    contentPad.bottom + bottom
                )
            }
            insets
        }
        requestApplyInsetsWhenAttached(rootView)
    }

    /**
     * Разделяет горизонтальные insets (вырез камеры / боковая панель навигации в landscape) внутри
     * фрагмента: цветная шапка ([component_header_container] или сам [toolbar]) сохраняет фоновую
     * заливку во всю ширину экрана и получает внутренние боковые отступы, а содержимое под ней —
     * собственные боковые отступы с сохранением исходного XML-padding.
     */
    @JvmStatic
    fun applyFragmentEdgeToEdgeInsets(rootView: View, toolbar: View?) {
        val componentHeader = rootView.findViewById<View?>(R.id.component_header_container)
        val headerTarget = componentHeader ?: toolbar
        val headerRow: View? = when {
            componentHeader != null && componentHeader.parent === rootView -> componentHeader
            toolbar != null -> findDirectChild(rootView, toolbar)
            else -> null
        }

        val targets = ArrayList<InsetTarget>()
        if (headerTarget != null) {
            targets.add(InsetTarget.padding(headerTarget))
        }
        if (rootView is ViewGroup) {
            for (i in 0 until rootView.childCount) {
                val child = rootView.getChildAt(i)
                if (child === headerRow || child === headerTarget || child.id == R.id.header_divider) {
                    continue
                }
                if (child is ViewPager) {
                    val lp = child.layoutParams as? ViewGroup.MarginLayoutParams
                    if (lp != null) {
                        targets.add(InsetTarget.margin(child, lp))
                    } else {
                        targets.add(InsetTarget.padding(child))
                    }
                } else {
                    targets.add(InsetTarget.padding(child))
                }
            }
        }
        if (targets.isEmpty()) return

        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            for (target in targets) {
                target.apply(bars.left, bars.right)
            }
            insets
        }
        requestApplyInsetsWhenAttached(rootView)
    }

    @JvmStatic
    fun requestApplyInsetsWhenAttached(view: View) {
        view.doOnAttach { ViewCompat.requestApplyInsets(it) }
    }

    private fun findDirectChild(root: View, descendant: View): View? {
        var current: View? = descendant
        while (current != null && current.parent !== root) {
            current = current.parent as? View
        }
        return current
    }

    private class InsetTarget private constructor(
        private val view: View,
        private val init: PaddingSnapshot,
        private val useMargin: Boolean
    ) {
        fun apply(insetLeft: Int, insetRight: Int) {
            if (useMargin) {
                val lp = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
                val newLeft = init.left + insetLeft
                val newRight = init.right + insetRight
                if (lp.leftMargin != newLeft || lp.rightMargin != newRight) {
                    lp.leftMargin = newLeft
                    lp.rightMargin = newRight
                    view.layoutParams = lp
                }
            } else {
                view.setPadding(
                    init.left + insetLeft,
                    init.top,
                    init.right + insetRight,
                    init.bottom
                )
            }
        }

        companion object {
            fun padding(v: View) = InsetTarget(v, PaddingSnapshot.capture(v), useMargin = false)
            fun margin(v: View, lp: ViewGroup.MarginLayoutParams) = InsetTarget(
                v,
                PaddingSnapshot(lp.leftMargin, lp.topMargin, lp.rightMargin, lp.bottomMargin),
                useMargin = true
            )
        }
    }

    private data class PaddingSnapshot(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) {
        companion object {
            fun capture(v: View) = PaddingSnapshot(
                v.paddingLeft,
                v.paddingTop,
                v.paddingRight,
                v.paddingBottom
            )
        }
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

    private val mainHandler = Handler(Looper.getMainLooper())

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
            showToast(context, toastRes, Toast.LENGTH_SHORT)
        }
    }

    /**
     * Безопасно показывает Toast по строковому ресурсу на главном потоке.
     * Использует [Context.getApplicationContext]; при null-контексте ничего не делает.
     */
    @JvmStatic
    @JvmOverloads
    fun showToast(
        context: Context?,
        @StringRes resId: Int,
        duration: Int = Toast.LENGTH_SHORT
    ) {
        val appContext = context?.applicationContext ?: return
        showToastOnMain(appContext, appContext.getString(resId), duration)
    }

    /**
     * Безопасно показывает текстовый Toast на главном потоке.
     * При null-контексте или пустом сообщении ничего не делает.
     */
    @JvmStatic
    @JvmOverloads
    fun showToast(
        context: Context?,
        message: CharSequence?,
        duration: Int = Toast.LENGTH_SHORT
    ) {
        if (message.isNullOrEmpty()) return
        val appContext = context?.applicationContext ?: return
        showToastOnMain(appContext, message, duration)
    }

    private fun showToastOnMain(appContext: Context, message: CharSequence, duration: Int) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Toast.makeText(appContext, message, duration).show()
        } else {
            mainHandler.post {
                Toast.makeText(appContext, message, duration).show()
            }
        }
    }
}

/**
 * Показывает Toast из фрагмента только пока он прикреплён (`isAdded && context != null`),
 * защищая от [IllegalStateException] при завершении фоновых задач после ухода с экрана.
 */
fun Fragment.showToast(@StringRes resId: Int, duration: Int = Toast.LENGTH_SHORT) {
    val ctx = context?.takeIf { isAdded } ?: return
    UiUtils.showToast(ctx, resId, duration)
}

/**
 * Показывает текстовый Toast из фрагмента только пока он прикреплён (`isAdded && context != null`).
 */
fun Fragment.showToast(message: CharSequence?, duration: Int = Toast.LENGTH_SHORT) {
    val ctx = context?.takeIf { isAdded } ?: return
    UiUtils.showToast(ctx, message, duration)
}
