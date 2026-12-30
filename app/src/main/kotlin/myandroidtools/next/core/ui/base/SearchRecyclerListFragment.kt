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

open class SearchRecyclerListFragment : RecyclerListFragment(), SearchView.OnQueryTextListener {
    private val searchMenuHelper = SearchMenuHelper()

    protected val searchView: SearchView?
        get() = searchMenuHelper.searchView

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setEmptyText(getString(R.string.empty))

        // Регистрируем MenuProvider с привязкой к жизненному циклу представления
        requireActivity().addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                searchMenuHelper.onCreateMenu(
                    menu,
                    menuInflater,
                    getString(R.string.hint_app_search),
                    this@SearchRecyclerListFragment
                )
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean = false
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)
    }

    override fun onDestroyView() {
        searchMenuHelper.detach()
        super.onDestroyView()
    }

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
}
