package myandroidtools.next.core.ui.navigation

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.LayoutRes
import androidx.annotation.StyleRes
import androidx.core.view.isEmpty
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R

/**
 * Презентер меню выдвижной панели: держит RecyclerView (NavigationMenuView),
 * адаптер с плоским списком [DrawerMenu.Entry] и контейнер заголовка.
 *
 * Заменяет прежнюю реализацию на MenuPresenter/MenuBuilder из внутренних
 * классов androidx.appcompat (см. комментарий к [DrawerMenu]).
 */
class NavigationMenuPresenter {
    private var mMenuView: NavigationMenuView? = null
    private var mHeaderLayout: LinearLayout? = null
    private var mAdapter: NavigationMenuAdapter? = null
    private var mLayoutInflater: LayoutInflater? = null

    private var mTextAppearance = 0
    private var mTextAppearanceSet = false
    private var mTextColor: ColorStateList? = null
    var itemTintList: ColorStateList? = null
        private set
    private var mItemBackground: Drawable? = null

    private var mPaddingTopDefault = 0
    private var mMenuPaddingBottomDefault = 0
    private var mInsetTop = 0
    private var mInsetLeft = 0
    private var mInsetRight = 0
    private var mInsetBottom = 0
    private var mHeaderInitLeft = 0
    private var mHeaderInitTop = 0
    private var mHeaderInitRight = 0
    private var mHeaderInitBottom = 0
    private var mHeaderPadCaptured = false

    /**
     * Колбэк клика по пункту. Возвращает true, если пункт можно отметить
     * (аналог значения, возвращаемого OnNavigationItemSelectedListener).
     */
    var itemClickListener: ((DrawerMenu.MenuItem) -> Boolean)? = null

    fun initForMenu(context: Context) {
        mLayoutInflater = LayoutInflater.from(context)
    }

    fun getMenuView(root: ViewGroup?): View? {
        if (mMenuView == null) {
            mMenuView = mLayoutInflater!!.inflate(
                R.layout.design_grid_navigation_menu, root, false
            ) as NavigationMenuView
            mMenuPaddingBottomDefault = mMenuView!!.paddingBottom
            mAdapter = NavigationMenuAdapter()
            mMenuView!!.setAdapter(mAdapter)

            mHeaderLayout = mLayoutInflater!!
                .inflate(
                    R.layout.design_grid_navigation_item_header,
                    mMenuView, false
                ) as LinearLayout
        }
        return mMenuView
    }

    /** Заменяет данные меню целиком (результат DrawerMenu.parse). */
    fun setEntries(entries: List<DrawerMenu.Entry>) {
        mAdapter!!.setEntries(entries)
    }

    fun setCheckedItem(item: DrawerMenu.MenuItem) {
        mAdapter!!.setCheckedItem(item)
    }

    fun setCheckedItem(itemId: Int) {
        mAdapter?.restoreCheckedItem(itemId)
    }

    fun saveState(): Bundle {
        val state = Bundle()
        state.putInt(STATE_CHECKED_ITEM, mAdapter?.checkedItemId ?: View.NO_ID)
        return state
    }

    fun restoreState(state: Bundle?) {
        if (state != null) {
            mAdapter?.restoreCheckedItem(state.getInt(STATE_CHECKED_ITEM, View.NO_ID))
        }
    }

    fun inflateHeaderView(@LayoutRes res: Int): View {
        val view = mLayoutInflater!!.inflate(res, mHeaderLayout, false)
        addHeaderView(view)
        return view
    }

    fun addHeaderView(view: View) {
        mHeaderLayout!!.addView(view)
        if (!mHeaderPadCaptured) {
            mHeaderInitLeft = view.paddingLeft
            mHeaderInitTop = view.paddingTop
            mHeaderInitRight = view.paddingRight
            mHeaderInitBottom = view.paddingBottom
            mHeaderPadCaptured = true
        }
        applyHeaderInsets()
        updateMenuViewPadding()
    }

