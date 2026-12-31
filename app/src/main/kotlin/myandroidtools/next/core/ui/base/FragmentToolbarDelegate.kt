package myandroidtools.next.core.ui.base

import android.view.View
import android.view.ViewStub
import androidx.appcompat.app.ActionBar
import androidx.appcompat.widget.Toolbar
import androidx.fragment.app.Fragment
import myandroidtools.next.R
import myandroidtools.next.core.ui.helper.ToolbarStyleHelper
import myandroidtools.next.core.ui.util.UiUtils

/**
 * Единый делегат тулбара для базовых фрагментов: подключение `ActionBar`,
 * опциональный инфлейт `ViewStub`, настройка заголовка/логотипа, отступы выреза/навигации и очистка ссылки в `onDestroyView`.
 */
internal class FragmentToolbarDelegate {
    private var actionBar: ActionBar? = null

    fun attach(fragment: Fragment, view: View) {
        val toolbar = view.findViewById<Toolbar?>(R.id.toolbar)
        actionBar = ToolbarStyleHelper.attachActionBar(fragment, toolbar)
        UiUtils.applyFragmentEdgeToEdgeInsets(view, toolbar)
    }

    fun inflateAndAttach(fragment: Fragment, view: View): Boolean {
        if (fragment.arguments?.getBoolean("ignoreToolbar") == true) {
            return false
        }
        view.findViewById<ViewStub>(R.id.view_stub).inflate()
        attach(fragment, view)
        return true
    }

    fun detach() {
        actionBar = null
    }

    fun initActionBar(view: View?, iconType: Int, title: String?) {
        ToolbarStyleHelper.initActionBar(
            actionBar,
            view?.findViewById(R.id.toolbar),
            iconType,
            title
        )
    }

    fun setToolbarLogo(view: View?, packageName: String?) {
        ToolbarStyleHelper.setToolbarLogo(
            actionBar,
            view?.findViewById(R.id.toolbar),
            packageName
        )
    }
}
