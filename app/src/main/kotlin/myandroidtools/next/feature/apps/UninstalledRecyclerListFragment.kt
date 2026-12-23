package myandroidtools.next.feature.apps

import androidx.appcompat.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.os.Process
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.database.sqlite.transaction
import androidx.core.view.MenuProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.MatApp
import myandroidtools.next.R
import myandroidtools.next.core.system.ApkIconLoader
import myandroidtools.next.core.data.DBHelper.Companion.getInstance
import myandroidtools.next.core.ui.list.FilterableListAdapter
import myandroidtools.next.core.ui.list.ListQueryFilter
import myandroidtools.next.core.ui.base.SearchRecyclerListFragment
import myandroidtools.next.core.ui.dialog.SortDialogFragment
import myandroidtools.next.feature.apps.AppManageParentFragment.FragmentSelectListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.topjohnwu.superuser.Shell
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.privileges.ShizukuUtil
import myandroidtools.next.feature.components.ComponentInspector
import java.io.File

class UninstalledRecyclerListFragment : SearchRecyclerListFragment(), FragmentSelectListener {
    private val mIconLoader = ApkIconLoader.instance
    private var mAdapter: UninstallAdapter? = null
    private var mContext: Context? = null
    private var mChangeReceiver: ChangeReceiver? = null
    private var isRestoring = false

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onDetach() {
        mContext = null
        super.onDetach()
    }

    override fun onSelected() {
        // Переиспользуем уже созданный адаптер при обновлении, чтобы список
        // не сбрасывался в пустоту: восстановление/событие PackageManager
        // должно плавно подменять данные через addData(), как это делает
        // стартовый путь startLoadApps(false) во вкладке «Включённые».
        if (mAdapter == null) {
            mAdapter = UninstallAdapter()
            setAdapter(mAdapter)
        }
        startLoadUninstalled()
    }

