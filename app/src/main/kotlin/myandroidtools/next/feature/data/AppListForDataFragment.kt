package myandroidtools.next.feature.data

import android.content.Context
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
import myandroidtools.next.R
import myandroidtools.next.core.system.ApkIconLoader
import myandroidtools.next.core.system.launchStoragePermissionRequest
import myandroidtools.next.core.system.registerStoragePermissionLauncher
import myandroidtools.next.core.ui.list.ListQueryFilter
import myandroidtools.next.core.ui.base.SearchWithToolbarRecyclerFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale
import kotlin.math.min
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.system.checkSDcard
import myandroidtools.next.feature.components.ComponentInspector

class AppListForDataFragment : SearchWithToolbarRecyclerFragment() {
    private val mIconLoader = ApkIconLoader.instance
    private var mAdapter: AppAdapter? = null
    private var type = 0
    private var sharedPreferences: SharedPreferences? = null
    private var queryBefore: CharSequence? = null
    private var loadJob: Job? = null

    override fun getDividerInsetStart(): Int {
        // 14dp paddingStart + 36dp icon + 12dp marginEnd = 62dp
        return (62f * resources.displayMetrics.density).toInt()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        type = arguments?.getInt("type") ?: 0
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext()
        mAdapter = AppAdapter(ctx)
        setAdapter(mAdapter)
        initActionbar(
            0,
            getString(if (type == 0) R.string.sharedPreferences else R.string.database)
        )
        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
        registerFileChooseListener()
        startLoadApps()
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        mAdapter = null
        super.onDestroyView()
    }

    private fun startLoadApps() {
        loadJob?.cancel()
        val pm = requireContext().packageManager
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            setListShown(shown = false, animate = true)
            try {
                val result = withContext(Dispatchers.IO) {
                    if (!RootUtil.isRootGrantedOrInit()) null else performSearch(pm)
                }
                setListShown(true, isResumed)
                if (result == null) {
                    setEmptyText(getString(R.string.failed_to_gain_root))
                    mAdapter?.setList(mutableListOf())
                } else {
                    if (result.isEmpty()) {
                        setEmptyText(getString(R.string.no_apps_found))
                    } else {
                        setEmptyText(getString(R.string.empty))
                    }
                    mAdapter?.setList(result)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load apps failed", e)
                setEmptyText(getString(R.string.failed_to_gain_root))
                setListShown(shown = true, animate = true)
            }
        }
    }

