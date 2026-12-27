package myandroidtools.next.core.ui.base

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import myandroidtools.next.R
import myandroidtools.next.core.model.ComponentEntry
import myandroidtools.next.core.ui.list.MultiSelectionRecyclerListFragment

abstract class MultiSectionWithToolbarRecyclerFragment<T : ComponentEntry>
    : MultiSelectionRecyclerListFragment<T>() {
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

        if (!toolbarDelegate.inflateAndAttach(this, view)) {
            return
        }

        // Если это дочерний фрагмент — заголовок устанавливает родительский
        val args = arguments
        if (args != null && !args.getBoolean("part")) {
            initActionbar(args.getString("title"))
        }
    }

    override fun onDestroyView() {
        toolbarDelegate.detach()
        super.onDestroyView()
    }

    protected fun initActionbar(title: String?) {
        toolbarDelegate.initActionBar(view, 1, title)
    }

    protected fun setToolbarLogo(packageName: String?) {
        toolbarDelegate.setToolbarLogo(view, packageName)
    }

    override fun onDestroy() {
        super.onDestroy()
        closeActionMode() // иначе при переходе в drawer на другой экран actionMode не закроется
    }
}
