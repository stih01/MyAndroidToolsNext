package myandroidtools.next.core.ui.navigation

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.withTranslation
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import myandroidtools.next.R

open class ScrimInsetsFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {
    private val mInsetForeground: Drawable?

    private var mInsets: Rect? = null

    private val mTempRect = Rect()

    init {
        val a = context.obtainStyledAttributes(
            attrs,
            R.styleable.ScrimInsetsFrameLayout, defStyleAttr,
            R.style.Widget_Design_ScrimInsetsFrameLayout
        )
        mInsetForeground = a.getDrawable(R.styleable.ScrimInsetsFrameLayout_insetForeground)
        a.recycle()
        setWillNotDraw(true) // No need to draw until the insets are adjusted

        ViewCompat.setOnApplyWindowInsetsListener(
            this
        ) { _: View?, insets: WindowInsetsCompat? ->
            if (null == mInsets) {
                mInsets = Rect()
            }
            mInsets!!.set(
                insets!!.systemWindowInsetLeft,
                insets.systemWindowInsetTop,
                insets.systemWindowInsetRight,
                insets.systemWindowInsetBottom
            )
            onInsetsChanged(mInsets)
            setWillNotDraw(mInsets!!.isEmpty || mInsetForeground == null)
            ViewCompat.postInvalidateOnAnimation(this@ScrimInsetsFrameLayout)
            insets.consumeSystemWindowInsets()
        }
    }

    override fun draw(canvas: Canvas) {
        super.draw(canvas)

        val width = getWidth()
        val height = getHeight()
        if (mInsets != null && mInsetForeground != null) {
            canvas.withTranslation(scrollX.toFloat(), scrollY.toFloat()) {
                mTempRect.set(0, 0, width, mInsets!!.top)
                mInsetForeground.bounds = mTempRect
                mInsetForeground.draw(canvas)

                mTempRect.set(0, height - mInsets!!.bottom, width, height)
                mInsetForeground.bounds = mTempRect
                mInsetForeground.draw(canvas)

                mTempRect.set(0, mInsets!!.top, mInsets!!.left, height - mInsets!!.bottom)
                mInsetForeground.bounds = mTempRect
                mInsetForeground.draw(canvas)

                mTempRect.set(
                    width - mInsets!!.right,
                    mInsets!!.top,
                    width,
                    height - mInsets!!.bottom
                )
                mInsetForeground.bounds = mTempRect
                mInsetForeground.draw(canvas)

            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (mInsetForeground != null) {
            mInsetForeground.callback = this
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (mInsetForeground != null) {
            mInsetForeground.callback = null
        }
    }

    protected open fun onInsetsChanged(insets: Rect?) {
    }
}