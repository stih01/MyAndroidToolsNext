package myandroidtools.next.debug

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.ThemeHelper
import myandroidtools.next.core.ui.theme.ThemeHelper.Accent
import kotlin.math.roundToInt

/**
 * Хранилище и расчёт производных цветов для debug-палитры подбора цветов на лету.
 * Правки сохраняются отдельно для каждой пары (акцент, isDark).
 */
object DebugPaletteStore {

    private const val PREFS_NAME = "debug_palette_overrides"

    enum class Token(val key: String, val label: String) {
        HEADER("header", "Шапка"),
        ACCENT("accent", "Акцент"),
        BG("bg", "Фон"),
        SURFACE("surface", "Карточки"),
        SEG_SURFACE("seg_surface", "Чипы"),
        BORDER("border", "Рамки"),
        TEXT("text", "Текст"),
        SUBTEXT("subtext", "Втор."),
        TINT_BG("tint_bg", "Заливка кн."),
        TINT_TEXT("tint_text", "Кн. тинт"),
        ON_ACCENT("on_accent", "На акценте"),
        LOGO_BG("logo_bg", "Лого")
    }

    data class SlotKey(val accent: Accent, val isDark: Boolean) {
        val prefix: String
            get() = "${accent.key}_${if (isDark) "dark" else "light"}"

        fun displayName(): String {
            val accentName = when (accent) {
                Accent.MINT -> "Мятный"
                Accent.BLUE -> "Синий"
            }
            val modeName = if (isDark) "Тёмная" else "Светлая"
            return "$accentName · $modeName"
        }
    }

    data class ResolvedPalette(
        val header: Int,
        val accent: Int,
        val bg: Int,
        val surface: Int,
        val segSurface: Int,
        val border: Int,
        val text: Int,
        val subtext: Int,
        val logoBg: Int,
        // Производные / отдельно настраиваемые цвета кнопок
        val accentDark: Int,
        val tintBg: Int,
        val tintBorder: Int,
        val tintText: Int,
        val onAccent: Int,
        val headerText: Int,
        val headerSubtext: Int,
        val headerTabIndicator: Int,
        val divider: Int,
        val pillIdleBg: Int,
        val switchTrackOn: Int
    ) {
        fun baseValue(token: Token): Int = when (token) {
            Token.HEADER -> header
            Token.ACCENT -> accent
            Token.BG -> bg
            Token.SURFACE -> surface
            Token.SEG_SURFACE -> segSurface
            Token.BORDER -> border
            Token.TEXT -> text
            Token.SUBTEXT -> subtext
            Token.TINT_BG -> tintBg
            Token.TINT_TEXT -> tintText
            Token.ON_ACCENT -> onAccent
            Token.LOGO_BG -> logoBg
        }
    }

    private lateinit var prefs: SharedPreferences

    // Состояние UI-оверлея в памяти, чтобы переживать recreate() и переключение экранов.
    var isPanelOpen: Boolean = false
    var selectedToken: Token = Token.HEADER
    var fabOnRight: Boolean = true
    var fabYFraction: Float = 0.72f

    // Кэш префов в памяти, чтобы не читать диск во время перетаскивания.
    private val overridesCache = mutableMapOf<String, Int>()

    fun init(app: Application) {
        prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        overridesCache.clear()
        for ((k, v) in prefs.all) {
            if (v is Int) {
                overridesCache[k] = v
            }
        }
    }

    private fun prefKey(slot: SlotKey, token: Token): String = "${slot.prefix}_${token.key}"

    fun hasAnyOverride(slot: SlotKey): Boolean {
        return Token.entries.any { overridesCache.containsKey(prefKey(slot, it)) }
    }

    fun getOverride(slot: SlotKey, token: Token): Int? {
        return overridesCache[prefKey(slot, token)]
    }

    /** Сохраняет цвет в кэше в памяти (мгновенно для live drag). */
    fun setLiveOverride(slot: SlotKey, token: Token, color: Int) {
        overridesCache[prefKey(slot, token)] = color or 0xFF000000.toInt()
    }

    /** Асинхронно сохраняет текущее значение токена в SharedPreferences. */
    fun persistToken(slot: SlotKey, token: Token) {
        val key = prefKey(slot, token)
        val value = overridesCache[key] ?: return
        prefs.edit { putInt(key, value) }
    }

