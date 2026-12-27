package myandroidtools.next.feature.data

import android.content.Context
import android.content.res.ColorStateList
import android.os.Bundle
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
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R
import myandroidtools.next.core.ui.base.BaseActivity
import myandroidtools.next.core.ui.list.ListQueryFilter
import myandroidtools.next.core.ui.base.SearchWithToolbarRecyclerFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.ui.theme.UiUtils

class DataFileListFragment : SearchWithToolbarRecyclerFragment() {
    private var packageName: String? = null
    private var ceDirectoryPath: String? = null
    private var deDirectoryPath: String? = null
    private var toolbarView: Toolbar? = null
    private var mAdapter: FileAdapter? = null
    private var type = 0
    private var loadJob: Job? = null
    private var loadedChannel: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arguments?.let { data ->
            packageName = data.getString("packageName")
            ceDirectoryPath = data.getString("ceDirectoryPath")
            deDirectoryPath = data.getString("deDirectoryPath")
            if (ceDirectoryPath.isNullOrEmpty() && deDirectoryPath.isNullOrEmpty()) {
                val legacyDir = data.getString("directoryPath")
                if (!legacyDir.isNullOrEmpty()) {
                    if (legacyDir.startsWith("/data/user_de/")) {
                        deDirectoryPath = legacyDir
                    } else {
                        ceDirectoryPath = legacyDir
                    }
                }
            }
            type = data.getInt("type")
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        mAdapter = FileAdapter(requireContext(), this)
        setAdapter(mAdapter)

        arguments?.let { data ->
            initActionbar(1, data.getString("title"))
            setToolbarLogo(packageName)
            toolbarView = view.findViewById(R.id.toolbar)
            updateSubtitle(null)
        }
        setSearchHint(getString(R.string.data_files_search_hint))
        startLoadFiles()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                RootUtil.channelFlow.collect { channel ->
                    if (loadedChannel != null && loadedChannel != channel) {
                        startLoadFiles()
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        toolbarView = null
        mAdapter = null
        super.onDestroyView()
    }

    private fun updateSubtitle(sections: List<StorageSection>?) {
        val tb = toolbarView ?: return
        tb.subtitle = when {
            sections == null -> {
                val hasCe = !ceDirectoryPath.isNullOrEmpty()
                val hasDe = !deDirectoryPath.isNullOrEmpty()
                if (hasCe && hasDe) packageName else (ceDirectoryPath ?: deDirectoryPath ?: packageName)
            }
            sections.size == 1 -> sections[0].dir
            sections.size >= 2 -> packageName
            else -> {
                val hasCe = !ceDirectoryPath.isNullOrEmpty()
                val hasDe = !deDirectoryPath.isNullOrEmpty()
                if (hasCe && hasDe) packageName else (ceDirectoryPath ?: deDirectoryPath ?: packageName)
            }
        }
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateMenu(menu, inflater)
        menu.add(0, R.id.data_refresh, 1, R.string.refresh).apply {
            setIcon(R.drawable.ic_refresh_white)
            setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.data_refresh) {
            startLoadFiles()
            return true
        }
        return super.onMenuItemSelected(item)
    }

    private fun startLoadFiles() {
        val dirsToScan = ArrayList<Pair<Boolean, String>>(2).apply {
            val ce = ceDirectoryPath
            val de = deDirectoryPath
            if (!ce.isNullOrEmpty()) add(false to ce)
            if (!de.isNullOrEmpty()) add(true to de)
        }
        if (dirsToScan.isEmpty()) {
            setEmptyText(getString(R.string.no_files_found))
            mAdapter?.setSections(emptyList())
            setListShown(shown = true, animate = false)
            return
        }
        loadJob?.cancel()
        val taskChannel = RootUtil.channelFlow.value
        val useShizuku = taskChannel == BaseActivity.PM_CHANNEL_SHIZUKU
        if (useShizuku) {
            loadedChannel = taskChannel
            setEmptyText(getString(R.string.data_requires_root))
            mAdapter?.setSections(emptyList())
            setListShown(shown = true, animate = false)
            return
        }
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            setListShown(shown = false, animate = true)
            try {
                val result = withContext(Dispatchers.IO) {
                    if (!RootUtil.isRootGrantedOrInit()) return@withContext null

                    var anyCommandSucceeded = false
                    val sections = ArrayList<StorageSection>(dirsToScan.size)

                    for ((isDe, dir) in dirsToScan) {
                        val cmd = RootUtil.wrapRootFsCommand(
                            "find ${RootUtil.quoteSh(dir)} -maxdepth 1 -not -type d 2>/dev/null; true"
                        )
                        val fileList = RootUtil.runRootCommandForResult(cmd) ?: continue
                        anyCommandSucceeded = true

                        val entries = ArrayList<FileEntry>()
                        val walFiles = HashSet<String>()

                        for (fullPath in fileList) {
                            if (fullPath.isNullOrBlank()) continue
                            val fileName = fullPath.substring(fullPath.lastIndexOf("/") + 1)
                            if (type == 1) { // Databases
                                if (fileName.endsWith("-journal") || fileName.endsWith("-shm")) continue
                                if (fileName.endsWith("-wal")) {
                                    walFiles.add(fullPath)
                                    continue
                                }
                            }
                            entries.add(
                                FileEntry(
                                    fileDir = dir,
                                    name = fileName
                                )
                            )
                        }
                        if (type == 1) {
                            for (entry in entries) {
                                if (walFiles.contains("${entry.fileDir}/${entry.name}-wal")) {
                                    entry.hasWal = true
                                }
                            }
                        }
                        if (entries.isNotEmpty()) {
                            entries.sortWith { a, b -> a.name.compareTo(b.name, ignoreCase = true) }
                            sections.add(StorageSection(isDe = isDe, dir = dir, files = entries))
                        }
                    }

                    if (!anyCommandSucceeded) return@withContext null
                    sections
                }
                loadedChannel = taskChannel
                setListShown(true, isResumed)
                if (result == null) {
                    setEmptyText(getString(R.string.failed_to_gain_root))
                    mAdapter?.setSections(emptyList())
                } else {
                    updateSubtitle(result)
                    if (result.isEmpty()) {
                        setEmptyText(getString(R.string.no_files_found))
                    } else {
                        setEmptyText(getString(R.string.empty))
                    }
                    mAdapter?.setSections(result)
                    val currentQuery = searchView?.query
                    if (!TextUtils.isEmpty(currentQuery)) {
                        mAdapter?.filter?.filter(currentQuery)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load files failed", e)
                setEmptyText(getString(R.string.failed_to_gain_root))
                mAdapter?.setSections(emptyList())
                setListShown(shown = true, animate = true)
            }
        }
    }

    private class StorageSection(
        val isDe: Boolean,
        val dir: String,
        val files: List<FileEntry>
    )

    private class FileEntry(
        val fileDir: String,
        val name: String,
        var hasWal: Boolean = false
    )

    private sealed class ListRow {
        class Header(val isDe: Boolean, val dir: String) : ListRow()
        class FileItem(val entry: FileEntry) : ListRow()
    }

    private class FileAdapter(
        private val context: Context,
        private val fragment: DataFileListFragment
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>(), Filterable {
        private val mLock = Any()
        private var allSections: List<StorageSection> = emptyList()
        private var showHeaders: Boolean = false
        private var rows: MutableList<ListRow> = ArrayList()
        private var mFilter: FileFilter? = null

        fun setSections(newSections: List<StorageSection>) {
            synchronized(mLock) {
                allSections = newSections
                showHeaders = newSections.size >= 2
            }
            rows = buildRows(newSections, showHeaders, null)
            notifyDataSetChanged()
        }

        fun getRow(pos: Int): ListRow = rows[pos]

        override fun getItemCount(): Int = rows.size

        override fun getItemViewType(position: Int): Int = when (rows[position]) {
            is ListRow.Header -> VIEW_TYPE_HEADER
            is ListRow.FileItem -> VIEW_TYPE_FILE
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(context)
            return if (viewType == VIEW_TYPE_HEADER) {
                HeaderHolder(inflater.inflate(R.layout.item_data_storage_header, parent, false))
            } else {
                fragment.FileHolder(inflater.inflate(R.layout.item_data_in_app_list, parent, false))
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is ListRow.Header -> {
                    val h = holder as HeaderHolder
                    h.title.setText(if (row.isDe) R.string.data_storage_de else R.string.data_storage_ce)
                    h.path.text = row.dir
                }
                is ListRow.FileItem -> {
                    val h = holder as FileHolder
                    val item = row.entry
                    h.textView.text = item.name
                    h.descView.visibility = View.GONE
                    if (fragment.type == 1 && item.hasWal) {
                        h.badgeView.visibility = View.VISIBLE
                        h.badgeView.setText(R.string.data_badge_wal)
                    } else {
                        h.badgeView.visibility = View.GONE
                    }
                }
            }
        }

        override fun getFilter(): Filter {
            if (mFilter == null) mFilter = FileFilter()
            return mFilter!!
        }

        private fun buildRows(
            sections: List<StorageSection>,
            withHeaders: Boolean,
            constraint: CharSequence?
        ): MutableList<ListRow> {
            val result = ArrayList<ListRow>()
            for (section in sections) {
                val matched = ListQueryFilter.filter(section.files, constraint) { entry, query ->
                    entry.name.lowercase(Locale.getDefault()).contains(query)
                }
                if (matched.isEmpty()) continue
                if (withHeaders) {
                    result.add(ListRow.Header(isDe = section.isDe, dir = section.dir))
                }
                for (entry in matched) {
                    result.add(ListRow.FileItem(entry))
                }
            }
            return result
        }

        private inner class FileFilter : Filter() {
            @Suppress("UNCHECKED_CAST")
            override fun publishResults(constraint: CharSequence?, results: FilterResults) {
                rows = (results.values as? MutableList<ListRow>) ?: ArrayList()
                notifyDataSetChanged()
            }

            override fun performFiltering(constraint: CharSequence?): FilterResults {
                val sectionsSnapshot: List<StorageSection>
                val headersSnapshot: Boolean
                synchronized(mLock) {
                    sectionsSnapshot = allSections
                    headersSnapshot = showHeaders
                }
                val filteredRows = buildRows(sectionsSnapshot, headersSnapshot, constraint)
                return FilterResults().apply {
                    values = filteredRows
                    count = filteredRows.size
                }
            }
        }
    }

    private class HeaderHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val title: TextView = itemView.findViewById(R.id.header_title)
        val path: TextView = itemView.findViewById(R.id.header_path)
    }

    private inner class FileHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val textView: TextView = itemView.findViewById(R.id.name)
        val descView: TextView = itemView.findViewById(R.id.desc)
        val badgeView: TextView = itemView.findViewById(R.id.badge)

        init {
            val icon = itemView.findViewById<ImageView>(R.id.icon)
            val density = itemView.resources.displayMetrics.density
            if (type == 1) {
                val pad = (2f * density).toInt()
                icon.setPadding(pad, pad, pad, pad)
                icon.setImageResource(R.drawable.ic_sqlite)
                ImageViewCompat.setImageTintList(icon, null)
            } else {
                val pad = (4f * density).toInt()
                icon.setPadding(pad, pad, pad, pad)
                icon.setImageResource(R.drawable.ic_description_white_24dp)
                val tint = UiUtils.getColorFromAttr(itemView.context, R.attr.matTextSecondaryColor)
                ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(tint))
            }

            itemView.setOnClickListener {
                val sv = searchView
                val imm = itemView.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager?
                if (imm != null && sv != null) {
                    imm.hideSoftInputFromWindow(sv.windowToken, 0)
                }
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val row = mAdapter?.getRow(pos) as? ListRow.FileItem ?: return@setOnClickListener
                val file = row.entry
                val args = Bundle().apply {
                    putString("packageName", packageName)
                    putString("name", file.name)
                    putString("dir", file.fileDir)
                    putBoolean("hasWal", file.hasWal)
                    putString("title", file.name)
                }

                val activity = activity as AppCompatActivity? ?: return@setOnClickListener
                activity.supportFragmentManager.beginTransaction()
                    .replace(
                        R.id.content,
                        if (type == 0) SharedPreferencesFragment.newInstance(args)
                        else TableListFragment.newInstance(args)
                    )
                    .addToBackStack(null)
                    .commit()
            }
        }
    }

    companion object {
        private const val TAG = "DataFileListFragment"
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_FILE = 1

        fun newInstance(args: Bundle?): DataFileListFragment {
            return DataFileListFragment().apply {
                arguments = args
            }
        }
    }
}
