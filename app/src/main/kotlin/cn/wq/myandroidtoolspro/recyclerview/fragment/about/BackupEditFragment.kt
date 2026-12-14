package cn.wq.myandroidtoolspro.recyclerview.fragment.about

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.os.Bundle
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
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.MainActivity
import cn.wq.myandroidtoolspro.MainActivity.OnBackListener
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.ApkIconLoader
import cn.wq.myandroidtoolspro.helper.IfwUtil
import cn.wq.myandroidtoolspro.helper.ToolbarStyleHelper
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.helper.ZipUtil
import cn.wq.myandroidtoolspro.model.BackupEntry
import cn.wq.myandroidtoolspro.recyclerview.fragment.CustomProgressDialogFragment
import cn.wq.myandroidtoolspro.recyclerview.fragment.EnsureDialogFragment
import cn.wq.myandroidtoolspro.recyclerview.toolbar.SearchWithToolbarRecyclerFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedReader
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import java.io.IOException
import java.util.Locale
import java.util.UUID

class BackupEditFragment : SearchWithToolbarRecyclerFragment(), OnBackListener {
    private var mAdapter: BackupAdapter? = null
    private var path: String? = null
    private var toggleMenuItem: MenuItem? = null
    private var formatBadge: TextView? = null
    private var pathText: TextView? = null
    private var countText: TextView? = null
    private val mIconLoader = ApkIconLoader.instance

    private var isIfwFile = false
    private var isNewFormat = false
    private var hasSavedContent = false
    private var hasDeletedOrRenamed = false
    private var resultDispatched = false

    override fun onAttach(context: Context) {
        super.onAttach(context)
        if (context is MainActivity) {
            context.addOnBackListener(this)
        }
    }