    private fun performSearch(pm: PackageManager): MutableList<AppItem> {
        val target = if (type == 0) "shared_prefs" else "databases"
        val allFoundPaths: MutableSet<String> = HashSet()

        val findCmd = RootUtil.wrapRootFsCommand(
            "find /data/data /data/user/0 /data/user_de/0 -maxdepth 4 -name \"$target\" -type d 2>/dev/null"
        )
        val findResult = RootUtil.runRootCommandForResult(findCmd)
        if (findResult != null) {
            for (line in findResult) {
                if (!line.isNullOrBlank()) allFoundPaths.add(line)
            }
        }

        if (allFoundPaths.size < 10) {
            val packageNames: MutableSet<String> = HashSet()
            try {
                val apps = pm.getInstalledApplications(0)
                for (app in apps) packageNames.add(app.packageName)
            } catch (_: Exception) {
            }

            val pmList = RootUtil.runRootCommandForResult("pm list packages")
            if (pmList != null) {
                for (line in pmList) {
                    if (line != null && line.startsWith("package:")) {
                        packageNames.add(line.substring(8).trim { it <= ' ' })
                    }
                }
            }

            val pkgs: List<String> = ArrayList(packageNames)
            val batchSize = 40
            var i = 0
            while (i < pkgs.size) {
                val end = min(i + batchSize, pkgs.size)
                val sb = StringBuilder()
                for (j in i until end) {
                    val p = pkgs[j]
                    sb.append("[ -d /data/data/").append(p).append("/").append(target)
                        .append(" ] && echo /data/data/").append(p).append("/").append(target)
                        .append("; ")
                    sb.append("[ -d /data/user/0/").append(p).append("/").append(target)
                        .append(" ] && echo /data/user/0/").append(p).append("/").append(target)
                        .append("; ")
                }
                val batchResult = RootUtil.runRootCommandForResult(
                    RootUtil.wrapRootFsCommand(sb.toString())
                )
                if (batchResult != null) {
                    for (line in batchResult) {
                        if (!line.isNullOrBlank()) allFoundPaths.add(line)
                    }
                }
                i += batchSize
            }
        }

        val resultList: MutableList<AppItem> = ArrayList()
        val seenPackages: MutableSet<String> = HashSet()

        for (rawPath in allFoundPaths) {
            val path = rawPath.trim { it <= ' ' }
            if (path.isEmpty()) continue
            var pkgName: String? = null
            val segments = path.split("/").filter { it.isNotEmpty() }
            for (i in segments.size - 1 downTo 1) {
                if (target == segments[i]) {
                    pkgName = segments[i - 1]
                    break
                }
            }
            if (pkgName == null || "0" == pkgName || "data" == pkgName || !seenPackages.add(pkgName)) {
                continue
            }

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
        }

        val collator = Collator.getInstance(Locale.getDefault())
        resultList.sortWith { lhs, rhs ->
            collator.compare(
                ComponentInspector.trimFor160(lhs.label ?: ""),
                ComponentInspector.trimFor160(rhs.label ?: "")
            )
        }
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
            menu.add(0, R.id.open_database, 0, R.string.open_database_in_sdcard).apply {
                setIcon(R.drawable.ic_folder_open_white_24dp)
                setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            }
        }
        menu.add(0, R.id.data_refresh, 1, R.string.refresh).apply {
            setIcon(R.drawable.ic_refresh_white)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
    }

