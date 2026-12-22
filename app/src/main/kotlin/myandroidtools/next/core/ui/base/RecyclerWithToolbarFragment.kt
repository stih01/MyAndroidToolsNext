package myandroidtools.next.core.ui.base

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import androidx.appcompat.app.ActionBar
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.ToolbarStyleHelper

open class RecyclerWithToolbarFragment : RecyclerListFragment() {
    private var mActionBar: ActionBar? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.recycler_with_toolbar_list_fragment, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val args = arguments
        if (args != null && args.getBoolean("ignoreToolbar")) {
            return
        }

        val viewStub = view.findViewById<ViewStub>(R.id.view_stub)
        viewStub.inflate()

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
        private const val TAG = "RecyclerWithToolbarFragment"
    }
}