    fun getHeaderView(index: Int = 0): View? = mHeaderLayout?.getChildAt(index)

    fun setItemIconTintList(tint: ColorStateList?) {
        this.itemTintList = tint
        mAdapter?.notifyDataSetChanged()
    }

    var itemTextColor: ColorStateList?
        get() = mTextColor
        set(textColor) {
            mTextColor = textColor
            mAdapter?.notifyDataSetChanged()
        }

    fun setItemTextAppearance(@StyleRes resId: Int) {
        mTextAppearance = resId
        mTextAppearanceSet = true
        mAdapter?.notifyDataSetChanged()
    }

    var itemBackground: Drawable?
        get() = mItemBackground
        set(itemBackground) {
            mItemBackground = itemBackground
            mAdapter?.notifyDataSetChanged()
        }

    fun setPaddingTopDefault(paddingTopDefault: Int) {
        if (mPaddingTopDefault != paddingTopDefault) {
            mPaddingTopDefault = paddingTopDefault
            updateMenuViewPadding()
        }
    }

    /**
     * Применяет системные отступы (статус-бар, вырез камеры, навигация) внутрь шапки и пунктов меню,
     * не сдвигая саму панель от левого края экрана.
     */
    fun applySystemInsets(top: Int, left: Int, right: Int, bottom: Int) {
        mInsetTop = top
        mInsetLeft = left
        mInsetRight = right
        mInsetBottom = bottom
        mPaddingTopDefault = top

        applyHeaderInsets()
        updateMenuViewPadding()
        updateMenuItemMargins()
    }

    private fun applyHeaderInsets() {
        val header = mHeaderLayout?.getChildAt(0) ?: return
        header.setPadding(
            mHeaderInitLeft + mInsetLeft,
            mHeaderInitTop + mInsetTop,
            mHeaderInitRight + mInsetRight,
            mHeaderInitBottom
        )
    }

    private fun updateMenuViewPadding() {
        val menuView = mMenuView ?: return
        val topPadding = if (mHeaderLayout?.isEmpty() != false) mPaddingTopDefault else 0
        menuView.setPadding(0, topPadding, 0, mMenuPaddingBottomDefault + mInsetBottom)
    }

    private fun updateMenuItemMargins() {
        val menuView = mMenuView ?: return
        for (i in 0 until menuView.childCount) {
            val child = menuView.getChildAt(i)
            if (child !== mHeaderLayout) {
                applyItemHorizontalMargins(child)
            }
        }
    }

    private fun applyItemHorizontalMargins(view: View) {
        val lp = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (lp.leftMargin != mInsetLeft || lp.rightMargin != mInsetRight) {
            lp.leftMargin = mInsetLeft
            lp.rightMargin = mInsetRight
            view.layoutParams = lp
        }
    }

