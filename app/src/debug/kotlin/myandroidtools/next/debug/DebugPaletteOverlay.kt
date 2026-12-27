package myandroidtools.next.debug

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.UiUtils
import myandroidtools.next.debug.DebugPaletteStore.SlotKey
import myandroidtools.next.debug.DebugPaletteStore.Token
import kotlin.math.abs

/**
 * Перетаскиваемая плавающая кнопка палитры и компактная панель HSL/HEX поверх любого экрана.
 * Работает только в debug-сборке.
 */
object DebugPaletteOverlay {

    private const val TAG_ROOT = "debug_palette_overlay_root"

    fun attach(activity: Activity) {
        val decor = activity.window.decorView as? FrameLayout ?: return
        if (decor.findViewWithTag<View>(TAG_ROOT) != null) return

        val controller = OverlayController(activity, decor)
        controller.install()
    }

    private class OverlayController(
        private val activity: Activity,
        private val decor: FrameLayout
    ) {
        private val density = activity.resources.displayMetrics.density
        private val isDark = UiUtils.isSystemNightMode(activity)
        private val slot: SlotKey = DebugPaletteStore.currentSlot(isDark)

        private val rootContainer = FrameLayout(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            clipChildren = false
            clipToPadding = false
        }

        private val fabSize = dp(44)
        private val fabMargin = dp(10)
        private val fab = createFab()
        private var panel: LinearLayout? = null

        private var insetTop = 0
        private var insetBottom = 0

        private var swatchView: View? = null
        private var hexEdit: EditText? = null
        private var hueBar: SeekBar? = null
        private var satBar: SeekBar? = null
        private var lightBar: SeekBar? = null
        private var hueVal: TextView? = null
        private var satVal: TextView? = null
        private var lightVal: TextView? = null
        private var hueTrack: GradientDrawable? = null
        private var satTrack: GradientDrawable? = null
        private var lightTrack: GradientDrawable? = null
        private val chipDots = mutableMapOf<Token, View>()
        private val chipViews = mutableMapOf<Token, LinearLayout>()

        private var isUpdatingControls = false
        private val hsl = FloatArray(3)
        private var dirtySinceTouchStart = false

        fun install() {
            // Защита от перекрашивания панели Applier'ом
            rootContainer.tag = DebugPaletteApplier.TAG_IGNORE_PALETTE
            val holder = FrameLayout(activity).apply {
                tag = TAG_ROOT
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            // Внешний контейнер несёт TAG_IGNORE_PALETTE (пропускается walk()),
            // а внутренний несёт TAG_ROOT (защита от повторной вставки).
            rootContainer.addView(holder)
            holder.addView(fab)
            decor.addView(rootContainer)

            ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
                insetTop = bars.top
                insetBottom = bars.bottom
                positionFab()
                updatePanelBottomMargin()
                insets
            }
            ViewCompat.requestApplyInsets(rootContainer)

            rootContainer.post {
                positionFab()
                if (DebugPaletteStore.isPanelOpen) {
                    showPanel(holder)
                }
            }
        }

        private fun createFab(): ImageView {
            val view = ImageView(activity).apply {
                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xCC1E2227.toInt())
                    setStroke(dp(1.2f), 0x80FFFFFF.toInt())
                }
                background = bg
                setImageResource(R.drawable.ic_debug_palette)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                val pad = dp(10)
                setPadding(pad, pad, pad, pad)
                elevation = dp(14).toFloat()
                layoutParams = FrameLayout.LayoutParams(fabSize, fabSize)
            }

            val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop
            var downRawX = 0f
            var downRawY = 0f
            var startX = 0f
            var startY = 0f
            var dragging = false

