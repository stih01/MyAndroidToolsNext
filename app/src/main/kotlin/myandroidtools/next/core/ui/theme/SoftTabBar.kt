package myandroidtools.next.core.ui.theme

import android.content.Context
import android.database.DataSetObserver
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.viewpager.widget.PagerAdapter
import androidx.viewpager.widget.ViewPager
import myandroidtools.next.R
import kotlin.math.roundToInt

/**
 * Лёгкая замена Material TabLayout, оформленная в стиле Soft Tint (R.layout.tab_soft_tint)
 * с плавным индикатором снизу и поддержкой счётчика-пилюли внутри вкладки.
 */
class SoftTabBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : HorizontalScrollView(context, attrs, defStyleAttr) {

    interface OnTabSelectedListener {
        fun onTabSelected(position: Int, tabView: View)
        fun onTabUnselected(position: Int, tabView: View)
        fun onTabReselected(position: Int, tabView: View)
    }

    private val strip: LinearLayout
    private val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val indicatorHeightPx: Float
    private val selectableBgResId: Int

    private var viewPager: ViewPager? = null
    private var adapter: PagerAdapter? = null
    private var selectedPosition: Int = 0
    private var indicatorPosition: Int = 0
    private var indicatorOffset: Float = 0f
    private var isScrollable: Boolean = false
    private var scrollablePaddingPx: Int? = null
    private var tabSelectedListener: OnTabSelectedListener? = null
    private var lastScrollX: Int = 0

    private val pageChangeListener = object : ViewPager.OnPageChangeListener {
        override fun onPageScrolled(
            position: Int,
            positionOffset: Float,
            positionOffsetPixels: Int
        ) {
            setScrollPosition(position, positionOffset, updateSelectedText = false)
        }

        override fun onPageSelected(position: Int) {
            selectTab(position, notifyPager = false)
        }

        override fun onPageScrollStateChanged(state: Int) {
        }
    }

    private val adapterChangeListener =
        ViewPager.OnAdapterChangeListener { pager, oldAdapter, newAdapter ->
            if (viewPager === pager) {
                if (oldAdapter != null) {
                    oldAdapter.unregisterDataSetObserver(dataSetObserver)
                }
                setAdapter(newAdapter)
            }
        }

    private val dataSetObserver = object : DataSetObserver() {
        override fun onChanged() {
            populateTabs()
        }

        override fun onInvalidated() {
            populateTabs()
        }
    }

    val tabCount: Int
        get() = strip.childCount

    fun setIndicatorColor(color: Int) {
        indicatorPaint.color = color
        strip.invalidate()
    }

