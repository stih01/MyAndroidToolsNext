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
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import myandroidtools.next.R

open class SearchRecyclerListFragment : RecyclerListFragment(), SearchView.OnQueryTextListener {
    @JvmField
    protected var searchView: SearchView? = null
    private var searchMenuItem: MenuItem? = null
    private var searchDebounceJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setEmptyText(getString(R.string.empty))

        // Регистрируем MenuProvider с привязкой к жизненному циклу представления
        requireActivity().addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                menuInflater.inflate(R.menu.search, menu)

                searchMenuItem = menu.findItem(R.id.search)
                if (searchMenuItem == null) {
                    return
                }
                searchView = searchMenuItem!!.actionView as? SearchView
                if (searchView == null) {
                    return
                }
                searchView!!.queryHint = getString(R.string.hint_app_search)
                searchView!!.setOnQueryTextListener(this@SearchRecyclerListFragment)
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                // Обработка выбора пунктов меню, если необходимо
                return false
            }
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)
    }

    override fun onDestroyView() {
        searchDebounceJob?.cancel()
        searchDebounceJob = null
        // Разрываем связь fragment -> MenuItem -> toolbar/menu, иначе уничтоженное View
        // жило бы (MenuItemImpl -> MenuBuilder -> ActionMenuView -> Toolbar -> корневой View).
        searchView = null
        searchMenuItem = null
        super.onDestroyView()
    }

    override fun onQueryTextSubmit(query: String?): Boolean {
        return true
    }

    override fun onQueryTextChange(newText: String?): Boolean {
        val adapter = recyclerAdapter as? Filterable ?: return true
        val query = newText.orEmpty()
        searchDebounceJob?.cancel()
        if (query.isEmpty()) {
            adapter.filter.filter(query)
        } else {
            searchDebounceJob = viewLifecycleOwner.lifecycleScope.launch {
                delay(SEARCH_DEBOUNCE_MS)
                adapter.filter.filter(query)
            }
        }
        return true
    }

    protected fun setSearchHint(hint: String?) {
        searchView?.queryHint = hint
    }

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 150L
    }

}
