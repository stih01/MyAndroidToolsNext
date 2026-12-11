package cn.wq.myandroidtoolspro.recyclerview.multi

import android.graphics.drawable.Drawable
import android.view.View
import android.view.View.OnLongClickListener
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.Utils

abstract class MultiSelectableViewHolder
    (itemView: View) : RecyclerView.ViewHolder(itemView), OnLongClickListener,
    View.OnClickListener {
    private val mDefaultBackground: Drawable?
    private var mIsSelected = false
    private var mSelectedBackground: Drawable? = null

    init {
        if (!itemView.isClickable) {
            itemView.isClickable = true
        }
        if (!itemView.isLongClickable) {
            itemView.isLongClickable = true
        }
        itemView.setOnClickListener(this)
        itemView.setOnLongClickListener(this)

        mDefaultBackground = itemView.background
        mSelectedBackground =
            Utils.getColorFromAttr(itemView.context, R.attr.matTintBgColor).toDrawable()
    }

    abstract fun loadMultiController(): MultiSelectionUtils.Controller?

    fun setSelectionnModeDrawable(@ColorRes colorRes: Int) {
        mSelectedBackground = ContextCompat.getColor(itemView.context, colorRes).toDrawable()
    }

    var isSelected: Boolean
        get() = mIsSelected
        set(selected) {
            if (mIsSelected != selected) {
                mIsSelected = selected

                itemView.setBackground(if (selected) mSelectedBackground else mDefaultBackground)
            }
        }

    override fun onLongClick(view: View?): Boolean {
        if (!loadMultiController()!!.isInActionMode) {
            loadMultiController()!!.startActionMode()
            this.isSelected = true
            loadMultiController()!!.onStateChanged(layoutPosition, true)
        } else {
            onClick(view)
        }

        return true
    }

    override fun onClick(view: View?) {
        if (loadMultiController()!!.isInActionMode) {
            val isSelected = this.isSelected
            this.isSelected = !isSelected
            loadMultiController()!!.onStateChanged(layoutPosition, !isSelected)
            return
        }
        loadMultiController()!!.onItemClick(layoutPosition, view)
    }
}