    init {
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS

        val density = resources.displayMetrics.density
        indicatorHeightPx = 2.5f * density
        indicatorPaint.color = UiUtils.getColorFromAttr(context, R.attr.matHeaderTabIndicatorColor)

        val outValue = TypedValue()
        selectableBgResId = if (context.theme.resolveAttribute(
                androidx.appcompat.R.attr.selectableItemBackground,
                outValue,
                true
            )
        ) {
            outValue.resourceId
        } else {
            0
        }

        strip = object : LinearLayout(context) {
            override fun dispatchDraw(canvas: Canvas) {
                super.dispatchDraw(canvas)
                drawIndicator(canvas)
            }
        }.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setWillNotDraw(false)
        }
        addView(strip, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun getTabViewAt(position: Int): View? {
        return if (position in 0 until strip.childCount) strip.getChildAt(position) else null
    }

    fun setOnTabSelectedListener(listener: OnTabSelectedListener?) {
        tabSelectedListener = listener
    }

    fun configureStyle(scrollable: Boolean, scrollablePaddingPx: Int?) {
        isScrollable = scrollable
        this.scrollablePaddingPx = scrollablePaddingPx
        applyLayoutParamsToTabs()
        strip.invalidate()
    }

    fun setupWithViewPager(pager: ViewPager?) {
        viewPager?.let { oldPager ->
            oldPager.removeOnPageChangeListener(pageChangeListener)
            oldPager.removeOnAdapterChangeListener(adapterChangeListener)
        }
        adapter?.unregisterDataSetObserver(dataSetObserver)

        viewPager = pager
        if (pager != null) {
            pager.addOnPageChangeListener(pageChangeListener)
            pager.addOnAdapterChangeListener(adapterChangeListener)
            setAdapter(pager.adapter)
            selectedPosition = pager.currentItem.coerceIn(0, (tabCount - 1).coerceAtLeast(0))
            indicatorPosition = selectedPosition
            indicatorOffset = 0f
            updateSelectionStates()
        } else {
            setAdapter(null)
        }
    }

    private fun setAdapter(newAdapter: PagerAdapter?) {
        adapter?.unregisterDataSetObserver(dataSetObserver)
        adapter = newAdapter
        adapter?.registerDataSetObserver(dataSetObserver)
        populateTabs()
    }

    private fun populateTabs() {
        val currentAdapter = adapter
        strip.removeAllViews()
        if (currentAdapter == null || currentAdapter.count == 0) {
            selectedPosition = 0
            indicatorPosition = 0
            indicatorOffset = 0f
            return
        }

        val count = currentAdapter.count
        val inflater = LayoutInflater.from(context)
        for (i in 0 until count) {
            val tabView = inflater.inflate(R.layout.tab_soft_tint, strip, false)
            if (selectableBgResId != 0) {
                tabView.setBackgroundResource(selectableBgResId)
            }
            tabView.findViewById<TextView>(R.id.tab_title)?.text = currentAdapter.getPageTitle(i)
            tabView.isClickable = true
            tabView.isFocusable = true
            val index = i
            tabView.setOnClickListener {
                selectTab(index, notifyPager = true)
            }
            strip.addView(tabView, createTabLayoutParams())
        }

        val currentItem = viewPager?.currentItem ?: selectedPosition
        selectedPosition = currentItem.coerceIn(0, count - 1)
        indicatorPosition = selectedPosition
        indicatorOffset = 0f
        updateSelectionStates()
        post { scrollToTab(selectedPosition, 0f, smooth = false) }
    }

    private fun applyLayoutParamsToTabs() {
        val padPx = scrollablePaddingPx
        for (i in 0 until strip.childCount) {
            val tabView = strip.getChildAt(i)
            tabView.layoutParams = createTabLayoutParams()
            if (isScrollable && padPx != null) {
                tabView.setPaddingRelative(
                    padPx,
                    tabView.paddingTop,
                    padPx,
                    tabView.paddingBottom
                )
            }
        }
        strip.requestLayout()
    }

    private fun createTabLayoutParams(): LinearLayout.LayoutParams {
        return if (isScrollable) {
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        } else {
            LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }
    }

    private fun selectTab(position: Int, notifyPager: Boolean) {
        if (position !in 0 until strip.childCount) return
        val previous = selectedPosition
        val tabView = strip.getChildAt(position)

        if (previous == position) {
            tabSelectedListener?.onTabReselected(position, tabView)
            if (notifyPager && viewPager?.currentItem != position) {
                viewPager?.setCurrentItem(position, true)
            }
            return
        }

        if (previous in 0 until strip.childCount) {
            val oldView = strip.getChildAt(previous)
            oldView.isSelected = false
            tabSelectedListener?.onTabUnselected(previous, oldView)
        }

        selectedPosition = position
        indicatorPosition = position
        indicatorOffset = 0f
        tabView.isSelected = true
        tabSelectedListener?.onTabSelected(position, tabView)
        strip.invalidate()
        scrollToTab(position, 0f, smooth = true)

        if (notifyPager && viewPager?.currentItem != position) {
            viewPager?.setCurrentItem(position, true)
        }
    }

    private fun updateSelectionStates() {
        for (i in 0 until strip.childCount) {
            val child = strip.getChildAt(i)
            val isSelected = i == selectedPosition
            child.isSelected = isSelected
            if (isSelected) {
                tabSelectedListener?.onTabSelected(i, child)
            } else {
                tabSelectedListener?.onTabUnselected(i, child)
            }
        }
        strip.invalidate()
    }

    fun setScrollPosition(position: Int, positionOffset: Float, updateSelectedText: Boolean) {
        val count = strip.childCount
        if (count == 0) return
        indicatorPosition = position.coerceIn(0, count - 1)
        indicatorOffset = positionOffset.coerceIn(0f, 1f)
        if (updateSelectedText) {
            val rounded = (position + positionOffset).roundToInt().coerceIn(0, count - 1)
            if (rounded != selectedPosition) {
                selectTab(rounded, notifyPager = false)
            }
        }
        scrollToTab(indicatorPosition, indicatorOffset, smooth = false)
        strip.invalidate()
    }

    private fun drawIndicator(canvas: Canvas) {
        val count = strip.childCount
        if (count == 0) return
        val selectedChild = strip.getChildAt(indicatorPosition.coerceIn(0, count - 1)) ?: return
        var left = selectedChild.left.toFloat()
        var right = selectedChild.right.toFloat()

        if (indicatorOffset > 0f && indicatorPosition + 1 < count) {
            val nextChild = strip.getChildAt(indicatorPosition + 1)
            left = left + (nextChild.left - left) * indicatorOffset
            right = right + (nextChild.right - right) * indicatorOffset
        }

        val bottom = strip.height.toFloat()
        val top = bottom - indicatorHeightPx
        canvas.drawRect(left, top, right, bottom, indicatorPaint)
    }

    private fun scrollToTab(position: Int, offset: Float, smooth: Boolean) {
        if (strip.childCount == 0 || width == 0) return
        val child = strip.getChildAt(position.coerceIn(0, strip.childCount - 1)) ?: return
        val extraOffset = if (offset > 0f && position + 1 < strip.childCount) {
            val next = strip.getChildAt(position + 1)
            ((next.left - child.left) * offset).toInt()
        } else {
            0
        }
        val targetX = (child.left + extraOffset - (width - child.width) / 2)
            .coerceIn(0, (strip.width - width).coerceAtLeast(0))
        if (smooth) {
            smoothScrollTo(targetX, 0)
        } else if (targetX != lastScrollX || scrollX != targetX) {
            scrollTo(targetX, 0)
        }
        lastScrollX = targetX
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewPager?.let { pager ->
            pager.removeOnPageChangeListener(pageChangeListener)
            pager.removeOnAdapterChangeListener(adapterChangeListener)
            pager.addOnPageChangeListener(pageChangeListener)
            pager.addOnAdapterChangeListener(adapterChangeListener)
        }
        adapter?.let { currentAdapter ->
            try {
                currentAdapter.unregisterDataSetObserver(dataSetObserver)
            } catch (_: IllegalStateException) {
            }
            currentAdapter.registerDataSetObserver(dataSetObserver)
        }
    }

    override fun onDetachedFromWindow() {
        viewPager?.removeOnPageChangeListener(pageChangeListener)
        viewPager?.removeOnAdapterChangeListener(adapterChangeListener)
        adapter?.let { currentAdapter ->
            try {
                currentAdapter.unregisterDataSetObserver(dataSetObserver)
            } catch (_: IllegalStateException) {
            }
        }
        super.onDetachedFromWindow()
    }
}
