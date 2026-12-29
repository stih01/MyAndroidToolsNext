package myandroidtools.next.core.ui.navigation

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.withStyledAttributes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.UiUtils
import kotlin.math.min

/**
 * NavigationView с сеткой иконок (форк GridNavigationView).
 * Работает поверх собственной мини-модели меню [DrawerMenu] — без внутренних
 * классов androidx.appcompat (см. комментарий к [DrawerMenu]).
 */
class GridNavigationView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {
    private val mPresenter = NavigationMenuPresenter()

    private var mListener: OnNavigationItemSelectedListener? = null
    private val mMaxWidth: Int
    private var mInsetStart = 0

    init {
        var maxWidth = 0
        var itemIconTint: ColorStateList? = null
        var itemTextColor: ColorStateList? = null
        var itemBackground: Drawable? = null
        var textAppearanceSet = false
        var textAppearance = 0

        mPresenter.itemClickListener = { item ->
            val result = mListener?.onNavigationItemSelected(item) ?: false
            if (item.checkable && result) {
                mPresenter.setCheckedItem(item)
            }
            result
        }

        context.withStyledAttributes(
            attrs, R.styleable.GridNavigationView, defStyleAttr,
            R.style.Widget_Design_NavigationView
        ) {
            setBackgroundDrawable(getDrawable(R.styleable.GridNavigationView_android_background))
            if (hasValue(R.styleable.GridNavigationView_elevation)) {
                ViewCompat.setElevation(
                    this@GridNavigationView, getDimensionPixelSize(
                        R.styleable.GridNavigationView_elevation, 0
                    ).toFloat()
                )
            }

            maxWidth = getDimensionPixelSize(R.styleable.GridNavigationView_android_maxWidth, 0)
            itemIconTint = if (hasValue(R.styleable.GridNavigationView_itemIconTint)) {
                getColorStateList(R.styleable.GridNavigationView_itemIconTint)
            } else {
                createDefaultColorStateList(android.R.attr.textColorSecondary)
            }

            if (hasValue(R.styleable.GridNavigationView_itemTextAppearance)) {
                textAppearance = getResourceId(R.styleable.GridNavigationView_itemTextAppearance, 0)
                textAppearanceSet = true
            }

            if (hasValue(R.styleable.GridNavigationView_itemTextColor)) {
                itemTextColor = getColorStateList(R.styleable.GridNavigationView_itemTextColor)
            }

            if (!textAppearanceSet && itemTextColor == null) {
                itemTextColor = createDefaultColorStateList(android.R.attr.textColorPrimary)
            }

            itemBackground = getDrawable(R.styleable.GridNavigationView_itemBackground)

            mPresenter.initForMenu(context)
            mPresenter.setItemIconTintList(itemIconTint)
            if (textAppearanceSet) {
                mPresenter.setItemTextAppearance(textAppearance)
            }
            mPresenter.itemTextColor = itemTextColor
            mPresenter.itemBackground = itemBackground
            addView(mPresenter.getMenuView(this@GridNavigationView))

            if (hasValue(R.styleable.GridNavigationView_menu)) {
                inflateMenu(getResourceId(R.styleable.GridNavigationView_menu, 0))
            }

            if (hasValue(R.styleable.GridNavigationView_headerLayout)) {
                inflateHeaderView(getResourceId(R.styleable.GridNavigationView_headerLayout, 0))
            }
        }

        mMaxWidth = maxWidth

        // Отступ сверху и по бокам применяем внутри шапки и пунктов, чтобы панель прилегала к краю экрана
        setPadding(0, 0, 0, 0)

        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
            val startInset = if (isRtl) bars.right else bars.left
            if (mInsetStart != startInset) {
                mInsetStart = startInset
                requestLayout()
            }
            mPresenter.applySystemInsets(
                top = bars.top,
                left = if (isRtl) 0 else bars.left,
                right = if (isRtl) bars.right else 0,
                bottom = bars.bottom
            )
            insets
        }
        UiUtils.requestApplyInsetsWhenAttached(this)
    }

    fun inflateMenu(resId: Int) {
        mPresenter.setEntries(DrawerMenu.parse(context, resId))
    }

    fun inflateHeaderView(res: Int) {
        mPresenter.inflateHeaderView(res)
    }

    fun getHeaderView(index: Int = 0): View? = mPresenter.getHeaderView(index)

    fun setNavigationItemSelectedListener(listener: OnNavigationItemSelectedListener?) {
        mListener = listener
    }

    fun setCheckedItem(itemId: Int) {
        mPresenter.setCheckedItem(itemId)
    }

    override fun onSaveInstanceState(): Parcelable {
        val superState = super.onSaveInstanceState()
        val state = SavedState(superState!!)
        state.menuState = mPresenter.saveState()
        return state
    }

    override fun onRestoreInstanceState(savedState: Parcelable?) {
        if (savedState !is SavedState) {
            super.onRestoreInstanceState(savedState)
            return
        }
        super.onRestoreInstanceState(savedState.superState)
        mPresenter.restoreState(savedState.menuState)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        var widthSpec = widthSpec
        val effectiveMaxWidth = if (mMaxWidth > 0) mMaxWidth + mInsetStart else 0
        when (MeasureSpec.getMode(widthSpec)) {
            MeasureSpec.EXACTLY -> {}
            MeasureSpec.AT_MOST -> widthSpec = MeasureSpec.makeMeasureSpec(
                min(MeasureSpec.getSize(widthSpec), effectiveMaxWidth), MeasureSpec.EXACTLY
            )

            MeasureSpec.UNSPECIFIED -> widthSpec =
                MeasureSpec.makeMeasureSpec(effectiveMaxWidth, MeasureSpec.EXACTLY)
        }

        super.onMeasure(widthSpec, heightSpec)
    }

    private fun createDefaultColorStateList(baseColorThemeAttr: Int): ColorStateList? {
        val value = TypedValue()
        if (!context.theme.resolveAttribute(baseColorThemeAttr, value, true)) {
            return null
        }


        val baseColor = AppCompatResources.getColorStateList(
            context, value.resourceId
        )

        if (!context.theme.resolveAttribute(
                R.attr.matTintTextColor,
                value, true
            )
        ) {
            return null
        }
        val colorPrimary = value.data
        val defaultColor = baseColor.defaultColor
        return ColorStateList(
            arrayOf<IntArray?>(
                DISABLED_STATE_SET,
                CHECKED_STATE_SET,
                EMPTY_STATE_SET
            ), intArrayOf(
                baseColor.getColorForState(DISABLED_STATE_SET, defaultColor),
                colorPrimary,
                defaultColor
            )
        )
    }


    interface OnNavigationItemSelectedListener {
        fun onNavigationItemSelected(item: DrawerMenu.MenuItem): Boolean
    }


    class SavedState : BaseSavedState {
        var menuState: Bundle? = null

        constructor(`in`: Parcel) : super(`in`) {
            menuState = `in`.readBundle(javaClass.classLoader)
        }

        constructor(superState: Parcelable) : super(superState)

        override fun writeToParcel(dest: Parcel, flags: Int) {
            super.writeToParcel(dest, flags)
            dest.writeBundle(menuState)
        }

        companion object {
            @JvmField
            val CREATOR: Parcelable.Creator<SavedState> = object : Parcelable.Creator<SavedState> {
                override fun createFromParcel(source: Parcel): SavedState {
                    return SavedState(source)
                }

                override fun newArray(size: Int): Array<SavedState?> {
                    return arrayOfNulls(size)
                }
            }
        }
    }

    companion object {
        private val CHECKED_STATE_SET = intArrayOf(android.R.attr.state_checked)
        private val DISABLED_STATE_SET = intArrayOf(-android.R.attr.state_enabled)
    }
}

