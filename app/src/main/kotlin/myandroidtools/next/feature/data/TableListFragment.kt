package myandroidtools.next.feature.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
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
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.FragmentTransaction
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.MatApp
import myandroidtools.next.R
import myandroidtools.next.core.ui.base.SearchWithToolbarRecyclerFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import myandroidtools.next.core.ui.dialog.EnsureDialogFragment
import myandroidtools.next.core.data.DataFileHelper
import myandroidtools.next.core.privileges.RootUtil

class TableListFragment : SearchWithToolbarRecyclerFragment() {
    private var mAdapter: TableAdapter? = null
    private var packageName: String? = null
    private var name: String? = null
    private var sourceDir: String? = null
    private var hasWal = false
    private var directFileAccess = false
    private var loadJob: Job? = null
    private var pathText: TextView? = null
    private var countText: TextView? = null

    private val fullDbPath: String
        get() = if (sourceDir.isNullOrEmpty()) name.orEmpty() else "$sourceDir/$name"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = arguments
        if (data != null) {
            packageName = data.getString("packageName")
            name = data.getString("name")
            sourceDir = data.getString("dir")
            hasWal = data.getBoolean("hasWal", false)
            directFileAccess = data.getBoolean("directFileAccess", false)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_table_list, container, false)
    }

    override fun getDividerInsetStart(): Int =
        (50 * resources.displayMetrics.density).toInt()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext()
        mAdapter = TableAdapter(ctx)
        setAdapter(mAdapter)

        initActionbar(1, name)
        setToolbarLogo(packageName)

        pathText = view.findViewById(R.id.path_text)
        countText = view.findViewById(R.id.count_text)
        val path = fullDbPath
        pathText?.text = path
        pathText?.setOnClickListener {
            val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager?
            cm?.setPrimaryClip(ClipData.newPlainText("db_path", path))
            Toast.makeText(requireContext(), R.string.copy_toast, Toast.LENGTH_SHORT).show()
        }

        setSearchHint(getString(R.string.db_tables_search_hint))
        registerDropTableListener()
        startLoadTableNames(true)
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        pathText = null
        countText = null
        mAdapter = null
        super.onDestroyView()
    }

    override fun onDestroy() {
        val tempPath = context?.let { DataFileHelper.getTempDBPath(it) }
        val tempWalPath = context?.let { DataFileHelper.getTempDBWalPath(it) }
        super.onDestroy()
        if (tempPath != null || tempWalPath != null) {
            MatApp.appScope.launch(Dispatchers.IO) {
                try {
                    if (tempWalPath != null) DataFileHelper.deleteFile(File(tempWalPath))
                    if (tempPath != null) {
                        DataFileHelper.deleteFile(File(tempPath))
                        DataFileHelper.deleteFile(File("$tempPath-shm"))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to delete temp DB files", e)
                }
            }
        }
    }

    private fun registerDropTableListener() {
        childFragmentManager.setFragmentResultListener(
            REQ_DROP_TABLE,
            viewLifecycleOwner
        ) { _, bundle ->
            if (!bundle.getBoolean(EnsureDialogFragment.KEY_CONFIRMED, false)) return@setFragmentResultListener
            val tableName = bundle.getString(KEY_TABLE_NAME) ?: return@setFragmentResultListener
            dropTable(tableName)
        }
    }

    private fun dropTable(tableName: String) {
        if ("sqlite_sequence" == tableName) return
        val appContext = requireContext().applicationContext
        val targetPath = fullDbPath
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    SQLiteDatabase.openDatabase(
                        DataFileHelper.getTempDBPath(appContext),
                        null,
                        SQLiteDatabase.OPEN_READWRITE
                    ).use { db ->
                        db.execSQL("DROP TABLE ${DataFileHelper.quoteSqlId(tableName)}")
                    }
                    DataFileHelper.saveTempDbToSource(appContext, targetPath, hasWal, directFileAccess)
                }
                Toast.makeText(requireContext(), R.string.db_deleted, Toast.LENGTH_SHORT).show()
                startLoadTableNames(false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Drop table failed: $tableName", e)
                Toast.makeText(
                    requireContext(),
                    e.message ?: getString(R.string.spref_save_failed),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateMenu(menu, inflater)
        setSearchHint(getString(R.string.db_tables_search_hint))
        menu.add(0, R.id.db_refresh, 0, R.string.refresh)
            .setIcon(R.drawable.ic_refresh_white)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.db_refresh -> {
                startLoadTableNames(true)
                true
            }
            else -> super.onMenuItemSelected(item)
        }
    }

    private fun startLoadTableNames(copyFromSource: Boolean) {
        loadJob?.cancel()
        val appContext = requireContext().applicationContext
        val targetPath = fullDbPath
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            setListShown(shown = false, animate = true)
            try {
                val result = withContext(Dispatchers.IO) {
                    if (copyFromSource) {
                        if (!directFileAccess && !RootUtil.isRootGrantedOrInit()) {
                            return@withContext LoadOutcome.RootError
                        }
                        if (directFileAccess && !hasWal) {
                            hasWal = File("$targetPath-wal").exists()
                        }
                        if (!DataFileHelper.copyDbToTemp(appContext, targetPath, hasWal, directFileAccess)) {
                            return@withContext LoadOutcome.CopyError
                        }
                    }
                    val list = ArrayList<String>()
                    try {
                        SQLiteDatabase.openDatabase(
                            DataFileHelper.getTempDBPath(appContext),
                            null,
                            SQLiteDatabase.OPEN_READONLY
                        ).use { db ->
                            db.rawQuery(
                                "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name COLLATE NOCASE",
                                null
                            ).use { cursor ->
                                while (cursor.moveToNext()) {
                                    cursor.getString(0)?.let { list.add(it) }
                                }
                            }
                        }
                    } catch (_: SQLiteException) {
                        return@withContext LoadOutcome.InvalidDb
                    }
                    LoadOutcome.Success(list)
                }

                when (result) {
                    LoadOutcome.RootError -> {
                        setEmptyText(getString(R.string.failed_to_gain_root))
                        mAdapter?.setData(emptyList())
                        updateStatusCount(0, 0)
                        setListShown(shown = true, animate = isResumed)
                        Toast.makeText(requireContext(), R.string.failed_to_gain_root, Toast.LENGTH_SHORT).show()
                    }
                    LoadOutcome.CopyError -> {
                        val errRes = if (directFileAccess) R.string.spref_load_failed else R.string.failed_to_gain_root
                        setEmptyText(getString(errRes))
                        mAdapter?.setData(emptyList())
                        updateStatusCount(0, 0)
                        setListShown(shown = true, animate = isResumed)
                        Toast.makeText(requireContext(), errRes, Toast.LENGTH_SHORT).show()
                    }
                    LoadOutcome.InvalidDb -> {
                        setListShown(shown = true, animate = false)
                        Toast.makeText(requireContext(), R.string.invalid_db_file, Toast.LENGTH_SHORT).show()
                        if (parentFragmentManager.backStackEntryCount > 0) {
                            parentFragmentManager.popBackStack()
                        }
                    }
                    is LoadOutcome.Success -> {
                        setEmptyText(getString(R.string.db_no_tables))
                        mAdapter?.setData(result.tables)
                        val currentQuery = searchView?.query
                        if (!TextUtils.isEmpty(currentQuery)) {
                            mAdapter?.filter?.filter(currentQuery)
                        } else {
                            updateStatusCount(result.tables.size, result.tables.size)
                        }
                        setListShown(shown = true, animate = isResumed)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load table names failed", e)
                setEmptyText(getString(R.string.spref_load_failed))
                updateStatusCount(0, 0)
                setListShown(shown = true, animate = true)
            }
        }
    }

    private fun updateStatusCount(visibleCount: Int, totalCount: Int) {
        countText?.text = if (visibleCount == totalCount) {
            getString(R.string.db_table_count, totalCount)
        } else {
            getString(R.string.spref_count_filtered, visibleCount, totalCount)
        }
    }

    private sealed class LoadOutcome {
        data object RootError : LoadOutcome()
        data object CopyError : LoadOutcome()
        data object InvalidDb : LoadOutcome()
        data class Success(val tables: List<String>) : LoadOutcome()
    }

    private inner class TableAdapter(private val context: Context) :
        RecyclerView.Adapter<VHolder>(), Filterable {
        private val allTables = ArrayList<String>()
        private val filteredTables = ArrayList<String>()
        private var currentQuery: String? = null

        fun setData(newList: List<String>) {
            allTables.clear()
            allTables.addAll(newList)
            applyFilter(currentQuery)
        }

        private fun applyFilter(constraint: CharSequence?) {
            val query = constraint?.toString()?.trim().orEmpty()
            currentQuery = query.ifEmpty { null }
            filteredTables.clear()
            if (query.isEmpty()) {
                filteredTables.addAll(allTables)
            } else {
                val lower = query.lowercase()
                for (table in allTables) {
                    if (table.lowercase().contains(lower)) {
                        filteredTables.add(table)
                    }
                }
            }
            notifyDataSetChanged()
            if (allTables.isNotEmpty() && filteredTables.isEmpty() && query.isNotEmpty()) {
                setEmptyText(getString(R.string.db_nothing_found))
            } else {
                setEmptyText(getString(R.string.db_no_tables))
            }
            updateStatusCount(filteredTables.size, allTables.size)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VHolder {
            val view = LayoutInflater.from(context).inflate(R.layout.item_file_list, parent, false)
            return VHolder(view)
        }

        override fun onBindViewHolder(holder: VHolder, position: Int) {
            holder.name.text = filteredTables[position]
        }

        override fun getItemCount(): Int = filteredTables.size

        fun getItem(position: Int): String? =
            filteredTables.getOrNull(position)

        override fun getFilter(): Filter = object : Filter() {
            override fun performFiltering(constraint: CharSequence?): FilterResults {
                val q = constraint?.toString()?.trim().orEmpty()
                val matches = if (q.isEmpty()) {
                    ArrayList(allTables)
                } else {
                    val lower = q.lowercase()
                    allTables.filterTo(ArrayList()) { it.lowercase().contains(lower) }
                }
                return FilterResults().apply {
                    values = matches
                    count = matches.size
                }
            }

            @Suppress("UNCHECKED_CAST")
            override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
                currentQuery = constraint?.toString()?.trim()?.ifEmpty { null }
                filteredTables.clear()
                (results?.values as? List<String>)?.let { filteredTables.addAll(it) }
                notifyDataSetChanged()
                if (allTables.isNotEmpty() && filteredTables.isEmpty() && !currentQuery.isNullOrEmpty()) {
                    setEmptyText(getString(R.string.db_nothing_found))
                } else {
                    setEmptyText(getString(R.string.db_no_tables))
                }
                updateStatusCount(filteredTables.size, allTables.size)
            }
        }
    }

    private inner class VHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val name: TextView = itemView.findViewById(R.id.name)

        init {
            itemView.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val tableName = mAdapter?.getItem(pos) ?: return@setOnClickListener
                val args = Bundle().apply {
                    putString("packageName", packageName)
                    putString("table", tableName)
                    putString("fullPath", fullDbPath)
                    putBoolean("hasWal", hasWal)
                    putBoolean("directFileAccess", directFileAccess)
                }
                activity?.supportFragmentManager?.beginTransaction()
                    ?.replace(R.id.content, TableSingleFragment.newInstance(args))
                    ?.setTransition(FragmentTransaction.TRANSIT_NONE)
                    ?.addToBackStack(null)
                    ?.commit()
            }
            itemView.setOnLongClickListener {
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnLongClickListener false
                val tableName = mAdapter?.getItem(pos) ?: return@setOnLongClickListener false
                if ("sqlite_sequence" == tableName) return@setOnLongClickListener true

                val payload = Bundle().apply { putString(KEY_TABLE_NAME, tableName) }
                EnsureDialogFragment.newInstance(
                    title = getString(R.string.db_drop_table_title),
                    message = getString(R.string.db_drop_table_message, tableName),
                    requestKey = REQ_DROP_TABLE,
                    positiveButtonRes = R.string.delete,
                    isDanger = true,
                    payload = payload
                ).show(childFragmentManager, "drop_table")
                true
            }
        }
    }

    companion object {
        private const val TAG = "TableListFragment"
        private const val REQ_DROP_TABLE = "req_drop_table"
        private const val KEY_TABLE_NAME = "table"

        @JvmStatic
        fun newInstance(args: Bundle?): TableListFragment {
            return TableListFragment().apply { arguments = args }
        }
    }
}
