package myandroidtools.next.core.ui.base

import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.widget.Filterable
import androidx.appcompat.widget.SearchView
import androidx.core.view.MenuProvider
import androidx.lifecycle.Lifecycle
import myandroidtools.next.R

open class SearchWithToolbarRecyclerFragment : RecyclerWithToolbarFragment(),
    SearchView.OnQueryTextListener, MenuProvider {
    private val searchMenuHelper = SearchMenuHelper()

    protected val searchView: SearchView?
        get() = searchMenuHelper.searchView

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setEmptyText(getString(R.string.empty))
        requireActivity().addMenuProvider(this, getViewLifecycleOwner(), Lifecycle.State.RESUMED)
    }

    override fun onDestroyView() {
        searchMenuHelper.detach()
        super.onDestroyView()
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        searchMenuHelper.onCreateMenu(
            menu,
            inflater,
            getString(R.string.hint_app_search),
            this
        )
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean = false

    override fun onQueryTextSubmit(query: String?): Boolean = true

    override fun onQueryTextChange(newText: String?): Boolean {
        if (view == null) return true
        return searchMenuHelper.onQueryTextChange(
            newText,
            recyclerAdapter as? Filterable,
            viewLifecycleOwner
        )
    }

    protected fun setSearchHint(hint: String?) {
        searchMenuHelper.setHint(hint)
    }

    protected fun expandSearchView() {
        searchMenuHelper.expand()
    }
}
