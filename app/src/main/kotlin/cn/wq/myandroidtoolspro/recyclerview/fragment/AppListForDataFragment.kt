package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Environment
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Filter
import android.widget.Filterable
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.edit
import androidx.fragment.app.FragmentTransaction
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.ApkIconLoader
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.helper.launchStoragePermissionRequest
import cn.wq.myandroidtoolspro.helper.registerStoragePermissionLauncher
import cn.wq.myandroidtoolspro.recyclerview.adapter.ListQueryFilter
import cn.wq.myandroidtoolspro.recyclerview.fragment.FileChooseDialog.FileChooseDialogFragment
import cn.wq.myandroidtoolspro.recyclerview.toolbar.SearchWithToolbarRecyclerFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale
import kotlin.math.min

class AppListForDataFragment : SearchWithToolbarRecyclerFragment() {
    private val mIconLoader = ApkIconLoader.instance
    private var mAdapter: AppAdapter? = null
    private var type = 0
    private var mContext: Context? = null
    private var sharedPreferences: SharedPreferences? = null
    private var queryBefore: CharSequence? = null

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mAdapter = AppAdapter(mContext)
        val args = arguments
        if (args != null) {
            type = args.getInt("type")
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setAdapter(mAdapter)
        initActionbar(
            0,
            getString(if (type == 0) R.string.sharedPreferences else R.string.database)
        )
        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(mContext!!)
        startLoadApps()
    }

