package myandroidtools.next.feature.data

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Environment
import android.os.Process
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
        val userId = Process.myUid() / 100_000
        val userCeRoot = "/data/user/$userId"
        val userDeRoot = "/data/user_de/$userId"
        val allFoundPaths: MutableSet<String> = LinkedHashSet()

        // На Android 11+ /data/data — симлинк на /data/user/0, поэтому сканируем CE/DE без дублей.
        // Точная глубина 2 (/<root>/<pkg>/<target>) исключает ложные совпадения внутри files/cache.
        val findCmd = RootUtil.wrapRootFsCommand(
            "find ${RootUtil.quoteSh(userCeRoot)} ${RootUtil.quoteSh(userDeRoot)} " +
                "-mindepth 2 -maxdepth 2 -name ${RootUtil.quoteSh(target)} -type d 2>/dev/null"
        )
        val findResult = RootUtil.runRootCommandForResult(findCmd)
        if (findResult != null) {
            for (line in findResult) {
                if (!line.isNullOrBlank()) allFoundPaths.add(line.trim())
            }
        }

        if (allFoundPaths.size < 10) {
            val packageNames: MutableSet<String> = LinkedHashSet()
            try {
                val apps = pm.getInstalledApplications(0)
                for (app in apps) packageNames.add(app.packageName)
            } catch (_: Exception) {
            }

            val pmList = RootUtil.runRootCommandForResult("pm list packages --user $userId")
            if (pmList != null) {
                for (line in pmList) {
                    if (line != null && line.startsWith("package:")) {
                        packageNames.add(line.substring(8).trim { it <= ' ' })
                    }
                }
            }

            val fallbackRoots = ArrayList<String>(3).apply {
                add(userCeRoot)
                add(userDeRoot)
                if (userId == 0) add("/data/data")
            }

            val pkgs: List<String> = ArrayList(packageNames)
            val batchSize = 40
            var i = 0
            while (i < pkgs.size) {
                val end = min(i + batchSize, pkgs.size)
                val sb = StringBuilder()
                for (j in i until end) {
                    val p = pkgs[j]
                    for (root in fallbackRoots) {
                        val candidate = "$root/$p/$target"
                        val quoted = RootUtil.quoteSh(candidate)
                        sb.append("[ -d ").append(quoted).append(" ] && echo ").append(quoted).append("; ")
                    }
                }
                val batchResult = RootUtil.runRootCommandForResult(
                    RootUtil.wrapRootFsCommand(sb.toString())
                )
                if (batchResult != null) {
                    for (line in batchResult) {
                        if (!line.isNullOrBlank()) allFoundPaths.add(line.trim())
                    }
                }
                i += batchSize
            }
        }

        // Группируем по packageName: одна строка на приложение, оба хранилища (CE и DE) храним вместе.
        val pathsByPkg: MutableMap<String, StoragePaths> = LinkedHashMap()
        for (rawPath in allFoundPaths) {
            val path = rawPath.trim { it <= ' ' }
            val parsed = parseDataDir(path, target) ?: continue
            val slot = pathsByPkg.getOrPut(parsed.packageName) { StoragePaths() }
            if (parsed.isDe) {
                if (slot.dePath == null) slot.dePath = path
            } else {
                val existingCe = slot.cePath
                if (existingCe == null || (existingCe.startsWith("/data/data/") && path.startsWith("/data/user/"))) {
                    slot.cePath = path
                }
            }
        }

        val labelCache = HashMap<String, String>()
        val resultList: MutableList<AppItem> = ArrayList(pathsByPkg.size)
        for ((pkgName, slot) in pathsByPkg) {
            val label = labelCache.getOrPut(pkgName) {
                try {
                    pm.getApplicationInfo(pkgName, 0).loadLabel(pm).toString()
                } catch (_: PackageManager.NameNotFoundException) {
                    pkgName
                }
            }
            resultList.add(
                AppItem().apply {
                    this.packageName = pkgName
                    this.cePath = slot.cePath
                    this.dePath = slot.dePath
                    this.label = label
                }
            )
        }

        val collator = Collator.getInstance(Locale.getDefault())
        resultList.sortWith { lhs, rhs ->
            val cmp = collator.compare(
                ComponentInspector.trimFor160(lhs.label ?: ""),
                ComponentInspector.trimFor160(rhs.label ?: "")
            )
            if (cmp != 0) cmp else (lhs.packageName ?: "").compareTo(rhs.packageName ?: "")
        }
        return resultList
    }

    private class StoragePaths(
        var cePath: String? = null,
        var dePath: String? = null
    )

    private data class ParsedDataDir(
        val packageName: String,
        val isDe: Boolean
    )

    private fun parseDataDir(path: String, target: String): ParsedDataDir? {
        if (path.isEmpty()) return null
        val segments = path.split('/').filter { it.isNotEmpty() }
        if (segments.firstOrNull() != "data" || segments.lastOrNull() != target) return null
        return when {
            segments.size == 5 && segments[1] == "user" && segments[2].toIntOrNull() != null ->
                ParsedDataDir(segments[3], isDe = false)
            segments.size == 5 && segments[1] == "user_de" && segments[2].toIntOrNull() != null ->
                ParsedDataDir(segments[3], isDe = true)
            segments.size == 4 && segments[1] == "data" ->
                ParsedDataDir(segments[2], isDe = false)
            else -> null
        }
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
        var cePath: String? = null
        var dePath: String? = null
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
            holder.desc.text = item.packageName
            holder.badge.visibility = View.GONE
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
                        (entry.cePath?.lowercase(Locale.getDefault())?.contains(query) == true) ||
                        (entry.dePath?.lowercase(Locale.getDefault())?.contains(query) == true)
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
        val badge: TextView = itemView.findViewById(R.id.badge)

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
                    putString("ceDirectoryPath", item.cePath)
                    putString("deDirectoryPath", item.dePath)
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