    private val storagePermissionLauncher = registerStoragePermissionLauncher()

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.open_database -> {
                if (checkSDcard(requireContext())) {
                    chooseFile()
                } else {
                    launchStoragePermissionRequest(storagePermissionLauncher)
                }
                true
            }
            R.id.data_refresh -> {
                startLoadApps()
                true
            }
            else -> super.onMenuItemSelected(item)
        }
    }

    private fun chooseFile() {
        val prefs = sharedPreferences ?: return
        val externalRoot = Environment.getExternalStorageDirectory().absolutePath
        var lastPath = prefs.getString("last_db_dir", externalRoot) ?: externalRoot
        if (lastPath != externalRoot && !lastPath.startsWith("$externalRoot/")) {
            Log.w(
                TAG,
                "chooseFile: last_db_dir outside external storage, reset to $externalRoot"
            )
            lastPath = externalRoot
        }
        val dialog = FileChooseDialogFragment().apply {
            arguments = Bundle().apply {
                putString(FileChooseDialogFragment.PATH_COME_IN, lastPath)
            }
        }
        dialog.show(childFragmentManager, "file_choose")
    }

    private fun registerFileChooseListener() {
        childFragmentManager.setFragmentResultListener(
            FileChooseDialogFragment.REQUEST_KEY,
            viewLifecycleOwner
        ) { _, bundle ->
            val path = bundle.getString(FileChooseDialogFragment.PATH_SEND_BACK)
                ?: return@setFragmentResultListener
            val prefs = sharedPreferences ?: return@setFragmentResultListener
            val externalRoot = Environment.getExternalStorageDirectory().absolutePath
            val confirmed = bundle.getBoolean(FileChooseDialogFragment.KEY_CONFIRMED, false)
            if (confirmed) {
                val slashPos = path.lastIndexOf("/")
                val dir = if (slashPos >= 0) path.substring(0, slashPos) else path
                val name = if (slashPos >= 0) path.substring(slashPos + 1) else ""
                if (dir != externalRoot && !dir.startsWith("$externalRoot/")) {
                    Log.w(
                        TAG,
                        "FileChoose result: selected dir outside external storage, keep last path"
                    )
                } else {
                    prefs.edit { putString("last_db_dir", dir) }
                }
                toLocalFileTables(dir, name)
            } else {
                if (path == externalRoot || path.startsWith("$externalRoot/")) {
                    prefs.edit { putString("last_db_dir", path) }
                } else {
                    Log.w(
                        TAG,
                        "FileChoose cancel: path outside external storage, do not save"
                    )
                }
            }
        }
    }

    private fun toLocalFileTables(dir: String?, name: String?) {
        val args = Bundle().apply {
            putString("dir", dir)
            putString("name", name)
            putBoolean("directFileAccess", true)
        }
        activity?.supportFragmentManager?.beginTransaction()
            ?.replace(R.id.content, TableListFragment.newInstance(args))
            ?.setTransition(FragmentTransaction.TRANSIT_NONE)
            ?.addToBackStack(null)
            ?.commit()
    }

    private class AppItem {
        var label: String? = null
        var packageName: String? = null
        var directoryPath: String? = null
    }

    private inner class AppAdapter(private val context: Context) :
        RecyclerView.Adapter<VHolder>(), Filterable {
        private val mLock = Any()
        private var list: MutableList<AppItem> = ArrayList()
        private var originalData: MutableList<AppItem>? = null
        private var mFilter: AppFilter? = null

        fun setList(newList: List<AppItem>?) {
            list = ArrayList()
            if (newList != null) list.addAll(newList)
            synchronized(mLock) {
                originalData = null
            }
            notifyDataSetChanged()
        }

        fun getItem(pos: Int): AppItem = list[pos]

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

        override fun getItemCount(): Int = list.size

        override fun getFilter(): Filter {
            if (mFilter == null) mFilter = AppFilter()
            return mFilter!!
        }

        private inner class AppFilter : Filter() {
            @Suppress("UNCHECKED_CAST")
            override fun publishResults(constraint: CharSequence?, results: FilterResults) {
                list = (results.values as? MutableList<AppItem>) ?: ArrayList()
                notifyDataSetChanged()
            }

            override fun performFiltering(constraint: CharSequence?): FilterResults {
                val snapshot: MutableList<AppItem>
                synchronized(mLock) {
                    if (originalData == null) originalData = ArrayList(list)
                    snapshot = ArrayList(originalData!!)
                }
                return ListQueryFilter.filter(snapshot, constraint) { entry, query ->
                    ListQueryFilter.matchesAppEntry(entry.label, entry.packageName, query) ||
                        (entry.directoryPath?.lowercase(Locale.getDefault())?.contains(query) == true)
                }.let { filtered ->
                    FilterResults().apply {
                        values = filtered.toMutableList()
                        count = filtered.size
                    }
                }
            }
        }
    }

    private inner class VHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val icon: ImageView = itemView.findViewById(R.id.icon)
        val label: TextView = itemView.findViewById(R.id.name)
        val desc: TextView = itemView.findViewById(R.id.desc)

        init {
            itemView.setOnClickListener {
                val sv = searchView
                val imm = itemView.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager?
                if (imm != null && sv != null) {
                    imm.hideSoftInputFromWindow(sv.windowToken, 0)
                }
                if (sv != null) queryBefore = sv.query
                val position = bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) return@setOnClickListener
                val item = mAdapter?.getItem(position) ?: return@setOnClickListener
                val args = Bundle().apply {
                    putString("packageName", item.packageName)
                    putString("title", item.label)
                    putInt("type", type)
                    putString("directoryPath", item.directoryPath)
                }
                activity?.supportFragmentManager?.beginTransaction()
                    ?.replace(R.id.content, DataFileListFragment.newInstance(args))
                    ?.setTransition(FragmentTransaction.TRANSIT_NONE)
                    ?.addToBackStack(null)
                    ?.commit()
            }
        }
    }

    companion object {
        private const val TAG = "AppListForDataFragment"

        @JvmStatic
        fun newInstance(type: Int): AppListForDataFragment {
            return AppListForDataFragment().apply {
                arguments = Bundle().apply {
                    putInt("type", type)
                }
            }
        }
    }
}