    private fun startLoadApps() {
        viewLifecycleOwner.lifecycleScope.launch {
            setListShown(shown = false, animate = true)
            try {
                val result = withContext(Dispatchers.IO) {
                    if (!Utils.isRootGrantedOrInit()) null else performSearch()
                }
                setListShown(true, isResumed)
                if (result == null) {
                    setEmptyText(getString(R.string.failed_to_gain_root))
                    mAdapter!!.setList(mutableListOf())
                } else {
                    if (result.isEmpty()) {
                        setEmptyText(getString(R.string.no_apps_found))
                    }
                    mAdapter!!.setList(result)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load apps failed", e)
                setListShown(shown = true, animate = true)
            }
        }
    }

    private fun performSearch(): MutableList<AppItem?> {
        val target = (if (type == 0) "shared_prefs" else "databases")
        val allFoundPaths: MutableSet<String?> = HashSet()
        val mmDiag = Utils.runRootCommandForResult("su -mm -c 'ls -1 /data/data 2>/dev/null'")
        val suPrefix = if (mmDiag != null && mmDiag.size > 5) "su -mm -c " else ""

        val findCmd = (if (TextUtils.isEmpty(suPrefix)) "" else "$suPrefix'") +
                "find /data/data /data/user/0 /data/user_de/0 -maxdepth 4 -name \"" + target + "\" -type d 2>/dev/null" +
                (if (TextUtils.isEmpty(suPrefix)) "" else "'")

        val findResult = Utils.runRootCommandForResult(findCmd)
        if (findResult != null) allFoundPaths.addAll(findResult)

        if (allFoundPaths.size < 10) {
            val packageNames: MutableSet<String> = HashSet()
            try {
                val apps = mContext!!.getPackageManager().getInstalledApplications(0)
                for (app in apps) packageNames.add(app.packageName)
            } catch (_: Exception) {
            }

            val pmList = Utils.runRootCommandForResult("pm list packages")
            if (pmList != null) {
                for (line in pmList) {
                    if (line == null) continue
                    if (line.startsWith("package:")) packageNames.add(
                        line.substring(8).trim { it <= ' ' })
                }
            }

            val pkgs: MutableList<String?> = ArrayList(packageNames)
            val batchSize = 40
            var i = 0
            while (i < pkgs.size) {
                val end = min(i + batchSize, pkgs.size)
                val sb = StringBuilder()
                if (!TextUtils.isEmpty(suPrefix)) sb.append(suPrefix).append("'")
                for (j in i..<end) {
                    val p = pkgs[j]
                    sb.append("[ -d /data/data/").append(p).append("/").append(target)
                        .append(" ] && echo /data/data/").append(p).append("/").append(target)
                        .append("; ")
                    sb.append("[ -d /data/user/0/").append(p).append("/").append(target)
                        .append(" ] && echo /data/user/0/").append(p).append("/").append(target)
                        .append("; ")
                }
                if (!TextUtils.isEmpty(suPrefix)) sb.append("'")
                val batchResult = Utils.runRootCommandForResult(sb.toString())
                if (batchResult != null) allFoundPaths.addAll(batchResult)
                i += batchSize
            }
        }

        val resultList: MutableList<AppItem?> = ArrayList()
        val seenPackages: MutableSet<String?> = HashSet()
        val pm = mContext!!.getPackageManager()

        for (path in allFoundPaths) {
            var path = path
            if (TextUtils.isEmpty(path)) continue
            path = path!!.trim { it <= ' ' }
            var pkgName: String? = null
            val segments: Array<String?> =
                path.split("/".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
            for (i in segments.size - 1 downTo 1) {
                if (target == segments[i]) {
                    pkgName = segments[i - 1]
                    break
                }
            }
            if (pkgName == null || "0" == pkgName || "data" == pkgName || seenPackages.contains(
                    pkgName
                )
            ) continue

            val item = AppItem()
            item.packageName = pkgName
            item.directoryPath = path
            try {
                val aInfo = pm.getApplicationInfo(pkgName, 0)
                item.label = aInfo.loadLabel(pm).toString()
            } catch (_: PackageManager.NameNotFoundException) {
                item.label = pkgName
            }
            resultList.add(item)
            seenPackages.add(pkgName)
        }

        val collator = Collator.getInstance(Locale.getDefault())
        resultList.sortWith(Comparator { lhs: AppItem?, rhs: AppItem? ->
            collator.compare(
                Utils.trimFor160(
                    lhs!!.label!!
                ), Utils.trimFor160(rhs!!.label!!)
            )
        })
        return resultList
    }

    override fun onPrepareMenu(menu: Menu) {
        super.onPrepareMenu(menu)
        if (!TextUtils.isEmpty(queryBefore)) {
            expandSearchView()
            searchView?.setQuery(queryBefore, false)
        }
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        val sv = searchView
        if (sv != null && !TextUtils.isEmpty(sv.query)) {
            queryBefore = sv.query
        }
        super.onCreateMenu(menu, inflater)
        if (type == 1) {
            val menuItem = menu.add(0, R.id.open_database, 0, R.string.open_database_in_sdcard)
            menuItem.setIcon(R.drawable.ic_folder_open_white_24dp)
            menuItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
    }

    private val storagePermissionLauncher = registerStoragePermissionLauncher()

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.open_database) {
            if (Utils.checkSDcard(mContext)) chooseFile() else launchStoragePermissionRequest(storagePermissionLauncher)
            return true
        }
        return super.onMenuItemSelected(item)
    }

    private fun chooseFile() {
        val externalRoot = Environment.getExternalStorageDirectory().absolutePath
        var lastPath: String = sharedPreferences!!.getString("last_db_dir", externalRoot)!!
        if (lastPath != externalRoot && !lastPath.startsWith("$externalRoot/")) {
            Log.w(
                "AppListForData",
                "chooseFile: last_db_dir outside external storage, reset to $externalRoot"
            )
            lastPath = externalRoot
        }
        val dialog = FileChooseDialogFragment()
        val args = Bundle()
        args.putString(FileChooseDialogFragment.PATH_COME_IN, lastPath)
        dialog.setArguments(args)
        dialog.setTargetFragment(this, REQUEST_CODE_FILE_CHOOSE)
        if (fragmentManager != null) dialog.show(requireFragmentManager(), "file_choose")
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_CODE_FILE_CHOOSE && data != null) {
            val path = data.getStringExtra(FileChooseDialogFragment.PATH_SEND_BACK) ?: return
            if (resultCode == Activity.RESULT_OK) {
                val slashPos = path.lastIndexOf("/")
                val dir = if (slashPos >= 0) path.substring(0, slashPos) else path
                val name = if (slashPos >= 0) path.substring(slashPos + 1) else ""
                val externalRoot = Environment.getExternalStorageDirectory().absolutePath
                if (dir != externalRoot && !dir.startsWith("$externalRoot/")) {
                    Log.w(
                        "AppListForData",
                        "onActivityResult: selected dir outside external storage, keep last path"
                    )
                } else {
                    sharedPreferences!!.edit { putString("last_db_dir", dir) }
                }
                toLocalFileTables(dir, name)
            } else if (resultCode == Activity.RESULT_CANCELED) {
                val externalRoot = Environment.getExternalStorageDirectory().absolutePath
                if (path == externalRoot || path.startsWith("$externalRoot/")) {
                    sharedPreferences!!.edit { putString("last_db_dir", path) }
                } else {
                    Log.w(
                        "AppListForData",
                        "onActivityResult: cancel path outside external storage, do not save"
                    )
                }
            }
        }
    }

