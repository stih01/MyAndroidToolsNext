package cn.wq.myandroidtoolspro.recyclerview.base

import android.R
import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.recyclerview.widget.RecyclerView

class DividerItemDecoration(context: Context) : RecyclerView.ItemDecoration() {
    private val mDivider: Drawable?

    init {
        val typedArray = context.obtainStyledAttributes(ATTRS)
        mDivider = typedArray.getDrawable(0)
        typedArray.recycle()
    }

    override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        super.onDraw(c, parent, state)
        val left = parent.getPaddingLeft()
        val right = parent.width - parent.getPaddingRight()
        var i = 0
        val len = parent.childCount
        while (i < len) {
            val child = parent.getChildAt(i)
            val params = child.layoutParams as RecyclerView.LayoutParams
            val top = child.bottom + params.bottomMargin
            mDivider!!.setBounds(left, top, right, top + mDivider.intrinsicHeight)
            mDivider.draw(c)
            i++
        }
    }

    companion object {
        private val ATTRS = intArrayOf(
            R.attr.listDivider
        )
    }
}
