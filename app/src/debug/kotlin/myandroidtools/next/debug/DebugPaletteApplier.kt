package myandroidtools.next.debug

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.appcompat.widget.Toolbar
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.drawerlayout.widget.DrawerLayout
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.SoftTabBar
import myandroidtools.next.core.ui.theme.UiUtils
import myandroidtools.next.debug.DebugPaletteStore.ResolvedPalette
import myandroidtools.next.debug.DebugPaletteStore.SlotKey
import java.util.WeakHashMap

/**
 * Применяет выбранные в [DebugPaletteStore] цвета к живому дереву View.
 * Оригинальные цвета каждого View/Drawable запоминаются один раз в [WeakHashMap],
 * поэтому многократное движение ползунков не «сдвигает» совпадающие оттенки.
 */
object DebugPaletteApplier {

    const val TAG_IGNORE_PALETTE = "debug_palette_ignore"

    private class DrawableSnap(
        val slot: SlotKey,
        val solidColor: Int,
        val inHeader: Boolean
    )

    private class TextSnap(
        val slot: SlotKey,
        val textColor: Int,
        val hintColor: Int,
        val inHeader: Boolean
    )

    private class BgColorSnap(
        val slot: SlotKey,
        val color: Int,
        val isWindowRoot: Boolean
    )

    private class TintSnap(
        val slot: SlotKey,
        val tint: ColorStateList?
    )

    private val drawableSnaps = WeakHashMap<Drawable, DrawableSnap>()
    private val textSnaps = WeakHashMap<TextView, TextSnap>()
    private val bgColorSnaps = WeakHashMap<View, BgColorSnap>()
    private val imageTintSnaps = WeakHashMap<ImageView, TintSnap>()
    private val bgTintSnaps = WeakHashMap<View, TintSnap>()
    private val switchTrackSnaps = WeakHashMap<SwitchCompat, TintSnap>()
    private val compoundTintSnaps = WeakHashMap<CompoundButton, TintSnap>()
    private val logoOriginalDrawables = WeakHashMap<ImageView, Drawable>()

    fun applyToActivity(activity: Activity, forceIfDefault: Boolean = false) {
        val isDark = UiUtils.isSystemNightMode(activity)
        val slot = DebugPaletteStore.currentSlot(isDark)
        if (!forceIfDefault && !DebugPaletteStore.hasAnyOverride(slot)) return

        val defaults = DebugPaletteStore.getDefaults(activity, slot)
        val effective = DebugPaletteStore.getEffective(activity, slot)

        // Системные бары и фон окна
        val window = activity.window
        window.statusBarColor = effective.header
        window.navigationBarColor = effective.bg
        val insets = WindowInsetsControllerCompat(window, window.decorView)
        insets.isAppearanceLightStatusBars = ColorUtils.calculateLuminance(effective.header) > 0.5
        insets.isAppearanceLightNavigationBars = ColorUtils.calculateLuminance(effective.bg) > 0.5

        val root = window.decorView
        val bgDraw = root.background
        if (bgDraw is ColorDrawable) {
            val snap = bgColorSnaps[root]
            if (snap == null || snap.slot != slot) {
                bgColorSnaps[root] = BgColorSnap(slot, bgDraw.color, true)
            }
            bgDraw.mutate()
            bgDraw.color = effective.bg
        } else {
            root.setBackgroundColor(effective.bg)
        }

        val contentRoot = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val onePx = activity.resources.displayMetrics.density.toInt().coerceAtLeast(1)
        walk(
            contentRoot,
            slot,
            defaults,
            effective,
            inHeader = false,
            inDrawerMenu = false,
            oneDpPx = onePx,
            isDark = isDark
        )
    }

