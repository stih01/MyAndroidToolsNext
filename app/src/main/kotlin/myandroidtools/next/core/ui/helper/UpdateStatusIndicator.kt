package myandroidtools.next.core.ui.helper

import myandroidtools.next.core.ui.util.UiUtils
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import myandroidtools.next.R
import myandroidtools.next.core.system.UpdateCheckerHelper.UpdateIndicatorState

/**
 * Отрисовка контурного индикатора статуса обновления рядом с версией приложения:
 * - в цветной шапке шторки (`onHeader = true`) — белые/янтарные цвета для контраста с `#178270` / `#1E79A8`;
 * - в карточке «О приложении» (`onHeader = false`) — семантические цвета светлой и тёмной тем.
 */
object UpdateStatusIndicator {
    private const val SPIN_DURATION_MS = 1000L

    fun bind(
        view: ImageView?,
        state: UpdateIndicatorState,
        onHeader: Boolean
    ) {
        if (view == null) return
        val ctx = view.context
        val isDark = UiUtils.isSystemNightMode(ctx)

        stopSpin(view)

        when (state) {
            UpdateIndicatorState.None -> {
                view.visibility = View.GONE
                view.contentDescription = null
            }

            UpdateIndicatorState.Checking -> {
                view.setImageResource(R.drawable.ic_update_status_checking)
                val color = if (onHeader) {
                    Color.WHITE
                } else {
                    UiUtils.getColorFromAttr(ctx, R.attr.matAccentColor)
                }
                ImageViewCompat.setImageTintList(view, ColorStateList.valueOf(color))
                view.contentDescription = ctx.getString(R.string.update_status_checking)
                view.visibility = View.VISIBLE
                startSpin(view)
            }

            UpdateIndicatorState.UpToDate -> {
                view.setImageResource(R.drawable.ic_update_status_up_to_date)
                val color = if (onHeader) {
                    Color.WHITE
                } else {
                    ContextCompat.getColor(
                        ctx,
                        if (isDark) R.color.status_active_dark else R.color.status_active_light
                    )
                }
                ImageViewCompat.setImageTintList(view, ColorStateList.valueOf(color))
                view.contentDescription = ctx.getString(R.string.update_status_up_to_date)
                view.visibility = View.VISIBLE
            }

            is UpdateIndicatorState.Available -> {
                view.setImageResource(R.drawable.ic_update_status_available)
                val color = if (onHeader) {
                    ContextCompat.getColor(ctx, R.color.status_update_dark)
                } else {
                    ContextCompat.getColor(
                        ctx,
                        if (isDark) R.color.status_update_dark else R.color.status_update_light
                    )
                }
                ImageViewCompat.setImageTintList(view, ColorStateList.valueOf(color))
                view.contentDescription = ctx.getString(R.string.update_status_available)
                view.visibility = View.VISIBLE
            }
        }
    }

    private fun startSpin(view: ImageView) {
        val animator = ObjectAnimator.ofFloat(view, View.ROTATION, 0f, 360f).apply {
            duration = SPIN_DURATION_MS
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
        }
        view.tag = animator
        animator.start()
        view.addOnAttachStateChangeListener(DetachStopper)
    }

    private fun stopSpin(view: ImageView) {
        view.removeOnAttachStateChangeListener(DetachStopper)
        (view.tag as? ObjectAnimator)?.cancel()
        view.tag = null
        view.rotation = 0f
    }

    private object DetachStopper : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit

        override fun onViewDetachedFromWindow(v: View) {
            (v.tag as? ObjectAnimator)?.cancel()
            v.tag = null
            v.rotation = 0f
            v.removeOnAttachStateChangeListener(this)
        }
    }
}
