package myandroidtools.next.core.ui.list

import android.R
import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.view.View
import androidx.recyclerview.widget.RecyclerView

class DividerItemDecoration(
    context: Context,
    private val insetStart: Int = (16f * context.resources.displayMetrics.density).toInt(),
    private val insetEnd: Int = insetStart
) : RecyclerView.ItemDecoration() {
    private val mDivider: Drawable?

    init {
        val typedArray = context.obtainStyledAttributes(ATTRS)
        mDivider = typedArray.getDrawable(0)
        typedArray.recycle()
    }

    override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        super.onDraw(c, parent, state)
        val divider = mDivider ?: return
        val isRtl = parent.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val left = parent.paddingLeft + if (isRtl) insetEnd else insetStart
        val right = parent.width - parent.paddingRight - if (isRtl) insetStart else insetEnd
        val len = parent.childCount
        for (i in 0 until len) {
            val child = parent.getChildAt(i)
            val params = child.layoutParams as RecyclerView.LayoutParams
            val top = child.bottom + params.bottomMargin
            divider.setBounds(left, top, right, top + divider.intrinsicHeight)
            divider.draw(c)
        }
    }

    companion object {
        private val ATTRS = intArrayOf(
            R.attr.listDivider
        )
    }
}