            @SuppressLint("ClickableViewAccessibility")
            view.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startX = v.x
                        startY = v.y
                        dragging = false
                        true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            dragging = true
                        }
                        if (dragging) {
                            val maxX = (rootContainer.width - fabSize - fabMargin).toFloat().coerceAtLeast(fabMargin.toFloat())
                            val minY = (insetTop + fabMargin).toFloat()
                            val maxY = (rootContainer.height - insetBottom - fabSize - fabMargin).toFloat().coerceAtLeast(minY)
                            v.x = (startX + dx).coerceIn(fabMargin.toFloat(), maxX)
                            v.y = (startY + dy).coerceIn(minY, maxY)
                        }
                        true
                    }

                    MotionEvent.ACTION_UP -> {
                        if (!dragging) {
                            togglePanel()
                        } else {
                            val centerX = v.x + fabSize / 2f
                            val onRight = centerX >= rootContainer.width / 2f
                            DebugPaletteStore.fabOnRight = onRight
                            val usableH = (rootContainer.height - insetTop - insetBottom - fabSize).coerceAtLeast(1)
                            DebugPaletteStore.fabYFraction = ((v.y - insetTop) / usableH).coerceIn(0f, 1f)
                            val targetX = if (onRight) {
                                (rootContainer.width - fabSize - fabMargin).toFloat()
                            } else {
                                fabMargin.toFloat()
                            }
                            v.animate().x(targetX).setDuration(150).start()
                        }
                        true
                    }

                    else -> false
                }
            }
            return view
        }

        private fun positionFab() {
            if (rootContainer.width == 0 || rootContainer.height == 0) return
            val x = if (DebugPaletteStore.fabOnRight) {
                (rootContainer.width - fabSize - fabMargin).toFloat()
            } else {
                fabMargin.toFloat()
            }
            val minY = (insetTop + fabMargin).toFloat()
            val maxY = (rootContainer.height - insetBottom - fabSize - fabMargin).toFloat().coerceAtLeast(minY)
            val usableH = (maxY - minY).coerceAtLeast(0f)
            fab.x = x
            fab.y = minY + usableH * DebugPaletteStore.fabYFraction.coerceIn(0f, 1f)
        }

        private fun togglePanel() {
            val holder = rootContainer.getChildAt(0) as? FrameLayout ?: return
            if (panel == null) {
                DebugPaletteStore.isPanelOpen = true
                showPanel(holder)
            } else {
                hidePanel(holder)
            }
        }

        private fun hidePanel(holder: FrameLayout) {
            DebugPaletteStore.isPanelOpen = false
            panel?.let { holder.removeView(it) }
            panel = null
            chipDots.clear()
            chipViews.clear()
            fab.visibility = View.VISIBLE
        }

        private fun showPanel(holder: FrameLayout) {
            if (panel != null) return
            fab.visibility = View.GONE

            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(0xF01C1F24.toInt())
                    setStroke(dp(1f), 0x38FFFFFF.toInt())
                }
                elevation = dp(16).toFloat()
                setPadding(dp(12), dp(10), dp(12), dp(10))
                isClickable = true
                isFocusable = true
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM
                ).apply {
                    leftMargin = dp(8)
                    rightMargin = dp(8)
                    bottomMargin = insetBottom + dp(8)
                }
            }

            // 1. Заголовок + кнопки Копировать / Сброс / Закрыть
            val topRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val title = TextView(activity).apply {
                text = slot.displayName()
                setTextColor(0xFFF1F5F9.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val copyBtn = makeActionChip("Копировать", 0xFF2B3440.toInt(), 0xFFE2E8F0.toInt()) {
                val report = DebugPaletteStore.formatHexReport(activity, slot)
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("MAT Palette", report))
                Toast.makeText(activity, "HEX скопирован", Toast.LENGTH_SHORT).show()
            }
            val resetBtn = makeActionChip("Сброс", 0xFF3A2429.toInt(), 0xFFFDA4AF.toInt()) {
                DebugPaletteStore.resetSlot(slot)
                activity.recreate()
            }
            val closeBtn = makeActionChip("✕", 0xFF2B3440.toInt(), 0xFFCBD5E1.toInt()) {
                hidePanel(holder)
            }
            topRow.addView(title)
            topRow.addView(copyBtn, marginStartLp(6))
            topRow.addView(resetBtn, marginStartLp(6))
            topRow.addView(closeBtn, marginStartLp(6))
            card.addView(topRow)

            // 2. Полоса токенов
            val chipScroll = HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            val chipRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val eff = DebugPaletteStore.getEffective(activity, slot)
            for (token in Token.entries) {
                val chip = createTokenChip(token, eff.baseValue(token))
                chipViews[token] = chip
                chipRow.addView(chip, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(6) })
            }
            chipScroll.addView(chipRow)
            card.addView(chipScroll)

            // 3. Образец цвета + HEX-поле
            val hexRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            val swatch = View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            }
            swatchView = swatch

            val edit = EditText(activity).apply {
                setTextColor(Color.WHITE)
                setHintTextColor(0x88FFFFFF.toInt())
                hint = "#RRGGBB"
                typeface = Typeface.MONOSPACE
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                isSingleLine = true
                inputType = InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = EditorInfo.IME_ACTION_DONE
                filters = arrayOf(InputFilter.LengthFilter(7))
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(0xFF111418.toInt())
                    setStroke(dp(1f), 0x33FFFFFF.toInt())
                }
                setPadding(dp(10), dp(4), dp(10), dp(4))
                layoutParams = LinearLayout.LayoutParams(dp(112), dp(32)).apply {
                    leftMargin = dp(8)
                }
            }
            hexEdit = edit

            val applyHexBtn = makeActionChip("OK", 0xFF2B3440.toInt(), 0xFFFFFFFF.toInt()) {
                val parsed = DebugPaletteStore.parseHex(edit.text.toString())
                if (parsed != null) {
                    val t = DebugPaletteStore.selectedToken
                    DebugPaletteStore.setLiveOverride(slot, t, parsed)
                    DebugPaletteStore.persistToken(slot, t)
                    activity.recreate()
                } else {
                    Toast.makeText(activity, "Формат #RRGGBB", Toast.LENGTH_SHORT).show()
                }
            }

            hexRow.addView(swatch)
            hexRow.addView(edit)
            hexRow.addView(applyHexBtn, marginStartLp(6))
            card.addView(hexRow)

            // 4. Ползунки HSL
            val (hRow, hSeek, hTxt) = createSliderRow("Тон", 360)
            val (sRow, sSeek, sTxt) = createSliderRow("Нас.", 100)
            val (lRow, lSeek, lTxt) = createSliderRow("Ярк.", 100)
            hueBar = hSeek; satBar = sSeek; lightBar = lSeek
            hueVal = hTxt; satVal = sTxt; lightVal = lTxt
            hueTrack = initSliderTrack(
                hSeek,
                intArrayOf(
                    Color.RED, Color.YELLOW, Color.GREEN,
                    Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED
                )
            )
            satTrack = initSliderTrack(sSeek, intArrayOf(Color.GRAY, Color.CYAN))
            lightTrack = initSliderTrack(lSeek, intArrayOf(Color.BLACK, Color.GRAY, Color.WHITE))
            card.addView(hRow)
            card.addView(sRow)
            card.addView(lRow)

            panel = card
            holder.addView(card)

            // Слушатели HEX и ползунков
            edit.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (isUpdatingControls) return
                    val parsed = DebugPaletteStore.parseHex(s?.toString().orEmpty()) ?: return
                    val t = DebugPaletteStore.selectedToken
                    DebugPaletteStore.setLiveOverride(slot, t, parsed)
                    DebugPaletteStore.persistToken(slot, t)
                    DebugPaletteStore.colorToHsl(parsed, hsl)
                    syncControlsFromHsl(updateHex = false)
                    DebugPaletteApplier.applyToActivity(activity, forceIfDefault = true)
                }
            })
            edit.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    val parsed = DebugPaletteStore.parseHex(edit.text.toString())
                    if (parsed != null) {
                        val t = DebugPaletteStore.selectedToken
                        DebugPaletteStore.setLiveOverride(slot, t, parsed)
                        DebugPaletteStore.persistToken(slot, t)
                        activity.recreate()
                    }
                    true
                } else false
            }

            val seekListener = object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser || isUpdatingControls) return
                    dirtySinceTouchStart = true
                    when (seekBar) {
                        hueBar -> hsl[0] = progress.toFloat()
                        satBar -> hsl[1] = progress / 100f
                        lightBar -> hsl[2] = progress / 100f
                    }
                    val newColor = DebugPaletteStore.hslToColor(hsl[0], hsl[1], hsl[2])
                    val token = DebugPaletteStore.selectedToken
                    DebugPaletteStore.setLiveOverride(slot, token, newColor)
                    syncControlsFromHsl(updateHex = true)
                    DebugPaletteApplier.applyToActivity(activity, forceIfDefault = true)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    dirtySinceTouchStart = false
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    if (!dirtySinceTouchStart) return
                    dirtySinceTouchStart = false
                    val token = DebugPaletteStore.selectedToken
                    DebugPaletteStore.persistToken(slot, token)
                    activity.recreate()
                }
            }
            hSeek.setOnSeekBarChangeListener(seekListener)
            sSeek.setOnSeekBarChangeListener(seekListener)
            lSeek.setOnSeekBarChangeListener(seekListener)

            selectToken(DebugPaletteStore.selectedToken)
        }

        private fun updatePanelBottomMargin() {
            val lp = panel?.layoutParams as? FrameLayout.LayoutParams ?: return
            lp.bottomMargin = insetBottom + dp(8)
            panel?.layoutParams = lp
        }

        private fun createTokenChip(token: Token, color: Int): LinearLayout {
            val chip = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(5), dp(10), dp(5))
                isClickable = true
                setOnClickListener { selectToken(token) }
            }
            val dot = View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(11), dp(11))
                background = makeDotDrawable(color)
            }
            chipDots[token] = dot
            val label = TextView(activity).apply {
                text = token.label
                setTextColor(0xFFE2E8F0.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = dp(5) }
            }
            chip.addView(dot)
            chip.addView(label)
            return chip
        }

        private fun selectToken(token: Token) {
            DebugPaletteStore.selectedToken = token
            val eff = DebugPaletteStore.getEffective(activity, slot)
            for ((t, chip) in chipViews) {
                val selected = t == token
                chip.background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(if (selected) 0xFF334155.toInt() else 0xFF232830.toInt())
                    setStroke(dp(if (selected) 1.4f else 1f), if (selected) 0xFFFFFFFF.toInt() else 0x26FFFFFF.toInt())
                }
                chipDots[t]?.background = makeDotDrawable(eff.baseValue(t))
            }
            val color = eff.baseValue(token)
            DebugPaletteStore.colorToHsl(color, hsl)
            syncControlsFromHsl(updateHex = true)
        }

        private fun syncControlsFromHsl(updateHex: Boolean) {
            isUpdatingControls = true
            try {
                val color = DebugPaletteStore.hslToColor(hsl[0], hsl[1], hsl[2])
                swatchView?.background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(color)
                    setStroke(dp(1f), 0x66FFFFFF.toInt())
                }
                chipDots[DebugPaletteStore.selectedToken]?.background = makeDotDrawable(color)
                if (updateHex) {
                    val hex = DebugPaletteStore.toHex(color)
                    hexEdit?.setText(hex)
                    hexEdit?.setSelection(hex.length)
                }
                hueBar?.progress = hsl[0].toInt().coerceIn(0, 360)
                satBar?.progress = DebugPaletteStore.percent(hsl[1])
                lightBar?.progress = DebugPaletteStore.percent(hsl[2])
                hueVal?.text = "${hsl[0].toInt()}°"
                satVal?.text = "${DebugPaletteStore.percent(hsl[1])}%"
                lightVal?.text = "${DebugPaletteStore.percent(hsl[2])}%"

                satTrack?.colors = intArrayOf(
                    DebugPaletteStore.hslToColor(hsl[0], 0f, hsl[2]),
                    DebugPaletteStore.hslToColor(hsl[0], 1f, hsl[2])
                )
                lightTrack?.colors = intArrayOf(
                    Color.BLACK,
                    DebugPaletteStore.hslToColor(hsl[0], hsl[1], 0.5f),
                    Color.WHITE
                )
            } finally {
                isUpdatingControls = false
            }
        }

        private fun createSliderRow(title: String, maxVal: Int): Triple<LinearLayout, SeekBar, TextView> {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            }
            val label = TextView(activity).apply {
                text = title
                setTextColor(0xFFCBD5E1.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                layoutParams = LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val seek = SeekBar(activity).apply {
                max = maxVal
                splitTrack = false
                thumb = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setSize(dp(16), dp(16))
                    setColor(Color.WHITE)
                    setStroke(dp(1.2f), 0x66000000)
                }
                layoutParams = LinearLayout.LayoutParams(0, dp(24), 1f)
                setPadding(dp(8), 0, dp(8), 0)
            }
            val valueTxt = TextView(activity).apply {
                setTextColor(0xFFE2E8F0.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.MONOSPACE
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            row.addView(label)
            row.addView(seek)
            row.addView(valueTxt)
            return Triple(row, seek, valueTxt)
        }

        private fun initSliderTrack(seekBar: SeekBar, colors: IntArray): GradientDrawable {
            val track = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors).apply {
                cornerRadius = dp(4).toFloat()
                setStroke(dp(0.8f), 0x33FFFFFF.toInt())
            }
            val layer = LayerDrawable(arrayOf(track)).apply {
                setLayerInset(0, dp(8), dp(8), dp(8), dp(8))
            }
            seekBar.progressDrawable = layer
            return track
        }

        private fun makeActionChip(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView {
            return TextView(activity).apply {
                text = label
                setTextColor(fg)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(9), dp(5), dp(9), dp(5))
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(bg)
                    setStroke(dp(1f), 0x26FFFFFF.toInt())
                }
                setOnClickListener { onClick() }
            }
        }

        private fun makeDotDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(dp(0.8f), 0x66FFFFFF.toInt())
        }

        private fun marginStartLp(dpVal: Int): LinearLayout.LayoutParams {
            return LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(dpVal) }
        }

        private fun dp(value: Int): Int = (value * density).toInt()
        private fun dp(value: Float): Int = (value * density).toInt().coerceAtLeast(1)
    }
}