    private abstract class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView)

    private class NormalViewHolder(
        inflater: LayoutInflater, parent: ViewGroup?,
        listener: View.OnClickListener?
    ) : ViewHolder(inflater.inflate(R.layout.design_grid_navigation_item, parent, false)) {
        init {
            itemView.setOnClickListener(listener)
        }
    }

    private class SubheaderViewHolder(inflater: LayoutInflater, parent: ViewGroup?) :
        ViewHolder(inflater.inflate(R.layout.design_grid_navigation_item_subheader, parent, false))

    private class SeparatorViewHolder(inflater: LayoutInflater, parent: ViewGroup?) :
        ViewHolder(inflater.inflate(R.layout.design_grid_navigation_item_separator, parent, false))

    private class HeaderViewHolder(itemView: View) : ViewHolder(itemView)

    private val mOnClickListener = View.OnClickListener { v ->
        val itemView = v as NavigationMenuItemView
        val item = itemView.itemData ?: return@OnClickListener
        val result = itemClickListener?.invoke(item) ?: false
        if (item.checkable && result) {
            setCheckedItem(item)
        }
    }

    /**
     * Адаптер плоского списка [DrawerMenu.Entry]. Отметка «single» — глобальная
     * (один отмеченный пункт на всё меню), как в прежней реализации.
     */
    private inner class NavigationMenuAdapter : RecyclerView.Adapter<ViewHolder>() {
        private var mItems: List<DrawerMenu.Entry> = ArrayList()
        private var mCheckedItem: DrawerMenu.MenuItem? = null

        fun setEntries(entries: List<DrawerMenu.Entry>) {
            mItems = entries
            mCheckedItem = null
            notifyDataSetChanged()
        }

        fun setCheckedItem(item: DrawerMenu.MenuItem) {
            if (mCheckedItem === item || !item.checkable) {
                return
            }
            mCheckedItem?.isChecked = false
            mCheckedItem = item
            item.isChecked = true
            notifyDataSetChanged()
        }

        fun restoreCheckedItem(itemId: Int) {
            if (itemId == View.NO_ID) return
            for (entry in mItems) {
                val item = (entry as? DrawerMenu.Entry.Item)?.item ?: continue
                if (item.itemId == itemId && item.checkable) {
                    setCheckedItem(item)
                    break
                }
            }
        }

        val checkedItemId: Int
            get() = mCheckedItem?.itemId ?: View.NO_ID

        override fun getItemId(position: Int): Long {
            return position.toLong()
        }

        override fun getItemCount(): Int {
            return mItems.size
        }

        override fun getItemViewType(position: Int): Int {
            return when (mItems[position]) {
                is DrawerMenu.Entry.Header -> VIEW_TYPE_HEADER
                is DrawerMenu.Entry.Subheader -> VIEW_TYPE_SUBHEADER
                is DrawerMenu.Entry.Separator -> VIEW_TYPE_SEPARATOR
                is DrawerMenu.Entry.Item -> VIEW_TYPE_NORMAL
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            return when (viewType) {
                VIEW_TYPE_NORMAL -> NormalViewHolder(
                    mLayoutInflater!!,
                    parent,
                    mOnClickListener
                )

                VIEW_TYPE_SUBHEADER -> SubheaderViewHolder(
                    mLayoutInflater!!,
                    parent
                )

                VIEW_TYPE_SEPARATOR -> SeparatorViewHolder(
                    mLayoutInflater!!,
                    parent
                )

                VIEW_TYPE_HEADER -> HeaderViewHolder(mHeaderLayout!!)
                else -> throw RuntimeException("Unknown view type.")
            }
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            if (holder !is HeaderViewHolder) {
                applyItemHorizontalMargins(holder.itemView)
            }
            when (val entry = mItems[position]) {
                is DrawerMenu.Entry.Header -> {}
                is DrawerMenu.Entry.Subheader -> {
                    (holder.itemView as TextView).text = entry.title
                }

                is DrawerMenu.Entry.Separator -> {
                    holder.itemView.setPadding(
                        0, entry.paddingTop, 0,
                        entry.paddingBottom
                    )
                }

                is DrawerMenu.Entry.Item -> {
                    val itemView = holder.itemView as NavigationMenuItemView
                    itemView.setIconTintList(itemTintList)
                    if (mTextAppearanceSet) {
                        itemView.setTextAppearance(itemView.context, mTextAppearance)
                    }
                    if (mTextColor != null) {
                        itemView.setTextColor(mTextColor)
                    }
                    itemView.setBackgroundDrawable(
                        if (mItemBackground != null) mItemBackground!!.constantState!!
                            .newDrawable() else null
                    )
                    itemView.initialize(entry.item)
                }
            }
        }

        override fun onViewRecycled(holder: ViewHolder) {
            if (holder is NormalViewHolder) {
                (holder.itemView as NavigationMenuItemView).recycle()
            }
        }
    }

    companion object {
        private const val STATE_CHECKED_ITEM = "android:menu:checked"
        private const val VIEW_TYPE_NORMAL = 0
        private const val VIEW_TYPE_SUBHEADER = 1
        private const val VIEW_TYPE_SEPARATOR = 2
        private const val VIEW_TYPE_HEADER = 3
    }
}

