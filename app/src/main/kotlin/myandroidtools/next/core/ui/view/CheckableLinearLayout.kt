package myandroidtools.next.core.ui.view

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.Checkable
import android.widget.LinearLayout

/**
 * LinearLayout, реализующий Checkable: позволяет ListView в режиме
 * CHOICE_MODE_SINGLE подсвечивать выбор на многострочных пунктах,
 * делегируя состояние первому дочернему Checkable (CheckedTextView).
 */
class CheckableLinearLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr), Checkable {

    private var checked = false

    override fun isChecked(): Boolean {
        return checked
    }

    override fun setChecked(checked: Boolean) {
        if (this.checked == checked) return
        this.checked = checked
        refreshDrawableState()
        delegateToChild(this)
    }

    override fun toggle() {
        isChecked = !checked
    }

    private fun delegateToChild(view: View) {
        if (view is Checkable && view !== this) {
            view.isChecked = checked
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                delegateToChild(view.getChildAt(i))
            }
        }
    }
}