    private fun walk(
        view: View,
        slot: SlotKey,
        def: ResolvedPalette,
        eff: ResolvedPalette,
        inHeader: Boolean,
        inDrawerMenu: Boolean,
        oneDpPx: Int,
        isDark: Boolean
    ) {
        if (view.tag == TAG_IGNORE_PALETTE) return

        val id = view.id
        val isDrawerHeader = isDrawerHeaderRoot(view)
        val isHeaderView = if (id == R.id.drawer_channel_row) {
            false
        } else {
            inHeader ||
                view is Toolbar ||
                id == R.id.toolbar ||
                isDrawerHeader ||
                isTabbedHeaderRoot(view)
        }

        val effectiveInHeader = isHeaderView
        val childInDrawerMenu = if (isDrawerHeader || id == R.id.drawer_channel_row) {
            false
        } else {
            inDrawerMenu || id == R.id.navigationView
        }
        val allowStroke = !childInDrawerMenu || id == R.id.drawer_channel_row

        if (view is DrawerLayout) {
            view.setStatusBarBackgroundColor(eff.header)
        }

        // Спец-обработка логотипа в шторке и на экране «О приложении»
        if (view is ImageView && isAppLogoView(view)) {
            applyLogo(view, slot, def, eff, isDark)
            return
        }

        // Фон view
        applyBackground(view, slot, def, eff, effectiveInHeader, oneDpPx, allowStroke = allowStroke)

        // Вспомогательные tint-листы (например, цветные точки в AboutFragment)
        val curBgTint = ViewCompat.getBackgroundTintList(view)
        if (curBgTint != null) {
            val snap = bgTintSnaps[view]
            if (snap == null || snap.slot != slot) {
                bgTintSnaps[view] = TintSnap(slot, curBgTint)
            }
            val orig = bgTintSnaps[view]?.tint?.defaultColor
            if (orig != null) {
                val mapped = mapColor(orig, def, eff, effectiveInHeader)
                if (mapped != orig || curBgTint.defaultColor != mapped) {
                    ViewCompat.setBackgroundTintList(view, ColorStateList.valueOf(mapped))
                }
            }
        }

        // Toolbar: заголовок, подзаголовок, стрелка навигации, иконки меню
        if (view is Toolbar) {
            view.setTitleTextColor(eff.headerText)
            view.setSubtitleTextColor(eff.headerSubtext)
            view.navigationIcon?.let {
                DrawableCompat.setTint(DrawableCompat.wrap(it.mutate()), eff.headerText)
            }
            val menu = view.menu
            for (i in 0 until menu.size()) {
                val item = menu.getItem(i)
                item.icon?.let {
                    DrawableCompat.setTint(DrawableCompat.wrap(it.mutate()), eff.headerText)
                }
            }
        }

        // Индикатор SoftTabBar
        if (view is SoftTabBar) {
            view.setIndicatorColor(eff.headerTabIndicator)
        }

        // Тексты
        if (view is TextView) {
            val snap = textSnaps[view]
            if (snap == null || snap.slot != slot) {
                textSnaps[view] = TextSnap(slot, view.currentTextColor, view.currentHintTextColor, effectiveInHeader)
            }
            val ts = textSnaps[view]!!
            val mappedText = mapTextColor(ts.textColor, def, eff, ts.inHeader)
            if (mappedText != view.currentTextColor) {
                view.setTextColor(mappedText)
            }
            val mappedHint = mapColor(ts.hintColor, def, eff, ts.inHeader)
            if (mappedHint != view.currentHintTextColor) {
                view.setHintTextColor(mappedHint)
            }
        }

        // Иконки (ImageView)
        if (view is ImageView) {
            val curTint = view.imageTintList
            if (curTint != null) {
                val snap = imageTintSnaps[view]
                if (snap == null || snap.slot != slot) {
                    imageTintSnaps[view] = TintSnap(slot, curTint)
                }
                val orig = imageTintSnaps[view]?.tint?.defaultColor
                if (orig != null) {
                    val mapped = mapColor(orig, def, eff, effectiveInHeader)
                    if (mapped != curTint.defaultColor) {
                        view.imageTintList = ColorStateList.valueOf(mapped)
                    }
                }
            }
        }

        // Чекбоксы и SwitchCompat
        if (view is SwitchCompat) {
            view.thumbDrawable?.let {
                applyDrawable(it, slot, def, eff, effectiveInHeader, oneDpPx, allowStroke = true)
            }
            val trackTint = view.trackTintList
            if (trackTint != null) {
                val snap = switchTrackSnaps[view]
                if (snap == null || snap.slot != slot) {
                    switchTrackSnaps[view] = TintSnap(slot, trackTint)
                }
                val origChecked = switchTrackSnaps[view]?.tint?.getColorForState(
                    intArrayOf(android.R.attr.state_checked),
                    trackTint.defaultColor
                )
                if (origChecked != null && isClose(origChecked, def.switchTrackOn)) {
                    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                    val offColor = trackTint.getColorForState(intArrayOf(), Color.GRAY)
                    view.trackTintList = ColorStateList(states, intArrayOf(eff.switchTrackOn, offColor))
                }
            }
        } else if (view is CompoundButton) {
            val bt = view.buttonTintList
            if (bt != null) {
                val snap = compoundTintSnaps[view]
                if (snap == null || snap.slot != slot) {
                    compoundTintSnaps[view] = TintSnap(slot, bt)
                }
                val orig = compoundTintSnaps[view]?.tint?.defaultColor
                if (orig != null && isClose(orig, def.accent)) {
                    view.buttonTintList = ColorStateList.valueOf(eff.accent)
                }
            }
        }

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                walk(
                    view.getChildAt(i),
                    slot,
                    def,
                    eff,
                    effectiveInHeader,
                    childInDrawerMenu,
                    oneDpPx,
                    isDark
                )
            }
        }
    }

    private fun isDrawerHeaderRoot(view: View): Boolean {
        if (view !is ViewGroup || view is DrawerLayout) return false
        return view.background is GradientDrawable &&
            view.findViewById<View?>(R.id.drawer_logo) != null &&
            view.childCount <= 4
    }

    private fun isTabbedHeaderRoot(view: View): Boolean {
        if (view !is ViewGroup || view is DrawerLayout || view is Toolbar) return false
        val bg = view.background as? GradientDrawable ?: return false
        if (bg.color == null) return false
        return view.findViewById<View?>(R.id.toolbar) != null && view.childCount <= 4
    }

    private fun isAppLogoView(view: ImageView): Boolean {
        if (view.id == R.id.drawer_logo) return true
        if (view.id == R.id.icon) {
            val parent = view.parent as? View ?: return false
            return parent.findViewById<View?>(R.id.version) != null &&
                parent.findViewById<View?>(R.id.name) != null
        }
        return false
    }

    private fun applyLogo(
        view: ImageView,
        slot: SlotKey,
        def: ResolvedPalette,
        eff: ResolvedPalette,
        isDark: Boolean
    ) {
        if (!logoOriginalDrawables.containsKey(view)) {
            view.drawable?.let { logoOriginalDrawables[view] = it }
        }
        if (eff.logoBg == def.logoBg) {
            logoOriginalDrawables[view]?.let {
                if (view.drawable !== it) view.setImageDrawable(it)
            }
            return
        }
        val bmp = DebugLogoRecolor.getRecoloredBitmap(view.context, isDark, eff.logoBg)
        if (bmp != null) {
            view.setImageBitmap(bmp)
        }
    }

    private fun applyBackground(
        view: View,
        slot: SlotKey,
        def: ResolvedPalette,
        eff: ResolvedPalette,
        inHeader: Boolean,
        oneDpPx: Int,
        allowStroke: Boolean
    ) {
        val bg = view.background ?: return
        if (bg is ColorDrawable) {
            val snap = bgColorSnaps[view]
            if (snap == null || snap.slot != slot) {
                bgColorSnaps[view] = BgColorSnap(slot, bg.color, false)
            }
            val orig = bgColorSnaps[view]!!.color
            val mapped = mapBackgroundColor(orig, def, eff, inHeader, view)
            if (mapped != bg.color) {
                val mutated = bg.mutate() as ColorDrawable
                mutated.color = mapped
                view.background = mutated
            }
            return
        }
        applyDrawable(bg, slot, def, eff, inHeader, oneDpPx, allowStroke)
    }

    private fun applyDrawable(
        drawable: Drawable,
        slot: SlotKey,
        def: ResolvedPalette,
        eff: ResolvedPalette,
        inHeader: Boolean,
        oneDpPx: Int,
        allowStroke: Boolean
    ) {
        when (drawable) {
            is GradientDrawable -> {
                val colorList = drawable.color ?: return
                val curSolid = colorList.defaultColor
                var snap = drawableSnaps[drawable]
                if (snap == null || snap.slot != slot) {
                    snap = DrawableSnap(slot, curSolid, inHeader)
                    drawableSnaps[drawable] = snap
                }
                val orig = snap.solidColor
                val mappedSolid = mapShapeSolid(orig, def, eff, snap.inHeader)
                if (mappedSolid != curSolid) {
                    drawable.mutate()
                    drawable.setColor(mappedSolid)
                }
                if (allowStroke) {
                    val mappedStroke = mapShapeStroke(orig, def, eff, snap.inHeader)
                    if (mappedStroke != null) {
                        drawable.mutate()
                        drawable.setStroke(oneDpPx, mappedStroke)
                    }
                }
            }

            is StateListDrawable -> {
                val count = drawable.stateCount
                for (i in 0 until count) {
                    drawable.getStateDrawable(i)?.let {
                        applyDrawable(it, slot, def, eff, inHeader, oneDpPx, allowStroke)
                    }
                }
            }

            is LayerDrawable -> {
                for (i in 0 until drawable.numberOfLayers) {
                    // Не трогаем маску ripple-эффекта
                    if (drawable.getId(i) == android.R.id.mask) continue
                    drawable.getDrawable(i)?.let {
                        applyDrawable(it, slot, def, eff, inHeader, oneDpPx, allowStroke)
                    }
                }
            }

            is DrawableWrapper -> {
                drawable.drawable?.let {
                    applyDrawable(it, slot, def, eff, inHeader, oneDpPx, allowStroke)
                }
            }
        }
    }

    private fun mapBackgroundColor(
        orig: Int,
        def: ResolvedPalette,
        eff: ResolvedPalette,
        inHeader: Boolean,
        view: View
    ): Int {
        if (Color.alpha(orig) == 0) return orig
        // Разделители толщиной 1-2px
        if (view.layoutParams != null && (view.layoutParams.height in 1..4 || view.layoutParams.width in 1..4)) {
            if (isClose(orig, def.divider)) return eff.divider
            if (isClose(orig, def.border)) return eff.border
        }
        if (inHeader && isClose(orig, def.header)) return eff.header
        if (isClose(orig, def.header) && view.id == R.id.toolbar) return eff.header
        if (isClose(orig, def.surface) && view.id == R.id.navigationView) return eff.surface
        if (isClose(orig, def.bg)) return eff.bg
        if (isClose(orig, def.surface)) return eff.surface
        if (isClose(orig, def.segSurface)) return eff.segSurface
        if (isClose(orig, def.border)) return eff.border
        if (isClose(orig, def.divider)) return eff.divider
        if (isClose(orig, def.tintBg)) return eff.tintBg
        if (isClose(orig, def.accent)) return eff.accent
        return orig
    }

    private fun mapShapeSolid(
        orig: Int,
        def: ResolvedPalette,
        eff: ResolvedPalette,
        inHeader: Boolean
    ): Int {
        if (Color.alpha(orig) == 0) return orig
        if (inHeader && isClose(orig, def.header)) return eff.header
        return when {
            isClose(orig, def.header) && inHeader -> eff.header
            isClose(orig, def.tintBg) -> eff.tintBg
            isClose(orig, def.accent) -> eff.accent
            isClose(orig, def.accentDark) -> eff.accentDark
            isClose(orig, def.segSurface) -> eff.segSurface
            isClose(orig, def.surface) -> eff.surface
            isClose(orig, def.bg) -> eff.bg
            isClose(orig, def.border) -> eff.border
            isClose(orig, def.divider) -> eff.divider
            isClose(orig, def.header) -> eff.header
            else -> orig
        }
    }

    private fun mapShapeStroke(
        origSolid: Int,
        def: ResolvedPalette,
        eff: ResolvedPalette,
        inHeader: Boolean
    ): Int? {
        if (inHeader) return null
        return when {
            isClose(origSolid, def.tintBg) -> eff.tintBorder
            isClose(origSolid, def.segSurface) -> eff.border
            isClose(origSolid, def.surface) -> eff.border
            else -> null
        }
    }

    private fun mapTextColor(
        orig: Int,
        def: ResolvedPalette,
        eff: ResolvedPalette,
        inHeader: Boolean
    ): Int {
        if (inHeader) {
            if (isClose(orig, def.headerText)) return eff.headerText
            if (isClose(orig, def.headerSubtext)) return eff.headerSubtext
        }
        return mapColor(orig, def, eff, inHeader)
    }

    private fun mapColor(
        orig: Int,
        def: ResolvedPalette,
        eff: ResolvedPalette,
        inHeader: Boolean
    ): Int {
        if (Color.alpha(orig) == 0) return orig
        if (inHeader && isClose(orig, def.headerText)) return eff.headerText
        if (inHeader && isClose(orig, def.headerSubtext)) return eff.headerSubtext
        return when {
            isClose(orig, def.tintText) -> eff.tintText
            isClose(orig, def.accent) -> eff.accent
            isClose(orig, def.accentDark) -> eff.accentDark
            isClose(orig, def.text) -> eff.text
            isClose(orig, def.subtext) -> eff.subtext
            isClose(orig, def.onAccent) -> eff.onAccent
            isClose(orig, def.headerText) && inHeader -> eff.headerText
            isClose(orig, def.headerSubtext) && inHeader -> eff.headerSubtext
            else -> orig
        }
    }

    private fun isClose(a: Int, b: Int): Boolean {
        if (a == b) return true
        val da = kotlin.math.abs(Color.alpha(a) - Color.alpha(b))
        val dr = kotlin.math.abs(Color.red(a) - Color.red(b))
        val dg = kotlin.math.abs(Color.green(a) - Color.green(b))
        val db = kotlin.math.abs(Color.blue(a) - Color.blue(b))
        return da <= 4 && dr <= 3 && dg <= 3 && db <= 3
    }
}
