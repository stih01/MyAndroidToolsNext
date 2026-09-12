package cn.wq.myandroidtoolspro.recyclerview.toolbar

import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.widget.Filterable
import androidx.appcompat.widget.SearchView
import androidx.core.view.MenuProvider
import androidx.lifecycle.Lifecycle
import cn.wq.myandroidtoolspro.R

open class SearchWithToolbarRecyclerFragment : RecyclerWithToolbarFragment(),
    SearchView.OnQueryTextListener, MenuProvider {
    protected var searchView: SearchView? = null
    private var searchMenuItem: MenuItem? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setEmptyText(getString(R.string.empty))
        requireActivity().addMenuProvider(this, getViewLifecycleOwner(), Lifecycle.State.RESUMED)
    }

    override fun onDestroyView() {
        // Разрываем связь fragment -> MenuItem -> toolbar/menu, чтобы уничтоженное
        // View (MenuItemImpl -> MenuBuilder -> ActionMenuView -> Toolbar) не удерживалось.
        searchView = null
        searchMenuItem = null
        super.onDestroyView()
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        inflater.inflate(R.menu.search, menu)

        searchMenuItem = menu.findItem(R.id.search)
        searchView = searchMenuItem!!.actionView as SearchView?
        if (searchView != null) {
            searchView!!.setQueryHint(getString(R.string.hint_app_search))
            searchView!!.setOnQueryTextListener(this)
        }
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        return false
    }

    override fun onQueryTextSubmit(query: String?): Boolean {
        return true
    }

    override fun onQueryTextChange(newText: String?): Boolean {
        val adapter = recyclerAdapter
        if ((adapter is Filterable)) {
            (adapter as Filterable).filter.filter(newText)
        }
        return true
    }

    protected fun setSearchHint(hint: String?) {
        if (searchView != null) {
            searchView!!.setQueryHint(hint)
        }
    }

    protected fun expandSearchView() {
        if (searchMenuItem != null && !searchMenuItem!!.isActionViewExpanded) {
            searchMenuItem!!.expandActionView()
        }
    }
}