    private fun toLocalFileTables(dir: String?, name: String?) {
        val args = Bundle()
        args.putString("dir", dir)
        args.putString("name", name)
        val activity = getActivity()
        activity?.supportFragmentManager?.beginTransaction()
            ?.replace(R.id.content, TableListFragment.newInstance(args))
            ?.setTransition(FragmentTransaction.TRANSIT_NONE)
            ?.addToBackStack(null)?.commit()
    }

    private class AppItem {
        var label: String? = null
        var packageName: String? = null
        var directoryPath: String? = null
    }

    private inner class AppAdapter(private val context: Context?) :
        RecyclerView.Adapter<VHolder?>(), Filterable {
        private val mLock = Any()
        private var list: MutableList<AppItem> = ArrayList()
        private var originalData: MutableList<AppItem>? = null
        private var mFilter: AppFilter? = null

        fun setList(newList: MutableList<AppItem?>?) {
            this.list.clear()
            if (newList != null) this.list.addAll(newList.filterNotNull())
            synchronized(mLock) {
                originalData = null
            }
            notifyDataSetChanged()
        }

        fun getItem(pos: Int): Any {
            return list[pos]
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VHolder {
            return VHolder(
                LayoutInflater.from(context).inflate(R.layout.item_data_in_app_list, parent, false)
            )
        }

        override fun onBindViewHolder(holder: VHolder, position: Int) {
            val item = list[position]
            holder.label.text = item.label
            holder.desc.text = item.directoryPath
            mIconLoader.load(context, item.packageName, holder.icon)
        }

        override fun getItemCount(): Int {
            return list.size
        }

        override fun getFilter(): Filter {
            if (mFilter == null) mFilter = AppFilter()
            return mFilter!!
        }

        private inner class AppFilter : Filter() {
            override fun publishResults(constraint: CharSequence?, results: FilterResults) {
                list = results.values as MutableList<AppItem>
                notifyDataSetChanged()
            }

            override fun performFiltering(constraint: CharSequence?): FilterResults {
                // Снимок под lock'ом: защищает от setData(), обнуляющего originalData
                // параллельно с фильтрацией (фильтрация — на фоновом потоке).
                val snapshot: MutableList<AppItem>
                synchronized(mLock) {
                    if (originalData == null) originalData = ArrayList(list)
                    snapshot = ArrayList(originalData!!)
                }
                return ListQueryFilter.filter(snapshot, constraint) { entry, query ->
                    ListQueryFilter.matchesAppEntry(entry.label, null, query)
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
        val label: TextView = itemView.findViewById(R.id.name)
        val desc: TextView = itemView.findViewById(R.id.desc)

        init {

            itemView.setOnClickListener { _ ->
                val imm =
                    mContext!!.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager?
                val sv = searchView
                if (imm != null && sv != null) imm.hideSoftInputFromWindow(
                    sv.windowToken,
                    0
                )
                if (sv != null) queryBefore = sv.query
                val position = layoutPosition
                if (position < 0) return@setOnClickListener
                val item: AppItem = mAdapter!!.getItem(position) as AppItem
                val args = Bundle()
                args.putString("packageName", item.packageName)
                args.putString("title", item.label)
                args.putInt("type", type)
                args.putString("directoryPath", item.directoryPath)
                val activity = getActivity()
                activity?.supportFragmentManager?.beginTransaction()
                    ?.replace(R.id.content, DataFileListFragment.newInstance(args))
                    ?.setTransition(FragmentTransaction.TRANSIT_NONE)
                    ?.addToBackStack(null)?.commit()
            }
        }
    }

    companion object {
        private const val TAG = "AppListForDataFragment"
        private const val REQUEST_CODE_FILE_CHOOSE = 88

        @JvmStatic
        fun newInstance(type: Int): AppListForDataFragment {
            val fragment = AppListForDataFragment()
            val args = Bundle()
            args.putInt("type", type)
            fragment.setArguments(args)
            return fragment
        }
    }
}
