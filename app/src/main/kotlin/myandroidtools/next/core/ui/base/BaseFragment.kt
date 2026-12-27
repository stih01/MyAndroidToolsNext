package myandroidtools.next.core.ui.base

import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment

open class BaseFragment : Fragment() {
    private val toolbarDelegate = FragmentToolbarDelegate()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        toolbarDelegate.attach(this, view)
    }

    override fun onDestroyView() {
        toolbarDelegate.detach()
        super.onDestroyView()
    }

    protected fun initActionbar(iconType: Int, title: String?) {
        toolbarDelegate.initActionBar(view, iconType, title)
    }

    protected fun setToolbarLogo(packageName: String?) {
        toolbarDelegate.setToolbarLogo(view, packageName)
    }
}
