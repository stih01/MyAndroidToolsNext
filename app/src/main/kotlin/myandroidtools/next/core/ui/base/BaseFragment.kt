package myandroidtools.next.core.ui.base

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.ActionBar
import androidx.fragment.app.Fragment
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.ToolbarStyleHelper

open class BaseFragment : Fragment() {
    private var mActionBar: ActionBar? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        mActionBar = ToolbarStyleHelper.attachActionBar(this, view.findViewById(R.id.toolbar))
    }

    override fun onDestroyView() {
        mActionBar = null
        super.onDestroyView()
    }

    protected fun initActionbar(iconType: Int, title: String?) {
        ToolbarStyleHelper.initActionBar(
            mActionBar,
            view?.findViewById(R.id.toolbar),
            iconType,
            title
        )
    }

    protected fun setToolbarLogo(packageName: String?) {
        ToolbarStyleHelper.setToolbarLogo(
            mActionBar,
            view?.findViewById(R.id.toolbar),
            packageName
        )
    }

    companion object {
        private const val TAG = "BaseFragment"
    }
}
