package cn.wq.myandroidtoolspro.recyclerview.base

import android.os.Bundle
import android.util.Log
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.widget.Filterable
import androidx.appcompat.widget.SearchView
import androidx.core.view.MenuProvider
import androidx.lifecycle.Lifecycle
import cn.wq.myandroidtoolspro.R

open class SearchRecyclerListFragment : RecyclerListFragment(), SearchView.OnQueryTextListener {
    @JvmField
    protected var searchView: SearchView? = null
    private var searchMenuItem: MenuItem? = null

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
        val adapter = recyclerAdapter
        if (adapter is Filterable) {
            adapter.filter.filter(newText)
        }
        Log.e("wangqi", "search:$newText")
        return true
    }

    protected fun setSearchHint(hint: String?) {
        searchView?.queryHint = hint
    }

}
