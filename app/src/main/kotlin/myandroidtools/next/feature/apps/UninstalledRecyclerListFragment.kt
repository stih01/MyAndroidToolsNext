package myandroidtools.next.feature.apps

import androidx.appcompat.app.AlertDialog
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.feature.components.ComponentInspector
import java.io.File

class UninstalledRecyclerListFragment : SearchRecyclerListFragment(), FragmentSelectListener {
    private val mIconLoader = ApkIconLoader.instance
    private var mAdapter: UninstallAdapter? = null
    private var mContext: Context? = null
    private var mChangeReceiver: ChangeReceiver? = null

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onSelected() {
        // Переиспользуем уже созданный адаптер при обновлении, чтобы список
        // не сбрасывался в пустоту: восстановление/событие PackageManager
        // должно плавно подменять данные через addData(), как это делает
        // стартовый путь startLoadApps(false) во вкладке «Включённые».
        if (mAdapter == null) {
            mAdapter = UninstallAdapter(mContext)
            setAdapter(mAdapter)
        }
        startLoadUninstalled()
    }

    private fun startLoadUninstalled() {
        viewLifecycleOwner.lifecycleScope.launch {
            // Показ «пусто/загрузка» только при первом отображении —
            // когда адаптер пуст или ещё не создан. При обновлении
            // (restore / ACTION_PACKAGE_CHANGED → reloadCache →
            // selectChildFragment → onSelected) список подменяется
            // на месте через addData() без вспышки.
            if (mAdapter == null || mAdapter!!.itemCount == 0) {
                setListShown(shown = false, animate = true)
            }
            try {
                val list = withContext(Dispatchers.IO) {
                    val sp = MatApp.getPrefs(mContext!!)
                    val sortType = sp.getInt("sort_uninstalled", 0)
                    // Сортировка: по алфавиту (0) либо по времени удаления (1).
                    // Записи без времени (старые, не через наш диалог) при сортировке
                    // по времени уходят в конец списка (COALESCE → 0).
                    val orderBy = if (sortType == 1) "COALESCE(time,0) DESC" else "appName asc"
                    val db = getInstance(mContext?.applicationContext).readableDatabase
                    val cursor = db.query("uninstalled", null, null, null, null, null, orderBy)
                    val result: MutableList<UninstallEntry?> = ArrayList()
                    val labelIdx = cursor.getColumnIndex("appName")
                    val pkgIdx = cursor.getColumnIndex("packageName")
                    val srcIdx = cursor.getColumnIndex("sourcePath")
                    val timeIdx = cursor.getColumnIndex("time")

                    while (cursor.moveToNext()) {
                        val entry = UninstallEntry()
                        entry.label = cursor.getString(labelIdx)
                        entry.packageName = cursor.getString(pkgIdx)
                        entry.sourcePath = cursor.getString(srcIdx)
                        entry.time = if (cursor.isNull(timeIdx)) 0 else cursor.getLong(timeIdx)
                        result.add(entry)
                    }
                    cursor.close()
                    result
                }
                mAdapter!!.addData(list)
                setListShown(true, isResumed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load uninstalled failed", e)
                setListShown(shown = true, animate = true)
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setEmptyText(getString(R.string.empty))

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

    override fun onStart() {
        super.onStart()
        if (mChangeReceiver == null) {
            mChangeReceiver = ChangeReceiver()
        }
        // ACTION_APP_SORT шлётся после собственных операций приложения
        // (удаление/включение/отключение). Соседние вкладки в пределах
        // offscreenPageLimit находятся в состоянии STARTED, поэтому ресивер
        // регистрируется в onStart: вкладка «Удалённые системные» обновится
        // даже будучи невидимой, к моменту переключения на неё.
        LocalBroadcastManager.getInstance(mContext!!).registerReceiver(
            mChangeReceiver!!, IntentFilter(AppForManageRecyclerFragment.ACTION_APP_SORT)
        )
    }

    override fun onStop() {
        super.onStop()
        if (mChangeReceiver != null) {
            LocalBroadcastManager.getInstance(mContext!!)
                .unregisterReceiver(mChangeReceiver!!)
        }
    }

    private inner class ChangeReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent) {
            if (AppForManageRecyclerFragment.ACTION_APP_SORT == intent.action && mAdapter != null) {
                startLoadUninstalled()
            }
        }
    }

    private class UninstallEntry {
        var label: String? = null
        var packageName: String? = null
        var sourcePath: String? = null
        var time: Long = 0
    }

    private inner class UninstallAdapter(private val mContext: Context?) :
        RecyclerView.Adapter<VHolder?>(), Filterable {
        private val mLock = Any()
        private val mList: MutableList<UninstallEntry> = ArrayList()
        private var originalData: MutableList<UninstallEntry>? = null
        private var mFilter: UninstallFilter? = null

        fun removeByPackage(packageName: String) {
            val index = mList.indexOfFirst { it.packageName == packageName }
            if (index >= 0) {
                val entry = mList.removeAt(index)
                synchronized(mLock) {
                    originalData?.remove(entry)
                }
                notifyItemRemoved(index)
            } else {
                synchronized(mLock) {
                    originalData?.removeAll { it.packageName == packageName }
                }
            }
        }

        fun addData(list: MutableList<UninstallEntry?>?) {
            val oldList = ArrayList<UninstallEntry>(mList)
            mList.clear()
            if (list != null) {
                mList.addAll(list.filterNotNull())
            }
            synchronized(mLock) {
                originalData = null
            }
            // DiffUtil вместо clear + notifyItemRangeRemoved/Inserted: при входе
            // на вкладку с теми же данными diff пустой — ни одной анимации, список
            // не «перезагружается». При реальном изменении (восстановление/удаление)
            // анимируется только изменившаяся строка.
            DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize(): Int = oldList.size
                override fun getNewListSize(): Int = mList.size
                override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                    val oldPkg = oldList[oldItemPosition].packageName
                    val newPkg = mList[newItemPosition].packageName
                    return oldPkg != null && oldPkg == newPkg
                }

                override fun areContentsTheSame(
                    oldItemPosition: Int,
                    newItemPosition: Int
                ): Boolean {
                    val o = oldList[oldItemPosition]
                    val n = mList[newItemPosition]
                    return o.label == n.label &&
                            o.packageName == n.packageName &&
                            o.sourcePath == n.sourcePath &&
                            o.time == n.time
                }
            }).dispatchUpdatesTo(this)
        }

