package myandroidtools.next.core.ui.navigation

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.Gravity
import androidx.appcompat.widget.LinearLayoutCompat
import androidx.core.content.withStyledAttributes
import androidx.core.graphics.drawable.DrawableCompat
import myandroidtools.next.R


open class GridForegroundLinearLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : LinearLayoutCompat(context, attrs, defStyle) {
    private var mForeground: Drawable? = null

    private val mSelfBounds = Rect()

    private val mOverlayBounds = Rect()

    private var mForegroundGravity = Gravity.FILL

    protected var mForegroundInPadding: Boolean = true

    var mForegroundBoundsChanged: Boolean = false

    init {
        context.withStyledAttributes(
            attrs, R.styleable.GridForegroundLinearLayout,
            defStyle, 0
        ) {

            val d = getDrawable(R.styleable.GridForegroundLinearLayout_android_foreground)
            if (d != null) {
                foreground = d
            }

        }
    }

    override fun getForegroundGravity(): Int {
        return mForegroundGravity
    }


    override fun setForegroundGravity(foregroundGravity: Int) {
        var foregroundGravity = foregroundGravity
        if (mForegroundGravity != foregroundGravity) {
            if ((foregroundGravity and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK) == 0) {
                foregroundGravity = foregroundGravity or Gravity.START
            }

            if ((foregroundGravity and Gravity.VERTICAL_GRAVITY_MASK) == 0) {
                foregroundGravity = foregroundGravity or Gravity.TOP
            }

            mForegroundGravity = foregroundGravity

            if (mForegroundGravity == Gravity.FILL && mForeground != null) {
                val padding = Rect()
                mForeground!!.getPadding(padding)
            }

            requestLayout()
        }
    }

    override fun verifyDrawable(who: Drawable): Boolean {
        return super.verifyDrawable(who) || (who === mForeground)
    }

    override fun jumpDrawablesToCurrentState() {
        super.jumpDrawablesToCurrentState()
        if (mForeground != null) {
            DrawableCompat.jumpToCurrentState(mForeground!!)
        }
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        if (mForeground != null && mForeground!!.isStateful) {
            mForeground!!.setState(drawableState)
        }
    }


    override fun setForeground(drawable: Drawable?) {
        if (mForeground !== drawable) {
            if (mForeground != null) {
                mForeground!!.callback = null
                unscheduleDrawable(mForeground)
            }

            mForeground = drawable

            if (drawable != null) {
                setWillNotDraw(false)
                drawable.callback = this
                if (drawable.isStateful) {
                    drawable.setState(drawableState)
                }
                if (mForegroundGravity == Gravity.FILL) {
                    val padding = Rect()
                    drawable.getPadding(padding)
                }
            } else {
                setWillNotDraw(true)
            }
            requestLayout()
            invalidate()
        }
    }


    override fun getForeground(): Drawable? {
        return mForeground
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        mForegroundBoundsChanged = mForegroundBoundsChanged or changed
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        mForegroundBoundsChanged = true
    }

    override fun draw(canvas: Canvas) {
        super.draw(canvas)

        if (mForeground != null) {
            val foreground = mForeground

            if (mForegroundBoundsChanged) {
                mForegroundBoundsChanged = false
                val selfBounds = mSelfBounds
                val overlayBounds = mOverlayBounds

                val w = right - left
                val h = bottom - top

                if (mForegroundInPadding) {
                    selfBounds.set(0, 0, w, h)
                } else {
                    selfBounds.set(
                        getPaddingLeft(), paddingTop,
                        w - getPaddingRight(), h - paddingBottom
                    )
                }

                Gravity.apply(
                    mForegroundGravity, foreground!!.intrinsicWidth,
                    foreground.intrinsicHeight, selfBounds, overlayBounds
                )
                foreground.bounds = overlayBounds
            }

            foreground!!.draw(canvas)
        }
    }

    override fun drawableHotspotChanged(x: Float, y: Float) {
        super.drawableHotspotChanged(x, y)
        if (mForeground != null) {
            DrawableCompat.setHotspot(mForeground!!, x, y)
        }
    }
}