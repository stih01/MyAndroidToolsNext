package cn.wq.myandroidtoolspro.views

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
import androidx.core.content.ContextCompat
import androidx.core.graphics.withClip
import androidx.core.util.size
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.Utils.getColorFromAttr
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
    private val borderPaint: Paint
    private val seperatorPaint: Paint
    private val selectedPaint: Paint
    private val mGestureDetector: GestureDetector
    private val mScroller: Scroller
    private var INDEX_WIDTH = 25
    private var CELL_HEIGHT = 22
    private var column_num = 0
    private var row_num = 0
    private var offsetX = 0f
    private var offsetY = 0f
    private var maxOffsetX = 0f
    private var maxOffsetY = 0f
    private var textPadding = 6
    private var scrollbarSize = 4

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

        val displayMetrics = resources.displayMetrics
        CELL_HEIGHT = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, CELL_HEIGHT.toFloat(), displayMetrics
        ).toInt()
        INDEX_WIDTH = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, INDEX_WIDTH.toFloat(), displayMetrics
        ).toInt()
        var textSize = 14
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            textSize.toFloat(), displayMetrics
        ).toInt()
        textPadding = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, textPadding.toFloat(), displayMetrics
        ).toInt()
        scrollbarSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, scrollbarSize.toFloat(), displayMetrics
        ).toInt()

        headerPaint = Paint()
        headerPaint.setColor(
            ContextCompat.getColor(
                context,
                R.color.actionbar_color_light
            )
        )

        val textColorPrimary = getColorFromAttr(context, android.R.attr.textColorPrimary)

        textPaint = Paint()
        textPaint.setColor(textColorPrimary)
        textPaint.textSize = textSize.toFloat()

        borderPaint = Paint()
        borderPaint.setColor(Color.GRAY)
        borderPaint.style = Paint.Style.STROKE

        seperatorPaint = Paint()
        seperatorPaint.setColor(Color.GRAY)
        seperatorPaint.style = Paint.Style.FILL

        selectedPaint = Paint()
        val actionBarColor = getColorFromAttr(context, androidx.appcompat.R.attr.colorPrimary)
        selectedPaint.setColor(actionBarColor)

        val mGestureListener: SimpleOnGestureListener = object : SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                mScroller.forceFinished(true)
                this@DataGrid.postInvalidateOnAnimation()
                return true
            }

            override fun onScroll(
                e1: MotionEvent?, e2: MotionEvent, distanceX: Float,
                distanceY: Float
            ): Boolean {
                offsetX -= distanceX
                offsetY -= distanceY

                if (offsetX > 0) {
                    offsetX = 0f
                } else if (offsetX < -maxOffsetX) {
                    offsetX = -maxOffsetX
                }

                if (offsetY > 0) {
                    offsetY = 0f
                } else if (offsetY < -maxOffsetY) {
                    offsetY = -maxOffsetY
                }

                this@DataGrid.postInvalidateOnAnimation()
                return true
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                selectedRowInvalidate(e.y)
                this@DataGrid.postInvalidateOnAnimation()
                this@DataGrid.performClick()
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                val inArea = selectedRowInvalidate(e.y)
                if (inArea && onLongPressListener != null && selectedRow != -1) {
                    onLongPressListener!!.onLongPress(
                        selectedRow + 1,
                        data!!.valueAt(selectedRow + 1)
                    )
                }
            }

            override fun onFling(
                e1: MotionEvent?, e2: MotionEvent, velocityX: Float,
                velocityY: Float
            ): Boolean {
                mScroller.forceFinished(true)
                mScroller.fling(
                    offsetX.toInt(), offsetY.toInt(), velocityX.toInt(),
                    velocityY.toInt(), -maxOffsetX.toInt(), 0, -maxOffsetY.toInt(), 0
                )

                this@DataGrid.postInvalidateOnAnimation()
                return true
            }


            private fun selectedRowInvalidate(y: Float): Boolean {
                if (y < CELL_HEIGHT) {
                    if (selectedRow >= 0) {
                        onSelectChangedListener!!.onSelectChanged(0, null)
                        selectedRow = -1
                        this@DataGrid.postInvalidateOnAnimation()
                    }
                    return false
                }

                val isValid: Boolean
                if (y > CELL_HEIGHT * row_num) {
                    selectedRow = -1
                    isValid = false
                } else {
                    selectedRow = ((y - CELL_HEIGHT - offsetY) / CELL_HEIGHT).toInt()
                    isValid = true
                }

                if (onSelectChangedListener != null) {
                    if (isValid) {
                        onSelectChangedListener!!.onSelectChanged(
                            selectedRow + 1,
                            data!!.valueAt(selectedRow + 1)
                        )
                    } else {
                        onSelectChangedListener!!.onSelectChanged(0, null)
                    }
                }
                this@DataGrid.postInvalidateOnAnimation()
                return isValid
            }
        }
        mGestureDetector = GestureDetector(context, mGestureListener)
        mScroller = Scroller(context)
    }

    fun setData(
        data: SparseArray<ArrayList<String?>?>,
        widthList: MutableList<Int?>
    ) {
        this.data = data
        this.widthList = widthList
        column_num = widthList.size
        row_num = data.size

        if (row_num > 1) {
            val measuredMaxWidth = (textPaint.measureText(
                row_num
                    .toString() + ""
            ) + textPadding).toInt()
            if (measuredMaxWidth > INDEX_WIDTH) {
                INDEX_WIDTH = measuredMaxWidth
            }
        } else if (row_num == 1) {
            INDEX_WIDTH = 0
        }

        offsetX = 0f
        offsetY = 0f
        selectedRow = -1
        if (onSelectChangedListener != null) {
            onSelectChangedListener!!.onSelectChanged(0, null)
        }

        resize()
    }

    fun updateLine(row: Int, values: ArrayList<String?>?) {
        if (row > 0) {
            data!!.put(row, values)
            this.postInvalidateOnAnimation()
        }
    }

    fun deleteLine(row: Int) {
        if (row > 0) {
            data!!.delete(data!!.keyAt(row))

            row_num = data!!.size
            if (row_num == 1) {
                INDEX_WIDTH = 0
            }
            selectedRow = -1
            resize()
        }
    }

    private fun resize() {
        headerRect.set(INDEX_WIDTH, 0, screenWidth, CELL_HEIGHT)
        leftRect.set(0, CELL_HEIGHT, INDEX_WIDTH, screenHeight)
        dataRect.set(INDEX_WIDTH, CELL_HEIGHT, screenWidth, screenHeight)

        maxOffsetX = if (widthList!![column_num - 1]!! <= screenWidth - INDEX_WIDTH) {
            0f
        } else {
            (widthList!![column_num - 1]!! + INDEX_WIDTH
                    - screenWidth).toFloat()
        }

        maxOffsetY = if (row_num * CELL_HEIGHT <= screenHeight) {
            0f
        } else {
            (row_num * CELL_HEIGHT - screenHeight).toFloat()
        }

        hRate = (screenWidth - INDEX_WIDTH).toFloat() / widthList!![column_num - 1]!!
        vRate = (screenHeight - CELL_HEIGHT).toFloat() / ((row_num - 1) * CELL_HEIGHT)

        hScrollbarLength = hRate * (screenWidth - INDEX_WIDTH)
        vScrollbarLength = vRate * (screenHeight - CELL_HEIGHT)

        allDataHeight = row_num * CELL_HEIGHT

        if (widthList!![column_num - 1]!! < screenWidth - INDEX_WIDTH) {
            widthList!![column_num - 1] = screenWidth - INDEX_WIDTH
        }
        this.postInvalidateOnAnimation()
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
        if (column_num == 0) {
            return
        }

        drawScrollBar(canvas)

        var minColumn = 0
        for (i in 0..<column_num) {
            if (-offsetX < widthList!![i]!!) {
                minColumn = i
                break
            }
        }

        var maxColumn = column_num
        for (i in 0..<column_num) {
            if (-offsetX - INDEX_WIDTH + screenWidth <= widthList!![i]!!) {
                maxColumn = i + 1
                break
            }
        }

        var minRow = (-offsetY / CELL_HEIGHT).toInt()
        var maxRow = ceil(
            ((-offsetY + screenHeight - CELL_HEIGHT)
                    / CELL_HEIGHT).toDouble()
        ).toInt()
        if (minRow > row_num - 1) {
            minRow = row_num - 1
        }
        if (maxRow > row_num - 1) {
            maxRow = row_num - 1
        }

        drawSelected(canvas)

        canvas.save()

        canvas.clipRect(headerRect)
        for (i in minColumn..<maxColumn) {
            val left = (INDEX_WIDTH
                    + ((if (i == 0) 0 else widthList!![i - 1])!!) + offsetX)
            val cellWidth = (widthList!![i]!!
                    - ((if (i == 0) 0 else widthList!![i - 1])!!))
            canvas.drawRect(left, 0f, left + cellWidth, CELL_HEIGHT.toFloat(), headerPaint)
            canvas.drawRect(
                left, 0f, left + cellWidth, (CELL_HEIGHT - 1).toFloat(),
                borderPaint
            )

            val title = data!!.valueAt(0)!![i]
            if (title != null) {
                canvas.drawText(
                    title,
                    left + textPadding,
                    CELL_HEIGHT.toFloat() / 2 - ((textPaint.descent() + textPaint.ascent()) / 2),
                    textPaint
                )
            }
        }
        canvas.restore()

        canvas.save()
        canvas.clipRect(leftRect)
        for (i in minRow..<maxRow) {
            val top = CELL_HEIGHT + CELL_HEIGHT * i + offsetY
            canvas.drawRect(0f, top, INDEX_WIDTH.toFloat(), top + CELL_HEIGHT, headerPaint)
            canvas.drawRect(
                0f, top, (INDEX_WIDTH - 1).toFloat(), top + CELL_HEIGHT,
                borderPaint
            )

            val text = (i + 1).toString() + ""
            canvas.drawText(
                text,
                (INDEX_WIDTH - textPaint.measureText(text)) / 2,
                top + CELL_HEIGHT.toFloat() / 2 - ((textPaint.descent() + textPaint.ascent()) / 2),
                textPaint
            )
        }
        canvas.restore()

        canvas.withClip(dataRect) {
            for (row in minRow..<maxRow) {
                for (column in minColumn..<maxColumn) {
                    val left = (INDEX_WIDTH
                            + ((if (column == 0) 0 else widthList!![column - 1])!!)
                            + offsetX)
                    val bottom = (2 * CELL_HEIGHT + CELL_HEIGHT * row + offsetY)

                    val cellWidth = (widthList!![column]!!
                            - ((if (column == 0) 0 else widthList!![column - 1])!!))
                    if (data!!.valueAt(row + 1) != null
                        && data!!.valueAt(row + 1)!![column] != null
                    ) {
                        val text = data!!.valueAt(row + 1)!![column]!!

                        if (text.length > 500) {
                            drawText(
                                "\"(:(:(:too long\"",
                                textPadding + left, bottom - textPadding,
                                textPaint
                            )
                        } else {
                            val num = textPaint.breakText(
                                text, true,
                                (cellWidth - textPadding * 2).toFloat(), null
                            )
                            drawText(
                                text, 0, num, textPadding + left,
                                bottom - CELL_HEIGHT.toFloat() / 2 - ((textPaint.descent() + textPaint.ascent()) / 2),
                                textPaint
                            )
                        }
                    }

                    drawLine(
                        left + cellWidth, bottom - cellWidth, left
                                + cellWidth, bottom, seperatorPaint
                    )
                    drawLine(
                        left, bottom, left + cellWidth, bottom,
                        seperatorPaint
                    )
                }
            }
        }
    }

    private fun drawScrollBar(canvas: Canvas) {
        if (hRate < 1) {
            val wScrollbarLeft = -offsetX * hRate + INDEX_WIDTH
            if (allDataHeight > screenHeight - scrollbarSize) {
                canvas.drawRect(
                    wScrollbarLeft, (screenHeight - scrollbarSize).toFloat(),
                    wScrollbarLeft + hScrollbarLength, screenHeight.toFloat(), selectedPaint
                )
            } else {
                canvas.drawRect(
                    wScrollbarLeft,
                    allDataHeight.toFloat(),
                    wScrollbarLeft + hScrollbarLength,
                    (allDataHeight + scrollbarSize).toFloat(),
                    selectedPaint
                )
            }
        }

        if (vRate < 1) {
            val hScrollbarTop = -offsetY * vRate + CELL_HEIGHT
            canvas.drawRect(
                (screenWidth - scrollbarSize).toFloat(), hScrollbarTop,
                screenWidth.toFloat(), hScrollbarTop + vScrollbarLength, selectedPaint
            )
        }
    }

    private fun drawSelected(canvas: Canvas) {
        val selectedTop = CELL_HEIGHT * (selectedRow + 1) + offsetY
        if (selectedRow != -1 && selectedTop > 0) {
            canvas.drawRect(
                0f, max(selectedTop, CELL_HEIGHT.toFloat()),
                (if (hRate < 1) screenWidth else (widthList!![column_num - 1]!!
                        + INDEX_WIDTH)).toFloat(), selectedTop + CELL_HEIGHT,
                selectedPaint
            )
        }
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

            this.postInvalidateOnAnimation()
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