        fun getItem(position: Int): UninstallEntry {
            return mList[position]
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VHolder {
            return VHolder(
                LayoutInflater.from(mContext).inflate(
                    R.layout.item_app_manage_list, parent, false
                )
            )
        }

        override fun onBindViewHolder(holder: VHolder, position: Int) {
            val entry = mList[position]
            // Мягкое удаление (pm uninstall --user 0): APK остаётся в системе,
            // иконку отдаёт PackageManager по флагу MATCH_UNINSTALLED_PACKAGES
            // (плейсхолдер при неудаче).
            mIconLoader.load(
                mContext,
                entry.packageName,
                holder.icon,
                PackageManager.MATCH_UNINSTALLED_PACKAGES
            )
            holder.label.text = entry.label
            holder.packageName.text = entry.packageName
        }

        override fun getItemCount(): Int {
            return mList.size
        }

        override fun getFilter(): Filter {
            if (mFilter == null) {
                mFilter = UninstallFilter()
            }
            return mFilter!!
        }

        // Поиск по названию или имени пакета (регистронезависимо), как во
        // вкладках «Включённые»/«Отключённые». При пустом запросе отдаём
        // полный список.
        private inner class UninstallFilter : Filter() {
            override fun publishResults(constraint: CharSequence?, results: FilterResults) {
                mList.clear()
                val values = results.values as? MutableList<UninstallEntry>
                if (values != null) {
                    mList.addAll(values)
                }
                notifyDataSetChanged()
            }

            override fun performFiltering(constraint: CharSequence?): FilterResults {
                // Снимок под lock'ом: защищает от setData(), обнуляющего originalData
                // параллельно с фильтрацией (фильтрация — на фоновом потоке).
                val snapshot: MutableList<UninstallEntry>
                synchronized(mLock) {
                    if (originalData == null) {
                        originalData = ArrayList(mList)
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
        val icon: ImageView = itemView.findViewById(R.id.icon)
        val label: TextView = itemView.findViewById(R.id.label)
        val packageName: TextView = itemView.findViewById(R.id.packageName)

        init {
            itemView.setOnClickListener {
                val position = bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) return@setOnClickListener
                val entry = mAdapter!!.getItem(position)
                val dialogView = LayoutInflater.from(requireContext())
                    .inflate(R.layout.dialog_restore_app, null)
                val iconView = dialogView.findViewById<ImageView>(R.id.app_icon)
                val labelView = dialogView.findViewById<TextView>(R.id.app_label)
                val packageView = dialogView.findViewById<TextView>(R.id.app_package)
                val cachedDrawable = icon.drawable
                if (cachedDrawable != null) {
                    iconView.setImageDrawable(cachedDrawable)
                } else {
                    mIconLoader.load(
                        mContext,
                        entry.packageName,
                        iconView,
                        PackageManager.MATCH_UNINSTALLED_PACKAGES
                    )
                }
                val hasDistinctLabel =
                    !entry.label.isNullOrBlank() && entry.label != entry.packageName
                if (hasDistinctLabel) {
                    labelView.text = entry.label
                    packageView.text = entry.packageName.orEmpty()
                } else {
                    labelView.visibility = View.GONE
                    packageView.text = entry.packageName.orEmpty()
                }
                AlertDialog.Builder(requireContext())
                    .setTitle(R.string.uninstall_restore_confirm_title)
                    .setView(dialogView)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.uninstall_restore_action) { _, _ ->
                        restoreAppEntry(entry)
                    }
                    .show()
            }
        }

        fun restoreAppEntry(entry: UninstallEntry) {
            val pkg = entry.packageName?.takeIf { it.isNotBlank() } ?: return
            val appContext = mContext?.applicationContext ?: return
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val (restored, addedToManage) = withContext(Dispatchers.IO) {
                        // Приложение удалено только для пользователя
                        // (pm uninstall --user 0): APK остался в системе,
                        // восстанавливаем его командой pm install-existing.
                        val success = RootUtil.runRootCommand(
                            "pm install-existing " + RootUtil.quoteSh(pkg)
                        )
                        val added = if (success) {
                            ComponentInspector.invalidatePackageCache(pkg)
                            recordRestoredInDb(appContext, pkg)
                        } else {
                            false
                        }
                        success to added
                    }
                    if (restored) {
                        mAdapter?.removeByPackage(pkg)
                        LocalBroadcastManager.getInstance(appContext)
                            .sendBroadcast(Intent(AppForManageRecyclerFragment.ACTION_APP_SORT))
                        if (!addedToManage) {
                            (parentFragment as? AppManageParentFragment)?.requestReloadCache()
                        }
                        Toast.makeText(
                            appContext,
                            R.string.uninstall_restore_soft_success_toast,
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(appContext, R.string.operation_failed, Toast.LENGTH_SHORT)
                            .show()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Restore failed", e)
                    Toast.makeText(appContext, R.string.operation_failed, Toast.LENGTH_SHORT)
                        .show()
                }
            }
        }
    }

    private fun recordRestoredInDb(appContext: Context, pkg: String): Boolean {
        val pm = appContext.packageManager
        val aInfo = try {
            pm.getApplicationInfo(pkg, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w(TAG, "Restored package not immediately visible in PackageManager: $pkg", e)
            null
        }
        val db = getInstance(appContext).writableDatabase
        var inserted = false
        db.transaction {
            delete("uninstalled", "packageName=?", arrayOf(pkg))
            if (aInfo != null) {
                val file = File(aInfo.sourceDir)
                if (file.exists()) {
                    val cv = ContentValues().apply {
                        put("packageName", aInfo.packageName)
                        put("appName", ComponentInspector.getAppLabel(pm, aInfo))
                        put("sourcePath", aInfo.sourceDir)
                        put("time", file.lastModified())
                        put(
                            "enabled",
                            pm.getApplicationEnabledSetting(aInfo.packageName) <=
                                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        )
                    }
                    insertWithOnConflict(
                        "app_manage", null, cv, SQLiteDatabase.CONFLICT_REPLACE
                    )
                    inserted = true
                }
            }
        }
        return inserted
    }

    class SortDialogFragment : DialogFragment() {
        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            val sp = MatApp.getPrefs(requireContext())
            return AlertDialog.Builder(requireContext())
                .setTitle(R.string.sort_by)
                .setSingleChoiceItems(
                    R.array.sort_uninstalled, sp.getInt("sort_uninstalled", 0)
                ) { dialog: DialogInterface?, which: Int ->
                    sp.edit { putInt("sort_uninstalled", which) }
                    LocalBroadcastManager.getInstance(requireContext())
                        .sendBroadcast(Intent(AppForManageRecyclerFragment.ACTION_APP_SORT))
                    dialog!!.dismiss()
                }
                .setNegativeButton(R.string.cancel, null)
                .create()
        }
    }

    companion object {
        private const val TAG = "UninstalledRecFragment"
    }
}
