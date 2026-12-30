package myandroidtools.next.core.ui.base

import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.widget.Filterable
import androidx.appcompat.widget.SearchView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import myandroidtools.next.R

/**
 * Единый делегат поиска в тулбаре: инфлейт меню, debounced фильтрация и очистка ссылок в `onDestroyView`.
 */
class SearchMenuHelper {
    var searchView: SearchView? = null
        private set
    private var searchMenuItem: MenuItem? = null
    private var searchDebounceJob: Job? = null
    private var pendingHint: String? = null

    fun onCreateMenu(
        menu: Menu,
        inflater: MenuInflater,
        defaultHint: String,
        listener: SearchView.OnQueryTextListener
    ) {
        inflater.inflate(R.menu.search, menu)
        searchMenuItem = menu.findItem(R.id.search)
        val sv = searchMenuItem?.actionView as? SearchView
        searchView = sv
        if (sv != null) {
            sv.queryHint = pendingHint ?: defaultHint
            sv.setOnQueryTextListener(listener)
        }
    }

    fun onQueryTextChange(
        newText: String?,
        adapter: Filterable?,
        lifecycleOwner: LifecycleOwner
    ): Boolean {
        if (adapter == null) return true
        val query = newText.orEmpty()
        searchDebounceJob?.cancel()
        if (query.isEmpty()) {
            adapter.filter.filter(query)
        } else {
            searchDebounceJob = lifecycleOwner.lifecycleScope.launch {
                delay(SEARCH_DEBOUNCE_MS)
                adapter.filter.filter(query)
            }
        }
        return true
    }

    fun setHint(hint: String?) {
        pendingHint = hint
        searchView?.queryHint = hint
    }

    fun expand() {
        val item = searchMenuItem
        if (item != null && !item.isActionViewExpanded) {
            item.expandActionView()
        }
    }

    fun detach() {
        searchDebounceJob?.cancel()
        searchDebounceJob = null
        // Снимаем слушатель до обнуления ссылок: иначе при сворачивании SearchView
        // в тулбаре (например, через OnBackInvokedCallback) onActionViewCollapsed()
        // вызовет onQueryTextChange("") уже после onDestroyView(), когда view == null.
        searchView?.setOnQueryTextListener(null)
        // Разрываем связь fragment -> MenuItem -> toolbar/menu, чтобы уничтоженное
        // View (MenuItemImpl -> MenuBuilder -> ActionMenuView -> Toolbar) не удерживалось.
        searchView = null
        searchMenuItem = null
    }

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 150L
    }
}
