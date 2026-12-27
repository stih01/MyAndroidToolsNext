package myandroidtools.next.feature.apps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import androidx.core.view.MenuProvider
import androidx.lifecycle.Lifecycle
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import myandroidtools.next.R
import myandroidtools.next.core.system.ApkIconLoader
import myandroidtools.next.core.ui.base.SearchRecyclerListFragment
import myandroidtools.next.core.ui.dialog.SortDialogFragment
import myandroidtools.next.feature.apps.AppManageParentFragment.FragmentSelectListener

/**
 * Общая база для вкладок управления приложениями («Включённые», «Отключённые»,
 * «Удалённые системные»): хранение контекста, меню сортировки и подписка на `ACTION_APP_SORT`.
 */
abstract class BaseAppManageListFragment : SearchRecyclerListFragment(), FragmentSelectListener {
    protected val mIconLoader = ApkIconLoader.instance
    protected var mContext: Context? = null
    private var mChangeReceiver: BroadcastReceiver? = null

    protected abstract val sortArrayRes: Int
    protected abstract val sortPrefKey: String
    protected abstract val sortDefaultValue: Int

    protected abstract fun onAppListChanged()

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onDetach() {
        mContext = null
        super.onDetach()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                val menuItem = menu.add(0, R.id.menu_sort_id, 0, R.string.sort_by)
                menuItem.setIcon(R.drawable.ic_sort_white)
                menuItem.setShowAsAction(
                    MenuItem.SHOW_AS_ACTION_IF_ROOM
                            or MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW
                )
                setSearchHint(getString(R.string.hint_app_manage_search))
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                if (menuItem.itemId == R.id.menu_sort_id) {
                    searchView?.let { sv ->
                        sv.setQuery("", false)
                        sv.clearFocus()
                    }
                    SortDialogFragment.newInstance(
                        sortArrayRes,
                        sortPrefKey,
                        sortDefaultValue,
                        AppForManageRecyclerFragment.ACTION_APP_SORT
                    ).show(childFragmentManager, "sort")
                    return true
                }
                return false
            }
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)
    }

    override fun onStart() {
        super.onStart()
        val receiver = mChangeReceiver ?: object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent) {
                if (AppForManageRecyclerFragment.ACTION_APP_SORT == intent.action) {
                    onAppListChanged()
                }
            }
        }.also { mChangeReceiver = it }
        // Регистрируем в onStart (симметрично onStop): соседние вкладки в
        // ViewPager находятся в STARTED, поэтому списки обновятся сразу после
        // операций над пакетами/сортировкой в другой вкладке.
        mContext?.let { ctx ->
            LocalBroadcastManager.getInstance(ctx).registerReceiver(
                receiver,
                IntentFilter(AppForManageRecyclerFragment.ACTION_APP_SORT)
            )
        }
    }

    override fun onStop() {
        super.onStop()
        val receiver = mChangeReceiver ?: return
        mContext?.let { ctx ->
            LocalBroadcastManager.getInstance(ctx).unregisterReceiver(receiver)
        }
    }
}