    fun resetSlot(slot: SlotKey) {
        prefs.edit {
            for (token in Token.entries) {
                val key = prefKey(slot, token)
                overridesCache.remove(key)
                remove(key)
            }
        }
    }

    fun getDefaults(context: Context, slot: SlotKey): ResolvedPalette {
        fun c(res: Int): Int = ContextCompat.getColor(context, res)
        val isDark = slot.isDark
        val accent = slot.accent

        val bg = c(if (isDark) R.color.obsidian_dark_bg else R.color.obsidian_light_bg)
        val surface = c(if (isDark) R.color.obsidian_dark_surface else R.color.obsidian_light_surface)
        val segSurface = c(if (isDark) R.color.obsidian_dark_seg_surface else R.color.obsidian_light_seg_surface)
        val border = c(if (isDark) R.color.obsidian_dark_border else R.color.obsidian_light_border)
        val divider = c(if (isDark) R.color.obsidian_dark_divider else R.color.obsidian_light_border)
        val text = c(if (isDark) R.color.obsidian_dark_text else R.color.obsidian_light_text)
        val subtext = c(if (isDark) R.color.obsidian_dark_subtext else R.color.obsidian_light_subtext)

        return when (accent) {
            Accent.MINT -> if (isDark) {
                val header = c(R.color.obsidian_dark_header_grad_start)
                val mainAccent = c(R.color.obsidian_dark_accent)
                ResolvedPalette(
                    header = header,
                    accent = mainAccent,
                    bg = bg,
                    surface = surface,
                    segSurface = segSurface,
                    border = border,
                    text = text,
                    subtext = subtext,
                    logoBg = header,
                    accentDark = c(R.color.obsidian_dark_accent_dark),
                    tintBg = c(R.color.obsidian_dark_tint_bg),
                    tintBorder = c(R.color.obsidian_dark_tint_border),
                    tintText = c(R.color.obsidian_dark_tint_text),
                    onAccent = c(R.color.obsidian_dark_on_accent),
                    headerText = c(R.color.obsidian_header_text),
                    headerSubtext = c(R.color.obsidian_mint_header_subtext),
                    headerTabIndicator = c(R.color.obsidian_mint_header_tab_indicator),
                    divider = divider,
                    pillIdleBg = border,
                    switchTrackOn = c(R.color.obsidian_dark_switch_track_on)
                )
            } else {
                val header = c(R.color.obsidian_light_header_grad_start)
                val mainAccent = c(R.color.obsidian_light_accent)
                ResolvedPalette(
                    header = header,
                    accent = mainAccent,
                    bg = bg,
                    surface = surface,
                    segSurface = segSurface,
                    border = border,
                    text = text,
                    subtext = subtext,
                    logoBg = header,
                    accentDark = c(R.color.obsidian_light_accent_dark),
                    tintBg = c(R.color.obsidian_light_tint_bg),
                    tintBorder = c(R.color.obsidian_light_tint_border),
                    tintText = c(R.color.obsidian_light_tint_text),
                    onAccent = Color.WHITE,
                    headerText = c(R.color.obsidian_header_text),
                    headerSubtext = c(R.color.obsidian_mint_header_subtext),
                    headerTabIndicator = c(R.color.obsidian_mint_header_tab_indicator),
                    divider = divider,
                    pillIdleBg = border,
                    switchTrackOn = c(R.color.obsidian_light_switch_track_on)
                )
            }

            Accent.BLUE -> if (isDark) {
                val header = c(R.color.obsidian_blue_dark_header_grad_start)
                val mainAccent = c(R.color.obsidian_blue_dark_accent)
                ResolvedPalette(
                    header = header,
                    accent = mainAccent,
                    bg = bg,
                    surface = surface,
                    segSurface = segSurface,
                    border = border,
                    text = text,
                    subtext = subtext,
                    logoBg = header,
                    accentDark = c(R.color.obsidian_blue_dark_accent_dark),
                    tintBg = c(R.color.obsidian_blue_dark_tint_bg),
                    tintBorder = c(R.color.obsidian_blue_dark_tint_border),
                    tintText = c(R.color.obsidian_blue_dark_tint_text),
                    onAccent = c(R.color.obsidian_blue_dark_on_accent),
                    headerText = c(R.color.obsidian_blue_header_text),
                    headerSubtext = c(R.color.obsidian_blue_header_subtext),
                    headerTabIndicator = c(R.color.obsidian_blue_header_tab_indicator),
                    divider = divider,
                    pillIdleBg = border,
                    switchTrackOn = ColorUtils.setAlphaComponent(mainAccent, 0x66)
                )
            } else {
                val header = c(R.color.obsidian_blue_light_header_grad_start)
                val mainAccent = c(R.color.obsidian_blue_light_accent)
                ResolvedPalette(
                    header = header,
                    accent = mainAccent,
                    bg = bg,
                    surface = surface,
                    segSurface = segSurface,
                    border = border,
                    text = text,
                    subtext = subtext,
                    logoBg = header,
                    accentDark = c(R.color.obsidian_blue_light_accent_dark),
                    tintBg = c(R.color.obsidian_blue_light_tint_bg),
                    tintBorder = c(R.color.obsidian_blue_light_tint_border),
                    tintText = c(R.color.obsidian_blue_light_tint_text),
                    onAccent = Color.WHITE,
                    headerText = c(R.color.obsidian_blue_header_text),
                    headerSubtext = c(R.color.obsidian_blue_header_subtext),
                    headerTabIndicator = c(R.color.obsidian_blue_header_tab_indicator),
                    divider = divider,
                    pillIdleBg = border,
                    switchTrackOn = ColorUtils.setAlphaComponent(mainAccent, 0x66)
                )
            }
        }
    }