    override fun onDetach() {
        val activity = activity
        if (activity is MainActivity) {
            activity.removeOnBackListener()
        }
        super.onDetach()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        parentFragmentManager.setFragmentResultListener(
            RenameDialogFragment.RESULT_KEY,
            this
        ) { _, bundle ->
            val newName = bundle.getString("path")
            val newFullPath = bundle.getString(RenameDialogFragment.RESULT_FULL_PATH)
            if (!newFullPath.isNullOrEmpty()) {
                path = newFullPath
                isIfwFile = newFullPath.endsWith(IfwUtil.BACKUP_LOCAL_FILE_EXT)
                updateStatusHeader()
            } else if (!newName.isNullOrEmpty() && !path.isNullOrEmpty()) {
                val parent = File(path!!).parentFile
                if (parent != null) {
                    path = File(parent, newName).absolutePath
                    isIfwFile = path!!.endsWith(IfwUtil.BACKUP_LOCAL_FILE_EXT)
                    updateStatusHeader()
                }
            }
            val displayTitle = newName ?: path?.let { File(it).name }
            if (!displayTitle.isNullOrEmpty()) {
                initActionbar(1, displayTitle)
                hasDeletedOrRenamed = true
            }
        }

        childFragmentManager.setFragmentResultListener(
            REQUEST_DELETE_EMPTY,
            this
        ) { _, bundle ->
            if (!bundle.getBoolean(EnsureDialogFragment.KEY_CONFIRMED, false)) {
                return@setFragmentResultListener
            }
            val targetPath = path ?: return@setFragmentResultListener
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val file = File(targetPath)
                        if (file.exists() && !file.delete()) {
                            Log.w(TAG, "Failed to delete empty backup: $targetPath")
                        }
                    }
                    if (!isAdded) return@launch
                    hasDeletedOrRenamed = true
                    dispatchEditResultIfNeeded()
                    parentFragmentManager.popBackStack()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Delete empty backup error", e)
                    if (isAdded) {
                        Toast.makeText(
                            requireContext(),
                            R.string.operation_failed,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_backup_edit, container, false)
    }

    override fun getDividerInsetStart(): Int {
        return (64 * resources.displayMetrics.density).toInt()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        path = requireArguments().getString("path")
        val currentPath = path
        if (currentPath.isNullOrEmpty()) {
            setEmptyText(getString(R.string.failed_to_load_backup_file))
            setListShown(shown = true, animate = false)
            return
        }

        formatBadge = view.findViewById(R.id.format_badge)
        pathText = view.findViewById<TextView>(R.id.path_text)?.apply {
            setOnClickListener {
                val actualPath = path ?: return@setOnClickListener
                val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), actualPath))
                Toast.makeText(requireContext(), R.string.copy_toast, Toast.LENGTH_SHORT).show()
            }
        }
        countText = view.findViewById(R.id.count_text)

        isIfwFile = currentPath.endsWith(IfwUtil.BACKUP_LOCAL_FILE_EXT)
        val adapter = BackupAdapter(requireContext(), mIconLoader) { visibleCount, totalCount, isFiltered ->
            updateCountText(visibleCount, totalCount, isFiltered)
        }
        mAdapter = adapter
        setAdapter(adapter)
        setEmptyText(getString(R.string.empty))
        initActionbar(1, File(currentPath).name)
        updateStatusHeader()

        loadData()
    }

    override fun onDestroyView() {
        toggleMenuItem = null
        formatBadge = null
        pathText = null
        countText = null
        mAdapter = null
        super.onDestroyView()
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateMenu(menu, inflater)
        setSearchHint(getString(R.string.backup_search_hint))
        inflater.inflate(R.menu.backup_edit, menu)

        toggleMenuItem = menu.findItem(R.id.toggle_name)
        if (!isIfwFile) {
            menu.findItem(R.id.save_as_ifw)?.isVisible = true
        }
        ToolbarStyleHelper.tintMenu(menu, requireContext())
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.toggle_name -> {
                val adapter = mAdapter ?: return true
                val isFullMode = adapter.toggleName()
                toggleMenuItem?.setIcon(
                    if (isFullMode) R.drawable.ic_short_name else R.drawable.ic_full_name_white
                )
                ToolbarStyleHelper.tintMenuItem(toggleMenuItem, requireContext())
                return true
            }
            R.id.save -> {
                save()
                return true
            }
            R.id.rename -> {
                val renameDialog = RenameDialogFragment.newInstance(isIfwFile, path)
                renameDialog.show(parentFragmentManager, "rename")
                return true
            }
            R.id.save_as_ifw -> {
                saveAsIfw()
                return true
            }
        }
        return super.onMenuItemSelected(item)
    }

    override fun onBack() {
        dispatchEditResultIfNeeded()
    }

    private fun dispatchEditResultIfNeeded() {
        if (resultDispatched) return
        resultDispatched = true
        val code = when {
            hasDeletedOrRenamed -> Activity.RESULT_FIRST_USER
            hasSavedContent -> Activity.RESULT_OK
            else -> Activity.RESULT_CANCELED
        }
        val result = Bundle().apply {
            putInt("resultCode", code)
        }
        parentFragmentManager.setFragmentResult("edit_result", result)
    }

    private fun updateStatusHeader() {
        val currentPath = path.orEmpty()
        formatBadge?.setText(if (isIfwFile) R.string.backup_format_ifw else R.string.backup_format_pm)
        pathText?.text = currentPath
    }

    private fun updateCountText(visibleCount: Int, totalCount: Int, isFiltered: Boolean) {
        countText?.text = if (isFiltered) {
            getString(R.string.spref_count_filtered, visibleCount, totalCount)
        } else {
            getString(R.string.backup_components_count, totalCount)
        }
        setEmptyText(
            getString(if (isFiltered && totalCount > 0) R.string.backup_nothing_found else R.string.empty)
        )
    }

    private fun loadData() {
        if (isIfwFile) {
            loadDataIfw()
        } else {
            loadDataNotIfw()
        }
    }

    private fun saveAsIfw() {
        val snapshot = mAdapter?.getAllItemsSnapshot() ?: emptyList()
        if (snapshot.isEmpty()) {
            Toast.makeText(requireContext(), R.string.backup_content_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val currentPath = path ?: return
        val appContext = requireContext().applicationContext

        viewLifecycleOwner.lifecycleScope.launch {
            val fm = parentFragmentManager
            CustomProgressDialogFragment.showProgressDialog("saveToIfw", fm)
            try {
                val newPath = withContext(Dispatchers.IO) {
                    if (!isNewFormat) {
                        fillComponentTypesFromManifests(appContext, snapshot)
                    }
                    val destPath = currentPath + IfwUtil.BACKUP_LOCAL_FILE_EXT
                    saveToIfwFormat(destPath, snapshot)
                    destPath
                }
                if (!isAdded) return@launch
                Toast.makeText(
                    requireContext(),
                    getString(R.string.format_save_path, newPath),
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "saveAsIfw error", e)
                if (isAdded) {
                    Toast.makeText(requireContext(), R.string.operation_failed, Toast.LENGTH_SHORT).show()
                }
            } finally {
                CustomProgressDialogFragment.hideProgressDialog(
                    "saveToIfw",
                    if (isAdded) parentFragmentManager else null
                )
            }
        }
    }

    private fun fillComponentTypesFromManifests(context: Context, entries: List<BackupEntry>) {
        val pm = context.packageManager
        val pkg2Coms = LinkedHashMap<String, MutableList<BackupEntry>>()
        val systemCache = HashMap<String, Boolean>()

        for (entry in entries) {
            val pkg = entry.packageName ?: continue
            val isSys = systemCache.getOrPut(pkg) {
                try {
                    (pm.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_SYSTEM) > 0
                } catch (_: Exception) {
                    return@getOrPut false
                }
            }
            entry.isSystem = isSys
            pkg2Coms.getOrPut(pkg) { ArrayList() }.add(entry)
        }

        val addAssetPath = AssetManager::class.java.getMethod("addAssetPath", String::class.java)
        val name2Com = HashMap<String?, BackupEntry>()
        for ((packageName, coms) in pkg2Coms) {
            name2Com.clear()
            for (entry in coms) {
                val cls = entry.className
                if (cls != null && cls.startsWith(".")) {
                    entry.className = packageName + cls
                }
                name2Com[entry.className] = entry
            }
            try {
                val targetContext = context.createPackageContext(packageName, 0)
                val assetManager = targetContext.assets
                val sourceDir = pm.getApplicationInfo(packageName, 0).sourceDir
                val cookie = addAssetPath.invoke(assetManager, sourceDir) as Int
                val parser = assetManager.openXmlResourceParser(cookie, "AndroidManifest.xml")
                try {
                    val resources = targetContext.resources
                    val innerDepth = parser.depth
                    var type: Int
                    while ((parser.next().also { type = it }) != XmlPullParser.END_DOCUMENT &&
                        (type != XmlPullParser.END_TAG || parser.depth > innerDepth)
                    ) {
                        if (type == XmlPullParser.END_TAG || type == XmlPullParser.TEXT) continue
                        val typeName = parser.name
                        if ("receiver" == typeName || "service" == typeName ||
                            "activity" == typeName || "activity-alias" == typeName
                        ) {
                            val className = Utils.getAttributeValueByName(parser, resources, "name")
                            val entry = name2Com[className] ?: continue
                            when (typeName[0]) {
                                'a' -> entry.cType = IfwUtil.COMPONENT_FLAG_ACTIVITY
                                'r' -> entry.cType = IfwUtil.COMPONENT_FLAG_RECEIVER
                                's' -> entry.cType = IfwUtil.COMPONENT_FLAG_SERVICE
                            }
                        }
                    }
                } finally {
                    parser.close()
                }
            } catch (e: Exception) {
                Log.e(TAG, "parseComType error for $packageName", e)
            }
        }
    }

    /** Загрузка текстового файла бэкапа (не-IFW). */
    private fun loadDataNotIfw() {
        val currentPath = path ?: return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                setListShown(shown = false, animate = true)
                val loaded = withContext(Dispatchers.IO) {
                    val entries = ArrayList<BackupEntry>()
                    val pm = appContext.packageManager
                    val labelCache = HashMap<String, String>()
                    var detectedNewFormat = false

                    BufferedReader(FileReader(currentPath)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            val trimmed = line?.trim().orEmpty()
                            if (trimmed.isEmpty()) continue
                            val parts = trimmed.split("\\s+".toRegex())
                            val componentPart = parts.firstOrNull().orEmpty()
                            val slashIdx = componentPart.indexOf('/')
                            if (slashIdx <= 0 || slashIdx >= componentPart.length - 1) {
                                continue
                            }

                            val entry = BackupEntry()
                            if (parts.size > 1) {
                                val types = parts[1].trim()
                                if (types.length > 1) {
                                    detectedNewFormat = true
                                    entry.isSystem = types[0] == 's'
                                    when (types[1]) {
                                        'a' -> entry.cType = IfwUtil.COMPONENT_FLAG_ACTIVITY
                                        'r' -> entry.cType = IfwUtil.COMPONENT_FLAG_RECEIVER
                                        's' -> entry.cType = IfwUtil.COMPONENT_FLAG_SERVICE
                                    }
                                }
                            }

                            val pkgName = componentPart.substring(0, slashIdx)
                            var clsName = componentPart.substring(slashIdx + 1)
                            if (clsName.startsWith(".")) {
                                clsName = pkgName + clsName
                            }
                            entry.packageName = pkgName
                            entry.className = clsName

                            val appLabel = labelCache[pkgName] ?: try {
                                val aInfo = pm.getApplicationInfo(pkgName, 0)
                                val loadedLabel = aInfo.loadLabel(pm).toString()
                                val resolved = if (TextUtils.isEmpty(loadedLabel)) pkgName else loadedLabel
                                labelCache[pkgName] = resolved
                                resolved
                            } catch (_: PackageManager.NameNotFoundException) {
                                null
                            }

                            if (appLabel != null) {
                                entry.appName = appLabel
                                entries.add(entry)
                            }
                        }
                    }
                    Pair(detectedNewFormat, entries)
                }
                if (!isAdded) return@launch
                isNewFormat = loaded.first
                setListShown(shown = true, animate = true)
                mAdapter?.setData(loaded.second)
                if (loaded.second.isEmpty()) {
                    handleEmptyBackupFile()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "loadDataNotIfw error", e)
                if (isAdded) {
                    setListShown(shown = true, animate = false)
                    setEmptyText(getString(R.string.failed_to_load_backup_file))
                    Toast.makeText(
                        requireContext(),
                        R.string.failed_to_load_backup_file,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun loadDataIfw() {
        val currentPath = path ?: return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                setListShown(shown = false, animate = true)
                val result = withContext(Dispatchers.IO) {
                    fun collectComponents(
                        out: MutableList<BackupEntry>,
                        componentMap: MutableMap<*, MutableSet<String?>>?,
                        appName: String,
                        pkgName: String,
                        cType: Int
                    ) {
                        val componentSet = componentMap?.get(pkgName) ?: return
                        for (comp in componentSet) {
                            if (comp.isNullOrEmpty()) continue
                            out.add(BackupEntry().apply {
                                this.appName = appName
                                this.className = comp
                                this.packageName = pkgName
                                this.cType = cType
                            })
                        }
                    }

                    val dir = File(appContext.externalCacheDir, UUID.randomUUID().toString())
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw IOException("Failed to create temp dir: ${dir.absolutePath}")
                    }
                    try {
                        ZipUtil.unzip(currentPath, dir)
                        val files = dir.listFiles { _, name ->
                            name.endsWith(IfwUtil.BACKUP_SYSTEM_FILE_EXT_OF_MINE)
                        } ?: emptyArray()

                        val entries = ArrayList<BackupEntry>()
                        val pm = appContext.packageManager
                        for (f in files) {
                            val pkgName = f.name.substring(
                                0,
                                f.name.length - IfwUtil.BACKUP_SYSTEM_FILE_EXT_OF_MINE.length
                            )
                            val aInfo = try {
                                pm.getApplicationInfo(pkgName, 0)
                            } catch (_: PackageManager.NameNotFoundException) {
                                continue
                            }
                            val appLabel = aInfo.loadLabel(pm).toString().ifEmpty { pkgName }
                            val ifwEntry = IfwUtil.parseIfwFile(IfwUtil.COMPONENT_FLAG_ALL, pkgName, f)
                            collectComponents(
                                entries,
                                ifwEntry.serviceMap,
                                appLabel,
                                pkgName,
                                IfwUtil.COMPONENT_FLAG_SERVICE
                            )
                            collectComponents(
                                entries,
                                ifwEntry.receiverMap,
                                appLabel,
                                pkgName,
                                IfwUtil.COMPONENT_FLAG_RECEIVER
                            )
                            collectComponents(
                                entries,
                                ifwEntry.activityMap,
                                appLabel,
                                pkgName,
                                IfwUtil.COMPONENT_FLAG_ACTIVITY
                            )
                        }
                        entries
                    } finally {
                        Utils.deleteFile(dir)
                    }
                }
                if (!isAdded) return@launch
                setListShown(shown = true, animate = true)
                mAdapter?.setData(result)
                if (result.isEmpty()) {
                    handleEmptyBackupFile()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "loadDataIfw error", e)
                if (isAdded) {
                    setListShown(shown = true, animate = false)
                    setEmptyText(getString(R.string.failed_to_load_backup_file))
                    Toast.makeText(
                        requireContext(),
                        R.string.failed_to_load_backup_file,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun save() {
        val currentPath = path ?: return
        val snapshot = mAdapter?.getAllItemsSnapshot() ?: emptyList()
        if (snapshot.isEmpty()) {
            handleEmptyBackupFile()
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val fm = parentFragmentManager
            CustomProgressDialogFragment.showProgressDialog("save", fm)
            try {
                withContext(Dispatchers.IO) {
                    if (isIfwFile) {
                        saveToIfwFormat(currentPath, snapshot)
                    } else {
                        saveNoIfw(currentPath, snapshot)
                    }
                }
                hasSavedContent = true
                if (isAdded) {
                    Toast.makeText(
                        requireContext(),
                        R.string.operation_done,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "save error", e)
                if (isAdded) {
                    Toast.makeText(requireContext(), R.string.operation_failed, Toast.LENGTH_SHORT).show()
                }
            } finally {
                CustomProgressDialogFragment.hideProgressDialog(
                    "save",
                    if (isAdded) parentFragmentManager else null
                )
            }
        }
    }

    @Throws(Exception::class)
    private fun saveToIfwFormat(destIfwPath: String, entries: List<BackupEntry>) {
        val appContext = requireContext().applicationContext
        val dir = File(appContext.externalCacheDir, UUID.randomUUID().toString())
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("Failed to create temp dir: ${dir.absolutePath}")
        }
        try {
            val grouped = entries
                .filter { !it.packageName.isNullOrEmpty() }
                .groupBy { it.packageName!! }
            for ((pkgName, pkgEntries) in grouped) {
                IfwUtil.saveComponentIfwToLocal(
                    pkgName,
                    pkgEntries.toMutableList(),
                    dir.absolutePath
                )
            }
            val files = dir.listFiles() ?: emptyArray()
            ZipUtil.zip(files, destIfwPath)
        } finally {
            Utils.deleteFile(dir)
        }
    }

    @Throws(IOException::class)
    private fun saveNoIfw(destPath: String, entries: List<BackupEntry>) {
        val sb = StringBuilder()
        for (entry in entries) {
            val pkg = entry.packageName ?: continue
            val cls = entry.className ?: continue
            sb.append(pkg).append('/').append(cls)
            val typeChar = when (entry.cType) {
                IfwUtil.COMPONENT_FLAG_ACTIVITY -> 'a'
                IfwUtil.COMPONENT_FLAG_RECEIVER -> 'r'
                IfwUtil.COMPONENT_FLAG_SERVICE -> 's'
                else -> null
            }
            if (typeChar != null) {
                sb.append(' ')
                    .append(if (entry.isSystem) 's' else '3')
                    .append(typeChar)
            }
            sb.append('\n')
        }
        FileWriter(destPath).use { writer ->
            writer.write(sb.toString())
        }
    }

    private fun handleEmptyBackupFile() {
        if (!isAdded || childFragmentManager.findFragmentByTag(REQUEST_DELETE_EMPTY) != null) return
        EnsureDialogFragment.newInstance(
            title = getString(R.string.backup_empty_title),
            message = getString(R.string.hint_delete_empty_backup_file),
            requestKey = REQUEST_DELETE_EMPTY,
            positiveButtonRes = R.string.delete,
            isDanger = true
        ).show(childFragmentManager, REQUEST_DELETE_EMPTY)
    }

    private class BackupAdapter(
        private val context: Context,
        private val iconLoader: ApkIconLoader,
        private val onCountChanged: (visibleCount: Int, totalCount: Int, isFiltered: Boolean) -> Unit
    ) : RecyclerView.Adapter<BackupViewHolder>(), Filterable {
        private val allItems = ArrayList<BackupEntry>()
        private val visibleItems = ArrayList<BackupEntry>()
        private var currentQuery = ""
        private var isFullName = false

        fun setData(list: List<BackupEntry>) {
            synchronized(allItems) {
                allItems.clear()
                allItems.addAll(list)
            }
            applyFilter(currentQuery)
        }

        fun getAllItemsSnapshot(): List<BackupEntry> = synchronized(allItems) {
            ArrayList(allItems)
        }

        fun toggleName(): Boolean {
            isFullName = !isFullName
            notifyDataSetChanged()
            return isFullName
        }

        private fun applyFilter(query: String) {
            currentQuery = query.trim()
            val snapshot = getAllItemsSnapshot()
            visibleItems.clear()
            if (currentQuery.isEmpty()) {
                visibleItems.addAll(snapshot)
            } else {
                val lower = currentQuery.lowercase(Locale.getDefault())
                for (entry in snapshot) {
                    val matchApp = entry.appName?.lowercase(Locale.getDefault())?.contains(lower) == true
                    val matchPkg = entry.packageName?.lowercase(Locale.getDefault())?.contains(lower) == true
                    val matchCls = entry.className?.lowercase(Locale.getDefault())?.contains(lower) == true
                    if (matchApp || matchPkg || matchCls) {
                        visibleItems.add(entry)
                    }
                }
            }
            notifyDataSetChanged()
            onCountChanged(visibleItems.size, snapshot.size, currentQuery.isNotEmpty())
        }

        override fun getFilter(): Filter = object : Filter() {
            override fun performFiltering(constraint: CharSequence?): FilterResults {
                val q = constraint?.toString()?.trim().orEmpty()
                val snapshot = getAllItemsSnapshot()
                val filtered = if (q.isEmpty()) {
                    snapshot
                } else {
                    val lower = q.lowercase(Locale.getDefault())
                    snapshot.filterTo(ArrayList()) { entry ->
                        entry.appName?.lowercase(Locale.getDefault())?.contains(lower) == true ||
                            entry.packageName?.lowercase(Locale.getDefault())?.contains(lower) == true ||
                            entry.className?.lowercase(Locale.getDefault())?.contains(lower) == true
                    }
                }
                return FilterResults().apply {
                    values = filtered
                    count = filtered.size
                }
            }

            @Suppress("UNCHECKED_CAST")
            override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
                currentQuery = constraint?.toString()?.trim().orEmpty()
                visibleItems.clear()
                val list = results?.values as? List<BackupEntry>
                if (list != null) {
                    visibleItems.addAll(list)
                }
                val total = synchronized(allItems) { allItems.size }
                notifyDataSetChanged()
                onCountChanged(visibleItems.size, total, currentQuery.isNotEmpty())
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BackupViewHolder {
            val row = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_backup_component_list, parent, false)
            return BackupViewHolder(row)
        }

        override fun onBindViewHolder(holder: BackupViewHolder, position: Int) {
            val entry = visibleItems[position]
            val cn = entry.className
            holder.className.text = if (isFullName || cn == null) {
                cn
            } else {
                cn.substring(cn.lastIndexOf('.') + 1)
            }
            holder.appName.text = entry.appName

            val typeText = when (entry.cType) {
                IfwUtil.COMPONENT_FLAG_ACTIVITY -> context.getString(R.string.backup_type_activity)
                IfwUtil.COMPONENT_FLAG_SERVICE -> context.getString(R.string.backup_type_service)
                IfwUtil.COMPONENT_FLAG_RECEIVER -> context.getString(R.string.backup_type_receiver)
                else -> null
            }
            if (typeText != null) {
                holder.componentType.text = typeText
                holder.componentType.visibility = View.VISIBLE
            } else {
                holder.componentType.visibility = View.GONE
            }

            iconLoader.load(context, entry.packageName, holder.icon)

            holder.close.setOnClickListener {
                val adapterPos = holder.bindingAdapterPosition
                if (adapterPos == RecyclerView.NO_POSITION || adapterPos >= visibleItems.size) {
                    return@setOnClickListener
                }
                val removed = visibleItems.removeAt(adapterPos)
                val total = synchronized(allItems) {
                    val allIdx = allItems.indexOfFirst { it === removed }
                    if (allIdx >= 0) {
                        allItems.removeAt(allIdx)
                    }
                    allItems.size
                }
                notifyItemRemoved(adapterPos)
                onCountChanged(visibleItems.size, total, currentQuery.isNotEmpty())
            }
        }

        override fun getItemCount(): Int = visibleItems.size
    }

    class BackupViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val appName: TextView = itemView.findViewById(R.id.app_name)
        val componentType: TextView = itemView.findViewById(R.id.component_type)
        val className: TextView = itemView.findViewById(R.id.class_name)
        val close: ImageButton = itemView.findViewById(R.id.close)
        val icon: ImageView = itemView.findViewById(R.id.icon)
    }

    companion object {
        private const val TAG = "BackupEditFragment"
        private const val REQUEST_DELETE_EMPTY = "backup_delete_empty"
    }
}
