package myandroidtools.next.core.ui.base

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import myandroidtools.next.R

open class RecyclerWithToolbarFragment : RecyclerListFragment() {
    private val toolbarDelegate = FragmentToolbarDelegate()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.recycler_with_toolbar_list_fragment, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        toolbarDelegate.inflateAndAttach(this, view)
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