    private fun startLoadUninstalled() {
        val appContext = (mContext ?: context)?.applicationContext ?: return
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
                    val sp = MatApp.getPrefs(appContext)
                    val sortType = sp.getInt("sort_uninstalled", 0)
                    // Сортировка: по алфавиту (0) либо по времени удаления (1).
                    // Записи без времени (старые, не через наш диалог) при сортировке
                    // по времени уходят в конец списка (COALESCE → 0).
                    val orderBy = if (sortType == 1) "COALESCE(time,0) DESC" else "appName asc"
                    val db = getInstance(appContext).readableDatabase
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
                mAdapter!!.submitItems(list)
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
                    SortDialogFragment.newInstance(
                        R.array.sort_uninstalled,
                        "sort_uninstalled",
                        0,
                        AppForManageRecyclerFragment.ACTION_APP_SORT
                    ).show(getChildFragmentManager(), "sort")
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

    private inner class UninstallAdapter :
        FilterableListAdapter<UninstallEntry, VHolder>(UNINSTALL_DIFF_CALLBACK) {

        fun removeByPackage(packageName: String) {
            removeFirstWhere { it.packageName == packageName }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VHolder {
            return VHolder(
                LayoutInflater.from(parent.context).inflate(
                    R.layout.item_app_manage_list, parent, false
                )
            )
        }

        override fun onBindViewHolder(holder: VHolder, position: Int) {
            val entry = items[position]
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

        override fun matchesQuery(entry: UninstallEntry, lowercaseQuery: String): Boolean {
            return ListQueryFilter.matchesAppEntry(entry.label, entry.packageName, lowercaseQuery)
        }
    }

    private val UNINSTALL_DIFF_CALLBACK = object : DiffUtil.ItemCallback<UninstallEntry>() {
        override fun areItemsTheSame(oldItem: UninstallEntry, newItem: UninstallEntry): Boolean {
            val oldPkg = oldItem.packageName
            return oldPkg != null && oldPkg == newItem.packageName
        }

        override fun areContentsTheSame(oldItem: UninstallEntry, newItem: UninstallEntry): Boolean =
            oldItem.label == newItem.label &&
                    oldItem.packageName == newItem.packageName &&
                    oldItem.sourcePath == newItem.sourcePath &&
                    oldItem.time == newItem.time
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
            if (isRestoring) return
            val pkg = entry.packageName?.takeIf { it.isNotBlank() } ?: return
            val appContext = mContext?.applicationContext ?: return
            val useShizuku = RootUtil.isPmByShizuku(appContext)
            val userId = Process.myUid() / 100_000

            isRestoring = true
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val outcome = withContext(Dispatchers.IO) {
                        val qPkg = RootUtil.quoteSh(pkg)
                        // Приложение удалено только для пользователя
                        // (pm uninstall --user $userId): APK остался в системе,
                        // восстанавливаем его командой pm install-existing.
                        val restoreCmd = "pm install-existing --user $userId $qPkg"
                        val pathCmd = "pm path --user $userId $qPkg"

                        val shizukuAuthorized = useShizuku && ShizukuUtil.isAuthorisedSync()
                        var restored = false
                        var hasRoot = false

                        if (useShizuku) {
                            if (shizukuAuthorized) {
                                restored = executeAndVerifyRestore(restoreCmd, pathCmd, "Shizuku") { cmd ->
                                    ShizukuUtil.runShizukuCommandForFullResult(cmd)?.let {
                                        RestoreCommandOutput(it.exitCode, it.out, it.err)
                                    }
                                }
                            }
                        } else {
                            hasRoot = RootUtil.isRootGrantedOrInit()
                            if (hasRoot) {
                                restored = executeAndVerifyRestore(restoreCmd, pathCmd, "Root") { cmd ->
                                    Shell.cmd(cmd).exec().let {
                                        RestoreCommandOutput(it.code, it.out, it.err)
                                    }
                                }
                            }
                        }

                        val added = if (restored) {
                            ComponentInspector.invalidatePackageCache(pkg)
                            recordRestoredInDb(appContext, pkg)
                        } else {
                            false
                        }
                        RestoreOutcome(restored, added, shizukuAuthorized, hasRoot)
                    }
                    if (outcome.restored) {
                        mAdapter?.removeByPackage(pkg)
                        LocalBroadcastManager.getInstance(appContext)
                            .sendBroadcast(Intent(AppForManageRecyclerFragment.ACTION_APP_SORT))
                        if (!outcome.addedToManage) {
                            (parentFragment as? AppManageParentFragment)?.requestReloadCache()
                        }
                        Toast.makeText(
                            appContext,
                            R.string.uninstall_restore_soft_success_toast,
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        val errorRes = when {
                            useShizuku && !outcome.shizukuAuthorized ->
                                R.string.restore_shizuku_unavailable
                            !useShizuku && !outcome.hasRoot ->
                                R.string.failed_to_gain_root
                            else ->
                                R.string.operation_failed
                        }
                        Toast.makeText(appContext, errorRes, Toast.LENGTH_SHORT).show()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Restore failed", e)
                    Toast.makeText(appContext, R.string.operation_failed, Toast.LENGTH_SHORT)
                        .show()
                } finally {
                    isRestoring = false
                }
            }
        }
    }

    private class RestoreCommandOutput(
        val exitCode: Int?,
        val out: List<String?>,
        val err: List<String?>
    )

    private class RestoreOutcome(
        val restored: Boolean,
        val addedToManage: Boolean,
        val shizukuAuthorized: Boolean,
        val hasRoot: Boolean
    )

    private fun executeAndVerifyRestore(
        restoreCmd: String,
        pathCmd: String,
        channel: String,
        runner: (String) -> RestoreCommandOutput?
    ): Boolean {
        val restoreRes = runner(restoreCmd) ?: return false
        if (restoreRes.exitCode == 0 && !hasPmFailure(restoreRes.out) && !hasPmFailure(restoreRes.err)) {
            return true
        }
        // Вывод pm install-existing на прошивках неоднороден — проверяем наличие
        // пакета у текущего пользователя через pm path.
        val pathRes = runner(pathCmd)
        val pathVerified = pathRes != null &&
            pathRes.exitCode == 0 &&
            !hasPmFailure(pathRes.out) &&
            !hasPmFailure(pathRes.err) &&
            pathRes.out.any { it?.startsWith("package:") == true }
        if (!pathVerified) {
            Log.e(
                TAG,
                "Restore ($channel) failed: install=[code=${restoreRes.exitCode}, out=${restoreRes.out}, err=${restoreRes.err}], " +
                    "path=[code=${pathRes?.exitCode}, out=${pathRes?.out}, err=${pathRes?.err}]"
            )
        }
        return pathVerified
    }

    private fun hasPmFailure(lines: List<String?>?): Boolean {
        return lines.orEmpty().any { line ->
            if (line == null) return@any false
            line.contains("failed", ignoreCase = true) ||
                line.contains("failure", ignoreCase = true) ||
                line.contains("exception", ignoreCase = true) ||
                line.contains("doesn't exist", ignoreCase = true)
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

    companion object {
        private const val TAG = "UninstalledRecFragment"
    }
}
