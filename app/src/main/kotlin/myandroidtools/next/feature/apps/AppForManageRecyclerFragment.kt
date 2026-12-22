package myandroidtools.next.feature.apps

import android.Manifest
import android.app.Activity
import androidx.appcompat.app.AlertDialog
import android.app.AppOpsManager
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Filter
import android.widget.Filterable
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.edit
import androidx.core.database.sqlite.transaction
import androidx.core.view.MenuProvider
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.MatApp
import myandroidtools.next.R
import myandroidtools.next.core.system.ApkIconLoader
import myandroidtools.next.core.data.DBHelper.Companion.getInstance
import myandroidtools.next.core.ui.list.ListQueryFilter
import myandroidtools.next.core.ui.base.SearchRecyclerListFragment
import myandroidtools.next.feature.apps.AppManageParentFragment.FragmentSelectListener
import myandroidtools.next.feature.runtime.current.FloatingPermissionDialogFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppForManageRecyclerFragment : SearchRecyclerListFragment(), FragmentSelectListener {
    private val mIconLoader = ApkIconLoader.instance
    private var mAdapter: AppAdapter? = null
    private var isDisabled = false
    private var clicked_pos = 0
    private var mChangeReceiver: ChangeReceiver? = null
    private var mContext: Context? = null
    private var queryBefore: CharSequence? = null

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val args = arguments
        if (args != null) {
            isDisabled = args.getBoolean("isDisabled")
        }
    }

    override fun onSelected() {
        queryBefore = null
        // Переиспользуем уже созданный адаптер при обновлении, чтобы список
        // не сбрасывался в пустоту: включение/выключение приложения и смена
        // сорта посылают ACTION_PACKAGE_CHANGED -> reloadCache -> onSelected,
        // а без пересоздания адаптера и startLoadApps(false) не будет вспышки
        // setListShown(false). DiffUtil в setList плавно анимирует реальные
        // изменения и является no-op, если данные не менялись.
        if (mAdapter == null) {
            mAdapter = AppAdapter(mContext)
            startLoadApps(true)
        } else {
            startLoadApps(false)
        }
    }

    private fun startLoadApps(showLoading: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            setHasOptionsMenu(false)
            if (showLoading || mAdapter == null || mAdapter!!.itemCount == 0) {
                setListShown(shown = false, animate = true)
            }
            try {
                val result = withContext(Dispatchers.IO) { loadAppsFromDb() }
                mAdapter!!.setList(result)
                if (recyclerAdapter == null) {
                    setAdapter(mAdapter)
                }
                setListShown(true, isResumed)
                setHasOptionsMenu(true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load apps failed", e)
                setListShown(shown = true, animate = true)
                setHasOptionsMenu(true)
            }
        }
    }

    private fun loadAppsFromDb(): MutableList<LocalAppEntry?> {
        val db = getInstance(mContext?.applicationContext).readableDatabase
        db.transaction {
            val sp = MatApp.getPrefs(mContext!!)
            val sortType = sp.getInt("sort_app", 1)
            val result: MutableList<LocalAppEntry?> = ArrayList()

            val query = StringBuilder()
            if (sortType == 0) {
                query.append("SELECT a.appName,a.packageName,a.time from app_manage as a WHERE a.enabled=")
                    .append(if (isDisabled) "0" else "1")
                    .append(" AND a.packageName not in (SELECT b.packageName FROM uninstalled as b) ORDER BY appName asc")
            } else if (sortType == 2) {
                query.append("SELECT a.appName,a.packageName,a.time from app_manage AS a LEFT JOIN app_history AS b ON a.packageName=b.packageName ")
                    .append(" WHERE a.packageName not in (SELECT c.packageName FROM uninstalled as c) AND ")
                if (isDisabled) {
                    query.append("a.enabled=0 ORDER BY COALESCE(b.d_time,b.e_time,a.time) DESC,a.time DESC")
                } else {
                    query.append("a.enabled=1 ORDER BY COALESCE(b.e_time,b.d_time,a.time) DESC,a.time DESC")
                }
            } else {
                query.append("SELECT a.appName,a.packageName,a.time from app_manage a ")
                    .append(" WHERE a.packageName not in (SELECT c.packageName FROM uninstalled as c) AND ")
                if (isDisabled) {
                    query.append("a.enabled=0 ORDER BY a.time DESC")
                } else {
                    query.append("a.enabled=1 ORDER BY a.time DESC")
                }
            }

            rawQuery(query.toString(), null).use { c ->
                val nameIndex = c.getColumnIndex("appName")
                val pkgIndex = c.getColumnIndex("packageName")
                val timeIndex = c.getColumnIndex("time")
                while (c.moveToNext()) {
                    val entry = LocalAppEntry()
                    entry.label = c.getString(nameIndex)
                    entry.packageName = c.getString(pkgIndex)
                    entry.time = c.getLong(timeIndex)
                    result.add(entry)
                }
            }
            return result
        }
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

                if (searchView != null && !TextUtils.isEmpty(searchView!!.query)) {
                    queryBefore = searchView!!.query
                }
                setSearchHint(getString(R.string.hint_app_manage_search))
            }

            override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                if (menuItem.itemId == R.id.menu_sort_id) {
                    if (searchView != null) {
                        searchView!!.setQuery("", false)
                        searchView!!.clearFocus()
                    }
                    val dialog = SortDialogFragment()
                    dialog.show(getChildFragmentManager(), "sort")
                    return true
                }
                return false
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED)
    }


    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 0) {
            if (resultCode == Activity.RESULT_OK) {
                mAdapter?.delete(clicked_pos)
                if (data != null && data.getBooleanExtra("isDisabled", false)) {
                    val pkg = data.getStringExtra("packageName") ?: return
                    val ctx = mContext ?: context ?: return
                    val startIntent = ctx.packageManager.getLaunchIntentForPackage(pkg)
                    if (startIntent != null) {
                        try {
                            startActivity(startIntent)
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to start enabled package $pkg", e)
                            Toast.makeText(ctx, R.string.operation_failed, Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        Toast.makeText(ctx, R.string.operation_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            } else if (resultCode == Activity.RESULT_FIRST_USER) {
                mAdapter?.delete(clicked_pos)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (mChangeReceiver == null) {
            mChangeReceiver = ChangeReceiver()
        }
        // Регистрируем в onStart (симметрично onStop): соседние вкладки в
        // ViewPager находятся в STARTED, поэтому списки «Включённые»/«Отключённые»
        // обновятся сразу после восстановления/изменения пакета в другой вкладке.
        val filter = IntentFilter()
        filter.addAction(AppForManageRecyclerFragment.ACTION_APP_SORT)
        LocalBroadcastManager.getInstance(mContext!!).registerReceiver(mChangeReceiver!!, filter)
    }

    override fun onStop() {
        super.onStop()
        if (mChangeReceiver != null) {
            LocalBroadcastManager.getInstance(mContext!!).unregisterReceiver(mChangeReceiver!!)
        }
    }

    fun clearSearchViewFocus() {
        if (searchView != null && !TextUtils.isEmpty(searchView!!.query)) {
            searchView!!.clearFocus()
        }
    }

    private fun checkUsageStatForO(): Boolean {
        val appOpsManager =
            mContext!!.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager? ?: return false
        val mode = appOpsManager.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            mContext!!.getPackageName()
        )
        return if (mode == AppOpsManager.MODE_DEFAULT) {
            mContext!!.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
        } else {
            mode == AppOpsManager.MODE_ALLOWED
        }
    }

    class SortDialogFragment : DialogFragment() {
        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            val sp = MatApp.getPrefs(requireContext())
            return AlertDialog.Builder(requireContext())
                .setTitle(R.string.sort_by)
                .setSingleChoiceItems(
                    R.array.sort_app, sp.getInt("sort_app", 1)
                ) { dialog: DialogInterface?, which: Int ->
                    sp.edit { putInt("sort_app", which) }
                    LocalBroadcastManager.getInstance(requireContext())
                        .sendBroadcast(Intent(AppForManageRecyclerFragment.ACTION_APP_SORT))
                    dialog!!.dismiss()
                }
                .setNegativeButton(R.string.cancel, null)
                .create()
        }
    }

    private class LocalAppEntry {
        var label: String? = null
        var packageName: String? = null
        var time: Long = 0
    }

    private inner class ChangeReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent) {
            val action = intent.action
            if (AppForManageRecyclerFragment.ACTION_APP_SORT == action) {
                if (mAdapter != null) {
                    startLoadApps(false)
                }
            }
        }
    }

    private inner class AppAdapter(private val context: Context?) :
        RecyclerView.Adapter<VHolder?>(), Filterable {
        private val mLock = Any()
        private var list: MutableList<LocalAppEntry>?
        private var originalData: MutableList<LocalAppEntry>? = null
        private var mFilter: AppFilter? = null

        init {
            this.list = ArrayList()
        }

        fun setList(newList: MutableList<LocalAppEntry?>?) {
            val oldList = ArrayList<LocalAppEntry>(this.list!!)
            this.list!!.clear()
            if (newList != null) {
                this.list!!.addAll(newList.filterNotNull())
            }
            val newListRef = this.list!!
            synchronized(mLock) {
                originalData = null
            }
            // DiffUtil вместо notifyDataSetChanged: после оптимистичного mAdapter.delete()
            // in-memory список уже без строки, а loadAppsFromDb() читает ту же БД — diff
            // пустой (no-op), перебиндов нет и «скачка» при soft-delete нет. При смене
            // сорта DiffUtil плавно анимирует только перестановку.
            DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize(): Int = oldList.size
                override fun getNewListSize(): Int = newListRef.size
                override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                    oldList[oldItemPosition].packageName == newListRef[newItemPosition].packageName

                override fun areContentsTheSame(
                    oldItemPosition: Int,
                    newItemPosition: Int
                ): Boolean {
                    val o = oldList[oldItemPosition]
                    val n = newListRef[newItemPosition]
                    return o.label == n.label &&
                            o.packageName == n.packageName &&
                            o.time == n.time
                }
            }).dispatchUpdatesTo(this)
        }

        fun delete(position: Int) {
            if (list != null && position >= 0 && position < list!!.size) {
                val entry = list!!.removeAt(position)
                notifyItemRemoved(position)
                synchronized(mLock) {
                    if (originalData != null) {
                        originalData!!.remove(entry)
                    }
                }
            }
        }

        fun getItem(position: Int): Any {
            return list!![position]
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VHolder {
            return VHolder(
                LayoutInflater.from(context).inflate(
                    R.layout.item_app_manage_list, parent, false
                )
            )
        }

        override fun onBindViewHolder(holder: VHolder, position: Int) {
            val entry = list!![position]
            mIconLoader.load(mContext, entry.packageName, holder.icon)
            holder.label.text = entry.label
            holder.packageName.text = entry.packageName
        }

        override fun getItemCount(): Int {
            return list!!.size
        }

        override fun getFilter(): Filter {
            if (mFilter == null) {
                mFilter = AppFilter()
            }
            return mFilter!!
        }

        private inner class AppFilter : Filter() {
            override fun publishResults(constraint: CharSequence?, results: FilterResults) {
                list = results.values as MutableList<LocalAppEntry>?
                notifyDataSetChanged()
            }

            override fun performFiltering(constraint: CharSequence?): FilterResults {
                // Снимок под lock'ом: защищает от setData(), обнуляющего originalData
                // параллельно с фильтрацией (фильтрация — на фоновом потоке).
                val snapshot: MutableList<LocalAppEntry>
                synchronized(mLock) {
                    if (originalData == null) {
                        originalData = ArrayList(list)
                    }
                    snapshot = ArrayList(originalData!!)
                }
                return ListQueryFilter.filter(snapshot, constraint) { entry, query ->
                    ListQueryFilter.matchesAppEntry(entry.label, entry.packageName, query)
                }.let { filtered ->
                    FilterResults().apply {
                        values = filtered
                        count = filtered.size
                    }
                }
            }
        }
    }

    private inner class VHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val icon: ImageView? = itemView.findViewById(R.id.icon)
        val label: TextView = itemView.findViewById(R.id.label)
        val packageName: TextView = itemView.findViewById(R.id.packageName)

        init {

            itemView.setOnClickListener { _ ->
                if (!checkUsageStatForO()) {
                    FloatingPermissionDialogFragment.newInstance(
                        getString(R.string.usage_permission_hint),
                        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                    )
                        .show(getChildFragmentManager(), "permission")
                    return@setOnClickListener
                }
                clicked_pos = layoutPosition
                val entry: LocalAppEntry = mAdapter!!.getItem(clicked_pos) as LocalAppEntry

                if (searchView != null) {
                    queryBefore = searchView!!.query
                }

                val dialog = HandleDialogFragment()
                dialog.setTargetFragment(this@AppForManageRecyclerFragment, 0)
                val args = Bundle()
                args.putString("label", entry.label)
                args.putString("packageName", entry.packageName)
                args.putLong("time", entry.time)
                args.putBoolean("isDisabled", isDisabled)
                dialog.setArguments(args)
                try {
                    if (activity != null && !requireActivity().isFinishing) {
                        dialog.show(getParentFragmentManager(), "dialog")
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    companion object {
        const val ACTION_APP_SORT: String = "myandroidtools.next.action_app_sort"
        private const val TAG = "AppForManageRecyclerFra"

        @JvmStatic
        fun newInstance(isDisabled: Boolean): AppForManageRecyclerFragment {
            val fragment = AppForManageRecyclerFragment()
            val args = Bundle()
            args.putBoolean("isDisabled", isDisabled)
            fragment.setArguments(args)
            return fragment
        }
    }
}