    /**
     * Возвращает эффективную палитру с учётом правок пользователя и пересчитанных
     * производных оттенков. Явные правки TINT_BG / TINT_TEXT / ON_ACCENT имеют приоритет.
     */
    fun getEffective(context: Context, slot: SlotKey): ResolvedPalette {
        val def = getDefaults(context, slot)
        val headerOver = getOverride(slot, Token.HEADER)
        val accentOver = getOverride(slot, Token.ACCENT)
        val bgOver = getOverride(slot, Token.BG)
        val surfaceOver = getOverride(slot, Token.SURFACE)
        val segOver = getOverride(slot, Token.SEG_SURFACE)
        val borderOver = getOverride(slot, Token.BORDER)
        val textOver = getOverride(slot, Token.TEXT)
        val subtextOver = getOverride(slot, Token.SUBTEXT)
        val tintBgOver = getOverride(slot, Token.TINT_BG)
        val tintTextOver = getOverride(slot, Token.TINT_TEXT)
        val onAccentOver = getOverride(slot, Token.ON_ACCENT)
        val logoBgOver = getOverride(slot, Token.LOGO_BG)

        val header = headerOver ?: def.header
        val accent = accentOver ?: def.accent
        val bg = bgOver ?: def.bg
        val surface = surfaceOver ?: def.surface
        val segSurface = segOver ?: def.segSurface
        val border = borderOver ?: def.border
        val text = textOver ?: def.text
        val subtext = subtextOver ?: def.subtext
        val logoBg = logoBgOver ?: def.logoBg

        val isDark = slot.isDark
        val accentChanged = accentOver != null || surfaceOver != null || bgOver != null
        val headerChanged = headerOver != null
        val borderChanged = borderOver != null || bgOver != null

        val accentDark = if (accentOver != null) {
            scaleLightness(accent, 0.84f)
        } else def.accentDark

        val tintBg = tintBgOver ?: if (accentChanged) {
            if (isDark) ColorUtils.blendARGB(surface, accent, 0.24f)
            else ColorUtils.blendARGB(Color.WHITE, accent, 0.16f)
        } else def.tintBg

        val tintBorder = if (tintBgOver != null) {
            if (isDark) ColorUtils.blendARGB(tintBg, Color.WHITE, 0.16f)
            else ColorUtils.blendARGB(tintBg, accent, 0.25f)
        } else if (accentChanged) {
            if (isDark) ColorUtils.blendARGB(surface, accent, 0.42f)
            else ColorUtils.blendARGB(Color.WHITE, accent, 0.36f)
        } else def.tintBorder

        val tintText = tintTextOver ?: if (accentOver != null) {
            if (isDark) ColorUtils.blendARGB(accent, Color.WHITE, 0.38f)
            else scaleLightness(accent, 0.78f)
        } else def.tintText

        val onAccent = onAccentOver ?: if (accentOver != null) {
            if (ColorUtils.calculateLuminance(accent) < 0.42) Color.WHITE
            else Color.parseColor("#0F172A")
        } else def.onAccent

        val headerText = if (headerChanged) {
            if (ColorUtils.calculateLuminance(header) < 0.5) Color.WHITE
            else Color.parseColor("#0F172A")
        } else def.headerText

        val headerSubtext = if (headerChanged) {
            ColorUtils.blendARGB(header, headerText, 0.74f)
        } else def.headerSubtext

        val headerTabIndicator = if (headerChanged) {
            if (ColorUtils.calculateLuminance(header) < 0.5) {
                ColorUtils.blendARGB(header, Color.WHITE, 0.65f)
            } else {
                accent
            }
        } else def.headerTabIndicator

        val divider = if (borderChanged) {
            if (isDark) ColorUtils.blendARGB(border, bg, 0.48f)
            else border
        } else def.divider

        val switchTrackOn = if (accentOver != null) {
            ColorUtils.setAlphaComponent(accent, 0x66)
        } else def.switchTrackOn

        return ResolvedPalette(
            header = header,
            accent = accent,
            bg = bg,
            surface = surface,
            segSurface = segSurface,
            border = border,
            text = text,
            subtext = subtext,
            logoBg = logoBg,
            accentDark = accentDark,
            tintBg = tintBg,
            tintBorder = tintBorder,
            tintText = tintText,
            onAccent = onAccent,
            headerText = headerText,
            headerSubtext = headerSubtext,
            headerTabIndicator = headerTabIndicator,
            divider = divider,
            pillIdleBg = border,
            switchTrackOn = switchTrackOn
        )
    }

