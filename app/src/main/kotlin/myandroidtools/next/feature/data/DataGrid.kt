package myandroidtools.next.feature.data

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.AttributeSet
import android.util.SparseArray
import android.util.TypedValue
import android.view.GestureDetector
import android.view.GestureDetector.SimpleOnGestureListener
import android.view.MotionEvent
import android.view.View
import android.widget.Scroller
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withClip
import androidx.core.util.size
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.UiUtils.getColorFromAttr
import kotlin.math.ceil
import kotlin.math.max

class DataGrid @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private val headerRect = Rect()
    private val leftRect = Rect()
    private val dataRect = Rect()
    private val headerPaint: Paint
    private val textPaint: Paint
    private val headerTextPaint: Paint
    private val indexTextPaint: Paint
    private val nullTextPaint: Paint
    private val borderPaint: Paint
    private val seperatorPaint: Paint
    private val selectedPaint: Paint
    private val accentPaint: Paint
    private val scrollbarPaint: Paint
    private val mGestureDetector: GestureDetector
    private val mScroller: Scroller
    private val minIndexWidth: Int
    private var indexWidth: Int
    private val cellHeight: Int
    private val textPadding: Int
    private val scrollbarSize: Int
    private val selectionIndicatorWidth: Float

    private var columnCount = 0
    private var rowCount = 0
    private var offsetX = 0f
    private var offsetY = 0f
    private var maxOffsetX = 0f
    private var maxOffsetY = 0f

    var data: SparseArray<ArrayList<String?>?>? = null
        private set
    private var widthList: MutableList<Int?>? = null
    private var hRate = 0f
    private var vRate = 0f
    private var hScrollbarLength = 0f
    private var vScrollbarLength = 0f
    private var screenWidth = 0
    private var screenHeight = 0
    private var allDataHeight = 0

    private var selectedRow = -1
    private var onLongPressListener: OnLongPressListener? = null
    private var onSelectChangedListener: OnSelectChangedListener? = null

    init {
        setWillNotDraw(false)

        val dm = resources.displayMetrics
        cellHeight = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 32f, dm).toInt()
        minIndexWidth = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 36f, dm).toInt()
        indexWidth = minIndexWidth
        val textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13.5f, dm)
        val indexTextSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, dm)
        textPadding = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 10f, dm).toInt()
        scrollbarSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 4f, dm).toInt()
        selectionIndicatorWidth = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 3f, dm)
        val dividerStroke = max(1f, TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 0.75f, dm))

        val textPrimary = getColorFromAttr(context, R.attr.matTextPrimaryColor)
        val textSecondary = getColorFromAttr(context, R.attr.matTextSecondaryColor)
        val dividerColor = getColorFromAttr(context, R.attr.matDividerColor)
        val headerBgColor = getColorFromAttr(context, R.attr.matSegSurfaceColor)
        val selectedBgColor = getColorFromAttr(context, R.attr.matTintBgColor)
        val accentColor = getColorFromAttr(context, R.attr.matAccentColor)

        headerPaint = Paint().apply {
            color = headerBgColor
            style = Paint.Style.FILL
        }

        textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textPrimary
            this.textSize = textSize
            fontFeatureSettings = "tnum"
        }

        headerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textPrimary
            this.textSize = textSize
            isFakeBoldText = true
            fontFeatureSettings = "tnum"
        }

        indexTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textSecondary
            this.textSize = indexTextSize
            fontFeatureSettings = "tnum"
        }

        nullTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorUtils.setAlphaComponent(textSecondary, 165)
            this.textSize = indexTextSize
            textSkewX = -0.15f
        }

        borderPaint = Paint().apply {
            color = dividerColor
            style = Paint.Style.STROKE
            strokeWidth = dividerStroke
        }

        seperatorPaint = Paint().apply {
            color = dividerColor
            style = Paint.Style.STROKE
            strokeWidth = dividerStroke
        }

        selectedPaint = Paint().apply {
            color = selectedBgColor
            style = Paint.Style.FILL
        }

        accentPaint = Paint().apply {
            color = accentColor
            style = Paint.Style.FILL
        }

        scrollbarPaint = Paint().apply {
            color = ColorUtils.setAlphaComponent(accentColor, 140)
            style = Paint.Style.FILL
        }

        val gestureListener = object : SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                mScroller.forceFinished(true)
                postInvalidateOnAnimation()
                return true
            }

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                offsetX = (offsetX - distanceX).coerceIn(-maxOffsetX, 0f)
                offsetY = (offsetY - distanceY).coerceIn(-maxOffsetY, 0f)
                postInvalidateOnAnimation()
                return true
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                selectedRowInvalidate(e.y)
                performClick()
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                val inArea = selectedRowInvalidate(e.y)
                val gridData = data ?: return
                if (inArea && selectedRow >= 0 && selectedRow + 1 < gridData.size) {
                    onLongPressListener?.onLongPress(selectedRow + 1, gridData.get(selectedRow + 1))
                }
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                mScroller.forceFinished(true)
                mScroller.fling(
                    offsetX.toInt(),
                    offsetY.toInt(),
                    velocityX.toInt(),
                    velocityY.toInt(),
                    -maxOffsetX.toInt(),
                    0,
                    -maxOffsetY.toInt(),
                    0
                )
                postInvalidateOnAnimation()
                return true
            }

            private fun selectedRowInvalidate(y: Float): Boolean {
                val gridData = data
                if (y < cellHeight || gridData == null || rowCount <= 1) {
                    if (selectedRow >= 0) {
                        selectedRow = -1
                        onSelectChangedListener?.onSelectChanged(0, null)
                        postInvalidateOnAnimation()
                    }
                    return false
                }

                val contentY = y - cellHeight - offsetY
                val candidate = if (contentY >= 0f) (contentY / cellHeight).toInt() else -1
                val isValid = candidate in 0 until (rowCount - 1) && (candidate + 1) < gridData.size

                selectedRow = if (isValid) candidate else -1
                if (isValid) {
                    onSelectChangedListener?.onSelectChanged(selectedRow + 1, gridData.get(selectedRow + 1))
                } else {
                    onSelectChangedListener?.onSelectChanged(0, null)
                }
                postInvalidateOnAnimation()
                return isValid
            }
        }
        mGestureDetector = GestureDetector(context, gestureListener)
        mScroller = Scroller(context)
    }

    fun setData(
        data: SparseArray<ArrayList<String?>?>,
        widthList: MutableList<Int?>
    ) {
        this.data = data
        this.widthList = widthList
        columnCount = widthList.size
        rowCount = data.size

        indexWidth = if (rowCount > 1) {
            val measured = (indexTextPaint.measureText(rowCount.toString()) + textPadding * 2).toInt()
            max(minIndexWidth, measured)
        } else {
            0
        }

        offsetX = 0f
        offsetY = 0f
        selectedRow = -1
        onSelectChangedListener?.onSelectChanged(0, null)

        resize()
    }

    fun updateLine(row: Int, values: ArrayList<String?>?) {
        val gridData = data ?: return
        if (row > 0 && row < gridData.size) {
            gridData.put(row, values)
            postInvalidateOnAnimation()
        }
    }

    fun deleteLine(row: Int) {
        val gridData = data ?: return
        if (row <= 0 || row >= gridData.size) return

        // Сдвигаем ключи после удалённой строки, чтобы ключи оставались 0..rowCount-1.
        val lastIdx = gridData.size - 1
        for (i in row until lastIdx) {
            gridData.put(i, gridData.get(i + 1))
        }
        gridData.remove(lastIdx)

        rowCount = gridData.size
        if (rowCount <= 1) {
            indexWidth = 0
        }
        selectedRow = -1
        resize()
        offsetX = offsetX.coerceIn(-maxOffsetX, 0f)
        offsetY = offsetY.coerceIn(-maxOffsetY, 0f)
        postInvalidateOnAnimation()
    }

    private fun resize() {
        if (columnCount <= 0 || widthList.isNullOrEmpty()) {
            maxOffsetX = 0f
            maxOffsetY = 0f
            hRate = 1f
            vRate = 1f
            allDataHeight = 0
            postInvalidateOnAnimation()
            return
        }

        val widths = widthList!!
        val availableWidth = max(1, screenWidth - indexWidth)
        val lastWidth = widths[columnCount - 1] ?: 0
        if (lastWidth < availableWidth) {
            widths[columnCount - 1] = availableWidth
        }
        val totalColWidth = widths[columnCount - 1] ?: availableWidth

        headerRect.set(indexWidth, 0, screenWidth, cellHeight)
        leftRect.set(0, cellHeight, indexWidth, screenHeight)
        dataRect.set(indexWidth, cellHeight, screenWidth, screenHeight)

        maxOffsetX = if (totalColWidth <= availableWidth) {
            0f
        } else {
            (totalColWidth + indexWidth - screenWidth).toFloat()
        }

        allDataHeight = rowCount * cellHeight
        maxOffsetY = if (allDataHeight <= screenHeight) {
            0f
        } else {
            (allDataHeight - screenHeight).toFloat()
        }

        hRate = if (totalColWidth > 0) availableWidth.toFloat() / totalColWidth else 1f
        val bodyHeight = (rowCount - 1) * cellHeight
        val visibleBodyHeight = max(0, screenHeight - cellHeight)
        vRate = if (bodyHeight > 0 && visibleBodyHeight > 0) {
            visibleBodyHeight.toFloat() / bodyHeight
        } else {
            1f
        }

        hScrollbarLength = hRate * availableWidth
        vScrollbarLength = vRate * visibleBodyHeight

        postInvalidateOnAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        screenWidth = w
        screenHeight = h
        if (data != null) {
            resize()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val gridData = data ?: return
        val widths = widthList ?: return
        if (columnCount == 0 || widths.isEmpty() || gridData.size == 0) return

        var minColumn = 0
        for (i in 0 until columnCount) {
            if (-offsetX < (widths[i] ?: 0)) {
                minColumn = i
                break
            }
        }

        var maxColumn = columnCount
        for (i in 0 until columnCount) {
            if (-offsetX - indexWidth + screenWidth <= (widths[i] ?: 0)) {
                maxColumn = i + 1
                break
            }
        }

        var minRow = max(0, (-offsetY / cellHeight).toInt())
        var maxRow = ceil(((-offsetY + screenHeight - cellHeight) / cellHeight).toDouble()).toInt()
        val maxDataRows = rowCount - 1
        if (minRow > maxDataRows) minRow = maxDataRows
        if (maxRow > maxDataRows) maxRow = maxDataRows
        if (maxRow < minRow) maxRow = minRow

        drawSelected(canvas)

        // Левый верхний угол шапки ("#")
        if (indexWidth > 0) {
            canvas.drawRect(0f, 0f, indexWidth.toFloat(), cellHeight.toFloat(), headerPaint)
            canvas.drawLine(0f, cellHeight.toFloat(), indexWidth.toFloat(), cellHeight.toFloat(), borderPaint)
            canvas.drawLine(indexWidth.toFloat(), 0f, indexWidth.toFloat(), cellHeight.toFloat(), borderPaint)
            val cornerText = "#"
            val cornerTextY = cellHeight / 2f - (indexTextPaint.descent() + indexTextPaint.ascent()) / 2f
            canvas.drawText(
                cornerText,
                (indexWidth - indexTextPaint.measureText(cornerText)) / 2f,
                cornerTextY,
                indexTextPaint
            )
        }

        // Верхняя шапка (названия столбцов)
        canvas.save()
        canvas.clipRect(headerRect)
        val headerTitles = gridData.get(0)
        val headerBaseline = cellHeight / 2f - (headerTextPaint.descent() + headerTextPaint.ascent()) / 2f
        for (i in minColumn until maxColumn) {
            val prevWidth = if (i == 0) 0 else (widths[i - 1] ?: 0)
            val currWidth = widths[i] ?: prevWidth
            val left = indexWidth + prevWidth + offsetX
            val cellWidth = (currWidth - prevWidth).toFloat()

            canvas.drawRect(left, 0f, left + cellWidth, cellHeight.toFloat(), headerPaint)
            canvas.drawLine(left + cellWidth, 0f, left + cellWidth, cellHeight.toFloat(), borderPaint)
            canvas.drawLine(left, cellHeight.toFloat(), left + cellWidth, cellHeight.toFloat(), borderPaint)

            val title = headerTitles?.getOrNull(i)
            if (!title.isNullOrEmpty()) {
                val count = headerTextPaint.breakText(
                    title,
                    true,
                    max(0f, cellWidth - textPadding * 2),
                    null
                )
                canvas.drawText(title, 0, count, left + textPadding, headerBaseline, headerTextPaint)
            }
        }
        canvas.restore()

        // Левый индексный столбец (номера строк)
        if (indexWidth > 0) {
            canvas.save()
            canvas.clipRect(leftRect)
            for (i in minRow until maxRow) {
                val top = cellHeight + cellHeight * i + offsetY
                val bottom = top + cellHeight
                val rowPaint = if (i == selectedRow) selectedPaint else headerPaint
                canvas.drawRect(0f, top, indexWidth.toFloat(), bottom, rowPaint)
                if (i == selectedRow) {
                    canvas.drawRect(0f, top, selectionIndicatorWidth, bottom, accentPaint)
                }
                canvas.drawLine(0f, bottom, indexWidth.toFloat(), bottom, borderPaint)
                canvas.drawLine(indexWidth.toFloat(), top, indexWidth.toFloat(), bottom, borderPaint)

                val label = (i + 1).toString()
                val baseLine = top + cellHeight / 2f - (indexTextPaint.descent() + indexTextPaint.ascent()) / 2f
                canvas.drawText(
                    label,
                    (indexWidth - indexTextPaint.measureText(label)) / 2f,
                    baseLine,
                    indexTextPaint
                )
            }
            canvas.restore()
        }

        // Область ячеек данных
        canvas.withClip(dataRect) {
            for (row in minRow until maxRow) {
                val rowList = if (row + 1 < gridData.size) gridData.get(row + 1) else null
                for (column in minColumn until maxColumn) {
                    val prevWidth = if (column == 0) 0 else (widths[column - 1] ?: 0)
                    val currWidth = widths[column] ?: prevWidth
                    val left = indexWidth + prevWidth + offsetX
                    val top = cellHeight + cellHeight * row + offsetY
                    val bottom = top + cellHeight
                    val cellWidth = (currWidth - prevWidth).toFloat()
                    val availableTextWidth = max(0f, cellWidth - textPadding * 2)

                    if (rowList != null && column < rowList.size) {
                        val rawValue = rowList[column]
                        if (rawValue == null) {
                            val baseline = top + cellHeight / 2f - (nullTextPaint.descent() + nullTextPaint.ascent()) / 2f
                            val nullText = "NULL"
                            val count = nullTextPaint.breakText(nullText, true, availableTextWidth, null)
                            drawText(nullText, 0, count, left + textPadding, baseline, nullTextPaint)
                        } else {
                            val singleLine = rawValue.replace('\n', ' ')
                            val display = if (singleLine.length > 500) {
                                singleLine.substring(0, 500) + "…"
                            } else {
                                singleLine
                            }
                            val num = textPaint.breakText(display, true, availableTextWidth, null)
                            val baseline = top + cellHeight / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
                            drawText(display, 0, num, left + textPadding, baseline, textPaint)
                        }
                    }

                    drawLine(left + cellWidth, top, left + cellWidth, bottom, seperatorPaint)
                    drawLine(left, bottom, left + cellWidth, bottom, seperatorPaint)
                }
            }
        }

        drawScrollBar(canvas)
    }

    private fun drawScrollBar(canvas: Canvas) {
        if (columnCount <= 0 || widthList.isNullOrEmpty()) return
        if (hRate < 1f) {
            val wScrollbarLeft = -offsetX * hRate + indexWidth
            val top = if (allDataHeight > screenHeight - scrollbarSize) {
                (screenHeight - scrollbarSize).toFloat()
            } else {
                allDataHeight.toFloat()
            }
            canvas.drawRect(
                wScrollbarLeft,
                top,
                wScrollbarLeft + hScrollbarLength,
                top + scrollbarSize,
                scrollbarPaint
            )
        }

        if (vRate < 1f) {
            val vScrollbarTop = -offsetY * vRate + cellHeight
            canvas.drawRect(
                (screenWidth - scrollbarSize).toFloat(),
                vScrollbarTop,
                screenWidth.toFloat(),
                vScrollbarTop + vScrollbarLength,
                scrollbarPaint
            )
        }
    }

    private fun drawSelected(canvas: Canvas) {
        if (selectedRow < 0 || columnCount <= 0 || widthList.isNullOrEmpty()) return
        val selectedTop = cellHeight * (selectedRow + 1) + offsetY
        val selectedBottom = selectedTop + cellHeight
        if (selectedBottom <= cellHeight) return

        val totalRight = if (hRate < 1f) {
            screenWidth.toFloat()
        } else {
            ((widthList!![columnCount - 1] ?: 0) + indexWidth).toFloat()
        }
        canvas.drawRect(
            indexWidth.toFloat(),
            max(selectedTop, cellHeight.toFloat()),
            totalRight,
            selectedBottom,
            selectedPaint
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        return mGestureDetector.onTouchEvent(event) || super.onTouchEvent(event)
    }

    override fun computeScroll() {
        super.computeScroll()
        if (mScroller.computeScrollOffset()) {
            offsetX = mScroller.currX.toFloat()
            offsetY = mScroller.currY.toFloat()
            postInvalidateOnAnimation()
        }
    }

    fun setOnLongPressListener(listener: OnLongPressListener?) {
        onLongPressListener = listener
    }

    fun setOnSelectChangedListener(listener: OnSelectChangedListener?) {
        onSelectChangedListener = listener
    }

    interface OnLongPressListener {
        fun onLongPress(selectedRow: Int, value: ArrayList<String?>?)
    }

    interface OnSelectChangedListener {
        fun onSelectChanged(selectedRow: Int, value: ArrayList<String?>?)
    }
}
