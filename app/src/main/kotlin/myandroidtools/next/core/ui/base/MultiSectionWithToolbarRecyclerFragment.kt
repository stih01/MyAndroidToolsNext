package myandroidtools.next.core.ui.base

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import androidx.appcompat.app.ActionBar
import myandroidtools.next.R
import myandroidtools.next.core.ui.theme.ToolbarStyleHelper
import myandroidtools.next.core.model.ComponentEntry
import myandroidtools.next.core.ui.list.MultiSelectionRecyclerListFragment

abstract class MultiSectionWithToolbarRecyclerFragment<T : ComponentEntry>
    : MultiSelectionRecyclerListFragment<T>() {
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

        // Если это дочерний фрагмент — заголовок устанавливает родительский
        if (args != null && !args.getBoolean("part")) {
            initActionbar(args.getString("title"))
        }
    }

    override fun onDestroyView() {
        mActionBar = null
        super.onDestroyView()
    }

    protected fun initActionbar(title: String?) {
        ToolbarStyleHelper.initActionBar(
            mActionBar,
            view?.findViewById(R.id.toolbar),
            1,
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

    override fun onDestroy() {
        super.onDestroy()
        closeActionMode() // иначе при переходе в drawer на другой экран actionMode не закроется
    }

    companion object {
        private const val TAG = "MultiSectionWithToolbarRecyclerFragment"
    }
}
