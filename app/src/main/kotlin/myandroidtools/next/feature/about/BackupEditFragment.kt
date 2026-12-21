package myandroidtools.next.feature.about

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myandroidtools.next.MainActivity
import myandroidtools.next.MainActivity.OnBackListener
import myandroidtools.next.R
import myandroidtools.next.core.data.ComponentBackupManager
import myandroidtools.next.core.data.ComponentBackupManager.BackupComponent
import myandroidtools.next.core.data.ComponentBackupManager.BackupDocument
import myandroidtools.next.core.data.ComponentBackupManager.ComponentKind
import myandroidtools.next.core.data.ComponentBackupManager.Mechanism
import myandroidtools.next.core.system.ApkIconLoader
import myandroidtools.next.core.ui.base.SearchWithToolbarRecyclerFragment
import myandroidtools.next.core.ui.dialog.CustomProgressDialogFragment
import myandroidtools.next.core.ui.dialog.EnsureDialogFragment
import myandroidtools.next.core.ui.theme.ToolbarStyleHelper
import java.io.File
import java.util.Locale

class BackupEditFragment : SearchWithToolbarRecyclerFragment(), OnBackListener {
    private var mAdapter: BackupAdapter? = null
    private var path: String? = null
    private var loadedDocument: BackupDocument? = null
    private var toggleMenuItem: MenuItem? = null
    private var formatBadge: TextView? = null
    private var pathText: TextView? = null
    private var countText: TextView? = null
    private val mIconLoader = ApkIconLoader.instance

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
                updateStatusHeader()
            } else if (!newName.isNullOrEmpty() && !path.isNullOrEmpty()) {
                val parent = File(path!!).parentFile
                if (parent != null) {
                    path = File(parent, newName).absolutePath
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
                RenameDialogFragment.newInstance(path)
                    .show(parentFragmentManager, "rename")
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
        val mechanism = loadedDocument?.mechanism
        formatBadge?.let { badge ->
            when (mechanism) {
                Mechanism.IFW -> {
                    badge.setText(R.string.backup_format_ifw)
                    badge.visibility = View.VISIBLE
                }
                Mechanism.PM -> {
                    badge.setText(R.string.backup_format_pm)
                    badge.visibility = View.VISIBLE
                }
                null -> {
                    badge.visibility = View.GONE
                }
            }
        }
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
        val currentPath = path ?: return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                setListShown(shown = false, animate = true)
                val loaded = withContext(Dispatchers.IO) {
                    val doc = ComponentBackupManager.readDocument(File(currentPath))
                    val pm = appContext.packageManager
                    val labelCache = HashMap<String, String>()
                    val items = doc.components.map { comp ->
                        val appLabel = labelCache.getOrPut(comp.packageName) {
                            try {
                                val aInfo = pm.getApplicationInfo(comp.packageName, 0)
                                val label = aInfo.loadLabel(pm).toString()
                                if (TextUtils.isEmpty(label)) comp.packageName else label
                            } catch (_: PackageManager.NameNotFoundException) {
                                comp.packageName
                            }
                        }
                        EditableItem(appName = appLabel, component = comp)
                    }
                    Pair(doc, items)
                }
                if (!isAdded) return@launch
                loadedDocument = loaded.first
                updateStatusHeader()
                setListShown(shown = true, animate = true)
                mAdapter?.setData(loaded.second)
                if (loaded.second.isEmpty()) {
                    handleEmptyBackupFile()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "loadData error", e)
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
        val doc = loadedDocument ?: return
        val snapshot = mAdapter?.getAllItemsSnapshot() ?: emptyList()
        if (snapshot.isEmpty()) {
            handleEmptyBackupFile()
            return
        }

        val updatedDoc = doc.copy(components = snapshot.map { it.component })
        viewLifecycleOwner.lifecycleScope.launch {
            val fm = parentFragmentManager
            CustomProgressDialogFragment.showProgressDialog("save", fm)
            try {
                withContext(Dispatchers.IO) {
                    ComponentBackupManager.writeDocumentAtomic(File(currentPath), updatedDoc)
                }
                loadedDocument = updatedDoc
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
                CustomProgressDialogFragment.hideProgressDialog("save", fm)
            }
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

    private data class EditableItem(
        val appName: String,
        val component: BackupComponent
    )

    private class BackupAdapter(
        private val context: Context,
        private val iconLoader: ApkIconLoader,
        private val onCountChanged: (visibleCount: Int, totalCount: Int, isFiltered: Boolean) -> Unit
    ) : RecyclerView.Adapter<BackupViewHolder>(), Filterable {
        private val allItems = ArrayList<EditableItem>()
        private val visibleItems = ArrayList<EditableItem>()
        private var currentQuery = ""
        private var isFullName = false

        fun setData(list: List<EditableItem>) {
            synchronized(allItems) {
                allItems.clear()
                allItems.addAll(list)
            }
            applyFilter(currentQuery)
        }

        fun getAllItemsSnapshot(): List<EditableItem> = synchronized(allItems) {
            ArrayList(allItems)
        }

        fun toggleName(): Boolean {
            isFullName = !isFullName
            notifyDataSetChanged()
            return isFullName
        }

        private fun matches(item: EditableItem, lowerQuery: String): Boolean {
            return item.appName.lowercase(Locale.getDefault()).contains(lowerQuery) ||
                item.component.packageName.lowercase(Locale.getDefault()).contains(lowerQuery) ||
                item.component.className.lowercase(Locale.getDefault()).contains(lowerQuery)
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
                    if (matches(entry, lower)) {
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
                    snapshot.filterTo(ArrayList()) { matches(it, lower) }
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
                val list = results?.values as? List<EditableItem>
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
            val cn = entry.component.className
            holder.className.text = if (isFullName) {
                cn
            } else {
                cn.substring(cn.lastIndexOf('.') + 1)
            }
            holder.appName.text = entry.appName

            val typeText = when (entry.component.type) {
                ComponentKind.ACTIVITY -> context.getString(R.string.backup_type_activity)
                ComponentKind.SERVICE -> context.getString(R.string.backup_type_service)
                ComponentKind.RECEIVER -> context.getString(R.string.backup_type_receiver)
                ComponentKind.PROVIDER -> context.getString(R.string.backup_type_provider)
            }
            holder.componentType.text = typeText
            holder.componentType.visibility = View.VISIBLE

            iconLoader.load(context, entry.component.packageName, holder.icon)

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