    private fun scaleLightness(color: Int, factor: Float): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[2] = (hsl[2] * factor).coerceIn(0f, 1f)
        return ColorUtils.HSLToColor(hsl) or 0xFF000000.toInt()
    }

    fun toHex(color: Int): String = String.format("#%06X", color and 0xFFFFFF)

    fun parseHex(raw: String): Int? {
        val clean = raw.trim().removePrefix("#")
        if (clean.length != 6) return null
        return try {
            Color.parseColor("#$clean") or 0xFF000000.toInt()
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun formatHexReport(context: Context, slot: SlotKey): String {
        val p = getEffective(context, slot)
        return buildString {
            appendLine("Тема: ${slot.displayName()}")
            appendLine("header: ${toHex(p.header)}")
            appendLine("accent: ${toHex(p.accent)}")
            appendLine("bg: ${toHex(p.bg)}")
            appendLine("surface: ${toHex(p.surface)}")
            appendLine("seg_surface: ${toHex(p.segSurface)}")
            appendLine("border: ${toHex(p.border)}")
            appendLine("text: ${toHex(p.text)}")
            appendLine("subtext: ${toHex(p.subtext)}")
            appendLine("tint_bg: ${toHex(p.tintBg)}")
            appendLine("tint_text: ${toHex(p.tintText)}")
            appendLine("on_accent: ${toHex(p.onAccent)}")
            appendLine("logo_bg: ${toHex(p.logoBg)}")
            appendLine("--- derived ---")
            appendLine("accent_dark: ${toHex(p.accentDark)}")
            appendLine("tint_border: ${toHex(p.tintBorder)}")
            appendLine("header_text: ${toHex(p.headerText)}")
            appendLine("header_subtext: ${toHex(p.headerSubtext)}")
            appendLine("header_tab_indicator: ${toHex(p.headerTabIndicator)}")
            appendLine("divider: ${toHex(p.divider)}")
        }.trimEnd()
    }

    fun hslToColor(h: Float, s: Float, l: Float): Int {
        return ColorUtils.HSLToColor(
            floatArrayOf(
                h.coerceIn(0f, 360f),
                s.coerceIn(0f, 1f),
                l.coerceIn(0f, 1f)
            )
        ) or 0xFF000000.toInt()
    }

    fun colorToHsl(color: Int, out: FloatArray) {
        ColorUtils.colorToHSL(color, out)
        out[0] = out[0].coerceIn(0f, 360f)
        out[1] = out[1].coerceIn(0f, 1f)
        out[2] = out[2].coerceIn(0f, 1f)
    }

    fun percent(v: Float): Int = (v * 100f).roundToInt().coerceIn(0, 100)

    fun currentSlot(isDark: Boolean): SlotKey = SlotKey(ThemeHelper.getAccent(), isDark)
}
