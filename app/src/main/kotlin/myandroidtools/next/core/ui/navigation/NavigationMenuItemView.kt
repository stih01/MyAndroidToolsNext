package myandroidtools.next.core.ui.navigation

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.LayoutInflater
import android.widget.CheckedTextView
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.widget.TextViewCompat
import myandroidtools.next.R

/**
 * Вью пункта меню. Работает с собственной моделью [DrawerMenu.MenuItem]
 * вместо внутреннего androidx.appcompat.view.menu.MenuItemImpl.
 */
class NavigationMenuItemView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : GridForegroundLinearLayout(context, attrs, defStyleAttr) {
    private val mIconSize: Int

    private val mTextView: CheckedTextView

    private var mItemData: DrawerMenu.MenuItem? = null

    private var mIconTintList: ColorStateList? = null

    init {
        orientation = HORIZONTAL
        LayoutInflater.from(context).inflate(R.layout.design_grid_navigation_menu_item, this, true)
        mIconSize = context.resources.getDimensionPixelSize(
            R.dimen.design_grid_navigation_icon_size
        )
        mTextView = findViewById(R.id.design_menu_item_text)
        mTextView.isDuplicateParentStateEnabled = true
    }

    fun initialize(item: DrawerMenu.MenuItem) {
        mItemData = item

        visibility = VISIBLE

        if (background == null) {
            setBackgroundDrawable(createDefaultBackground())
        }

        refreshDrawableState()
        setChecked(item.isChecked)
        isEnabled = true
        setTitle(item.title)
        setIcon(item.icon)
    }

    fun recycle() {
        mTextView.setCompoundDrawables(null, null, null, null)
    }

    val itemData: DrawerMenu.MenuItem?
        get() = mItemData

    private fun createDefaultBackground(): StateListDrawable? {
        val value = TypedValue()
        if (context.theme.resolveAttribute(
                android.R.attr.colorControlHighlight,
                value, true
            )
        ) {
            val drawable = StateListDrawable()
            drawable.addState(CHECKED_STATE_SET, value.data.toDrawable())
            drawable.addState(EMPTY_STATE_SET, Color.TRANSPARENT.toDrawable())
            return drawable
        }
        return null
    }

    fun setTitle(title: CharSequence?) {
        mTextView.text = title
    }

    fun setChecked(checked: Boolean) {
        refreshDrawableState()
        mTextView.isChecked = checked
    }

    fun setIcon(icon: Drawable?) {
        var icon = icon
        if (icon != null) {
            val state = icon.constantState
            icon = DrawableCompat.wrap(state?.newDrawable() ?: icon).mutate()
            icon.setBounds(0, 0, mIconSize, mIconSize)
            DrawableCompat.setTintList(icon, mIconTintList)
        }
        TextViewCompat.setCompoundDrawablesRelative(mTextView, icon, null, null, null)
    }

    override fun onCreateDrawableState(extraSpace: Int): IntArray? {
        val drawableState = super.onCreateDrawableState(extraSpace + 1)
        if (mItemData != null && mItemData!!.checkable && mItemData!!.isChecked) {
            mergeDrawableStates(drawableState, CHECKED_STATE_SET)
        }
        return drawableState
    }

    fun setIconTintList(tintList: ColorStateList?) {
        mIconTintList = tintList
        if (mItemData != null) {
            setIcon(mItemData!!.icon)
        }
    }

    fun setTextAppearance(context: Context?, textAppearance: Int) {
        mTextView.setTextAppearance(context, textAppearance)
    }

    fun setTextColor(colors: ColorStateList?) {
        mTextView.setTextColor(colors)
    }

    companion object {
        private val CHECKED_STATE_SET = intArrayOf(android.R.attr.state_checked)
    }
}