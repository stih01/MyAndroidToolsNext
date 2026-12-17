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
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R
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
    private var directoryPath: String? = null
    private var mAdapter: FileAdapter? = null
    private var type = 0
    private var loadJob: Job? = null

    override fun getDividerInsetStart(): Int {
        // 14dp paddingStart + 36dp icon + 12dp marginEnd = 62dp
        return (62f * resources.displayMetrics.density).toInt()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arguments?.let { data ->
            packageName = data.getString("packageName")
            directoryPath = data.getString("directoryPath")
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
            view.findViewById<Toolbar?>(R.id.toolbar)?.subtitle = directoryPath
        }
        setSearchHint(getString(R.string.data_files_search_hint))
        startLoadFiles()
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        mAdapter = null
        super.onDestroyView()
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
        val dir = directoryPath
        if (dir.isNullOrEmpty()) {
            setEmptyText(getString(R.string.no_files_found))
            mAdapter?.setList(emptyList())
            setListShown(shown = true, animate = false)
            return
        }
        loadJob?.cancel()
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            setListShown(shown = false, animate = true)
            try {
                val result = withContext(Dispatchers.IO) {
                    if (!RootUtil.isRootGrantedOrInit()) return@withContext null

                    val cmd = RootUtil.wrapRootFsCommand(
                        "find ${RootUtil.quoteSh(dir)} -maxdepth 1 -not -type d 2>/dev/null"
                    )
                    val fileList = RootUtil.runRootCommandForResult(cmd) ?: return@withContext null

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
                    entries.sortWith { a, b -> a.name.compareTo(b.name, ignoreCase = true) }
                    entries
                }
                setListShown(true, isResumed)
                if (result == null) {
                    setEmptyText(getString(R.string.failed_to_gain_root))
                    mAdapter?.setList(emptyList())
                } else {
                    if (result.isEmpty()) {
                        setEmptyText(getString(R.string.no_files_found))
                    } else {
                        setEmptyText(getString(R.string.empty))
                    }
                    mAdapter?.setList(result)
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
                mAdapter?.setList(emptyList())
                setListShown(shown = true, animate = true)
            }
        }
    }

    private class FileEntry(
        val fileDir: String,
        val name: String,
        var hasWal: Boolean = false
    )

    private class FileAdapter(
        private val context: Context,
        private val fragment: DataFileListFragment
    ) : RecyclerView.Adapter<VHolder>(), Filterable {
        private val mLock = Any()
        private var list: MutableList<FileEntry> = ArrayList()
        private var originalData: MutableList<FileEntry>? = null
        private var mFilter: FileFilter? = null

        fun setList(newList: List<FileEntry>?) {
            list = ArrayList()
            if (newList != null) list.addAll(newList)
            synchronized(mLock) {
                originalData = null
            }
            notifyDataSetChanged()
        }

        fun getItem(pos: Int): FileEntry = list[pos]

        override fun getItemCount(): Int = list.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VHolder {
            return fragment.VHolder(
                LayoutInflater.from(context).inflate(R.layout.item_data_in_app_list, parent, false)
            )
        }

        override fun onBindViewHolder(holder: VHolder, position: Int) {
            val item = list[position]
            holder.textView.text = item.name
            holder.descView.visibility = View.GONE
            if (fragment.type == 1 && item.hasWal) {
                holder.badgeView.visibility = View.VISIBLE
                holder.badgeView.setText(R.string.data_badge_wal)
            } else {
                holder.badgeView.visibility = View.GONE
            }
        }

        override fun getFilter(): Filter {
            if (mFilter == null) mFilter = FileFilter()
            return mFilter!!
        }

        private inner class FileFilter : Filter() {
            @Suppress("UNCHECKED_CAST")
            override fun publishResults(constraint: CharSequence?, results: FilterResults) {
                list = (results.values as? MutableList<FileEntry>) ?: ArrayList()
                notifyDataSetChanged()
            }

            override fun performFiltering(constraint: CharSequence?): FilterResults {
                val snapshot: List<FileEntry>
                synchronized(mLock) {
                    if (originalData == null) originalData = ArrayList(list)
                    snapshot = ArrayList(originalData!!)
                }
                val filtered = ListQueryFilter.filter(snapshot, constraint) { entry, query ->
                    entry.name.lowercase(Locale.getDefault()).contains(query)
                }
                return FilterResults().apply {
                    values = filtered.toMutableList()
                    count = filtered.size
                }
            }
        }
    }

    private inner class VHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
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
                val file = mAdapter?.getItem(pos) ?: return@setOnClickListener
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

        fun newInstance(args: Bundle?): DataFileListFragment {
            return DataFileListFragment().apply {
                arguments = args
            }
        }
    }
}
