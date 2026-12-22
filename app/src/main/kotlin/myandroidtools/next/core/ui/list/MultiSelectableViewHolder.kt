package myandroidtools.next.core.ui.list

import android.graphics.drawable.Drawable
import android.view.View
import android.view.View.OnLongClickListener
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.UiUtils

abstract class MultiSelectableViewHolder(itemView: View) :
    RecyclerView.ViewHolder(itemView), OnLongClickListener, View.OnClickListener {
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
            UiUtils.getColorFromAttr(itemView.context, R.attr.matTintBgColor).toDrawable()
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
                itemView.isSelected = selected
                itemView.background = if (selected) mSelectedBackground else mDefaultBackground
            }
        }

    override fun onLongClick(view: View?): Boolean {
        val controller = loadMultiController() ?: return false
        val pos = bindingAdapterPosition
        if (pos == RecyclerView.NO_POSITION) return false
        if (!controller.isInActionMode) {
            controller.startActionMode()
            val selected = controller.toggleAtPosition(pos)
            this.isSelected = selected
        } else {
            onClick(view)
        }
        return true
    }

    override fun onClick(view: View?) {
        val controller = loadMultiController() ?: return
        val pos = bindingAdapterPosition
        if (pos == RecyclerView.NO_POSITION) return
        if (controller.isInActionMode) {
            this.isSelected = controller.toggleAtPosition(pos)
            return
        }
        controller.onItemClick(pos, view)
    }
}
