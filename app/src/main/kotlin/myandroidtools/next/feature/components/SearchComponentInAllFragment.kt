package myandroidtools.next.feature.components

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myandroidtools.next.R
import myandroidtools.next.core.data.DataFileHelper
import myandroidtools.next.core.data.ManualEnableStore
import myandroidtools.next.core.model.CnEntry
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.IfwUtil.IfwEntry
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.system.ApkIconLoader
import myandroidtools.next.core.ui.base.MultiSectionWithToolbarRecyclerFragment
import myandroidtools.next.core.ui.list.AbstractComponentAdapter
import myandroidtools.next.core.ui.list.MultiSelectableViewHolder
import myandroidtools.next.core.ui.list.MultiSelectionUtils
import myandroidtools.next.core.ui.theme.TabStyleHelper
import myandroidtools.next.core.ui.theme.ThemeHelper
import myandroidtools.next.core.ui.theme.UiUtils
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread

class SearchComponentInAllFragment : MultiSectionWithToolbarRecyclerFragment<CnEntry>() {
    private var type = 0
    private var cType = 0
    private var isSystemTab = false
    private var useParentHost = false
    private var mAdpater: CnAdpater? = null
    private var mContext: Context? = null
    private var ifwTempDir: File? = null
    private val mIconLoader = ApkIconLoader.instance

    override val ownsMenu: Boolean
        get() = !useParentHost

    override val autoLoadData: Boolean
        get() = !useParentHost

    private val tabPosition: Int
        get() = if (isSystemTab) 1 else 0

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = requireArguments()
        type = data.getInt("type")
        isSystemTab = data.getBoolean(ARG_IS_SYSTEM, false)
        useParentHost = data.getBoolean(ARG_USE_PARENT_HOST, false)
        cType = when (type) {
            1 -> IfwUtil.COMPONENT_FLAG_RECEIVER
            2 -> IfwUtil.COMPONENT_FLAG_ACTIVITY
            3 -> 0
            else -> IfwUtil.COMPONENT_FLAG_SERVICE
        }
        if (!useParentHost) {
            // DataFileHelper caches the external cache path so repeated fragment opens do not
            // trigger Context#getExternalCacheDir() disk checks on the main thread.
            val cacheBase = DataFileHelper.getExternalCachePath(mContext!!) ?: mContext!!.cacheDir.absolutePath
            ifwTempDir = File(cacheBase, UUID.randomUUID().toString())
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!useParentHost) {
            // Удаление временной папки выносим на фоновый поток: обращение к
            // файловой системе (File.delete) на главном потоке даёт StrictMode
            // DiskReadViolation в onDestroy.
            val tempDir = ifwTempDir
            if (tempDir != null) {
                thread(start = true) {
                    try {
                        DataFileHelper.deleteFile(tempDir)
                    } catch (_: Throwable) {
                        // игнорируем — файл уже может отсутствовать
                    }
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        if (useParentHost) {
            val parent = parentFragment as? SearchComponentInAllParentFragment
            if (parent != null && parent.isDataLoaded) {
                syncParentIfw(parent.mIfwEntry, parent.hasLoadIfw)
                applyParentData(
                    parent.getEntriesForTab(isSystemTab),
                    parent.isFullName,
                    parent.searchQuery
                )
            } else {
                setListShown(shown = false, animate = false)
            }
            return
        }

        val title = when (type) {
            1 -> getString(R.string.search_in_all_receiver)
            2 -> getString(R.string.search_in_all_activity)
            3 -> getString(R.string.search_in_all_provider)
            else -> getString(R.string.search_in_all_services)
        }
        initActionbar(title)
    }

    override fun generateAdapter(): AbstractComponentAdapter<CnEntry?> {
        return CnAdpater(mContext).also { mAdpater = it }
    }

    internal fun setLoadingFromParent() {
        if (view != null) {
            setListShown(shown = false, animate = true)
        }
    }

    internal fun finishLoadingOnError() {
        if (view != null) {
            setListShown(shown = true, animate = true)
        }
    }

    internal fun applyParentData(
        entries: MutableList<CnEntry?>,
        fullName: Boolean,
        query: String
    ) {
        val adapter = mAdpater ?: return
        if (view == null) return
        adapter.setFullName(fullName)
        if (query.isBlank()) {
            adapter.setData(entries)
            setListShown(shown = true, animate = true)
            TabStyleHelper.updateParentTabCount(this, tabPosition, entries.size)
        } else {
            adapter.setData(entries)
            setListShown(shown = true, animate = true)
            applySearchQuery(query, immediate = true)
        }
    }

    internal fun setFullNameFromParent(fullName: Boolean, query: String) {
        val adapter = mAdpater ?: return
        adapter.setFullName(fullName)
        if (query.isNotBlank() && view != null) {
            applySearchQuery(query, immediate = true)
        }
    }

    override fun onSearchResultCountChanged(query: String, count: Int) {
        TabStyleHelper.updateParentTabCount(this, tabPosition, count)
    }

    internal fun applySearchQuery(query: String, immediate: Boolean = false) {
        if (!isAdded || view == null) return
        triggerSearchFilter(query, immediate = immediate)
    }

    override fun reloadData(vararg checkedItemPositions: Int?) {
        val ctx = mContext ?: context
        val adapter = mAdpater
        val parent = if (useParentHost) parentFragment as? SearchComponentInAllParentFragment else null
        if (parent != null) {
            syncParentIfw(parent.mIfwEntry, parent.hasLoadIfw)
        }
        if (ctx != null && adapter != null && isSupportIfw && RootUtil.isPmByIfw(ctx)
            && mIfwEntry != null && mIfwEntry !== IfwEntry.ROOT_ERROR
            && adapter.itemCount > 0
        ) {
            val validPositions = checkedItemPositions.filterNotNull()
                .filter { it in 0 until adapter.itemCount }
            val positionsToUpdate = validPositions.ifEmpty { (0 until adapter.itemCount).toList() }
            for (pos in positionsToUpdate) {
                val entry = adapter.getItem(pos) ?: continue
                val pkg = entry.packageName ?: continue
                val cls = entry.className ?: continue
                entry.isIfwed = IfwUtil.isComponentInIfw(pkg, cls, cType, mIfwEntry)
            }
            if (validPositions.isNotEmpty()) {
                for (pos in validPositions) {
                    adapter.notifyItemChanged(pos)
                }
            } else {
                adapter.notifyDataSetChanged()
            }
            if (parent != null && hasLoadIfw) {
                parent.loadedWithoutRootInIfw = false
            }
            return
        }

        if (useParentHost && ctx != null && adapter != null) {
            val validPositions = checkedItemPositions.filterNotNull()
                .filter { it in 0 until adapter.itemCount }
            if (validPositions.isNotEmpty()) {
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        val updates = withContext(Dispatchers.IO) {
                            val pm = ctx.packageManager
                            val result = ArrayList<Pair<Int, Boolean>>(validPositions.size)
                            for (pos in validPositions) {
                                val entry = adapter.getItem(pos) ?: return@withContext null
                                val pkg = entry.packageName ?: return@withContext null
                                val cls = entry.className ?: return@withContext null
                                val state = pm.getComponentEnabledSetting(ComponentName(pkg, cls))
                                if (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
                                    return@withContext null
                                }
                                result.add(pos to (state <= PackageManager.COMPONENT_ENABLED_STATE_ENABLED))
                            }
                            ManualEnableStore.reconcileStates(
                                result.mapNotNull { (pos, actualEnabled) ->
                                    val entry = adapter.getItem(pos) ?: return@mapNotNull null
                                    ManualEnableStore.Update(
                                        entry.packageName.orEmpty(),
                                        entry.className.orEmpty(),
                                        actualEnabled,
                                        entry.enabledInManifest
                                    )
                                }
                            )
                            result
                        }
                        if (!isAdded) return@launch
                        if (updates != null) {
                            for ((pos, enabled) in updates) {
                                if (pos in 0 until adapter.itemCount) {
                                    adapter.getItem(pos)?.enabled = enabled
                                    adapter.notifyItemChanged(pos)
                                }
                            }
                        } else {
                            parent?.startLoadAll()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Reload toggled components failed", e)
                        parent?.startLoadAll()
                    }
                }
                return
            }
            parent?.startLoadAll()
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { loadData() }
                if (isAdded) {
                    mAdpater?.setData(list)
                    reapplySearchFilterIfExpanded()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Reload search components failed", e)
            }
        }
    }

    override val isSupportIfw: Boolean get() = cType > 0

    override fun disableByIfw(vararg positions: Int?): Boolean {
        if (positions.isEmpty()) {
            return true
        }
        val parent = if (useParentHost) parentFragment as? SearchComponentInAllParentFragment else null
        val tempDir = (parent?.ifwTempDir ?: ifwTempDir) ?: return false
        if (parent != null && parent.mIfwEntry != null && parent.mIfwEntry !== IfwEntry.ROOT_ERROR) {
            syncParentIfw(parent.mIfwEntry, parent.hasLoadIfw)
        }
        if (mIfwEntry == null || mIfwEntry === IfwEntry.ROOT_ERROR) {
            loadAllMyIfw(tempDir)
            if (parent != null) {
                parent.mIfwEntry = mIfwEntry
                parent.hasLoadIfw = hasLoadIfw
            }
        }
        val targetIfw = mIfwEntry
        if (targetIfw == null || targetIfw === IfwEntry.ROOT_ERROR) {
            return false
        }
        return saveGroupedIfw(positions, cType, tempDir, targetIfw, mAdpater!!)
    }

    override suspend fun loadData(): MutableList<CnEntry?> {
        val ctx = mContext ?: return ArrayList()
        val isIfw = isSupportIfw && RootUtil.isPmByIfw(ctx)
        if (isIfw) {
            loadAllMyIfw(ifwTempDir!!)
        }
        val (thirdParty, system) = SearchComponentInAllParentFragment.scanComponentsSplit(
            ctx,
            type,
            cType,
            isIfw,
            mIfwEntry
        )
        val merged: MutableList<CnEntry?> = ArrayList(thirdParty.size + system.size)
        merged.addAll(thirdParty)
        merged.addAll(system)
        if (!isIfw) {
            ManualEnableStore.reconcileLoadedComponents(merged)
        }
        merged.sortWith(Comparator { lhs, rhs ->
            var result = lhs!!.packageName!!.compareTo(rhs!!.packageName!!)
            if (result == 0) {
                result = ComponentInspector.compareSimpleClassNames(lhs.className!!, rhs.className!!)
            }
            result
        })
        return merged
    }

    private inner class CnAdpater(context: Context?) :
        AbstractComponentAdapter<CnEntry?>(context!!) {
        private val isDarkTheme: Boolean = UiUtils.isSystemNightMode(context!!)
        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int
        ): RecyclerView.ViewHolder {
            return this@SearchComponentInAllFragment.VHolder(
                LayoutInflater.from(mContext).inflate(
                    R.layout.item_component_in_search_all, parent, false
                )
            )
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val vHolder = holder as VHolder
            val entry = getItem(position)

            if (isFullName) {
                vHolder.className.text = entry?.className
            } else {
                vHolder.className.text = entry?.className
                    ?.substring(entry.className!!.lastIndexOf(".") + 1)
            }

            vHolder.label.text = entry?.label
            vHolder.checkBox.setChecked(entry?.enabled ?: false)
            mIconLoader.load(mContext, entry?.packageName, vHolder.icon)

            if (isSupportIfw && isIfwMode) {
                vHolder.checkBox.visibility = View.GONE
                vHolder.wall.setVisibility(if (entry?.isIfwed == true) View.VISIBLE else View.INVISIBLE)
                vHolder.className.setTextColor(primaryTextColor)
            } else {
                vHolder.checkBox.visibility = View.VISIBLE
                vHolder.wall.setVisibility(View.GONE)
                val showManifestDisabled = entry?.let {
                    ManualEnableStore.shouldShowManifestDisabledMark(it)
                } ?: false
                if (vHolder.lastManifestDisabledMark != showManifestDisabled) {
                    vHolder.lastManifestDisabledMark = showManifestDisabled
                    ThemeHelper.applySwitchThumb(vHolder.checkBox, isDarkTheme, showManifestDisabled)
                }
                vHolder.className.setTextColor(if (entry?.enabled == true) primaryTextColor else redTextColor)
            }

            vHolder.isSelected = multiController?.isSelected(entry?.stableKey()) == true
        }
    }

    private inner class VHolder(itemView: View) : MultiSelectableViewHolder(itemView) {
        val checkBox: SwitchCompat = itemView
            .findViewById(R.id.checkbox)
        val className: TextView = itemView.findViewById(R.id.className)
        val label: TextView = itemView.findViewById(R.id.label)
        val icon: ImageView? = itemView.findViewById(R.id.icon)
        val wall: ImageView = itemView.findViewById(R.id.wall)
        var lastManifestDisabledMark: Boolean? = null

        override fun loadMultiController(): MultiSelectionUtils.Controller? {
            return multiController
        }
    }

    companion object {
        private const val TAG = "SearchCompInAllFrag"
        private const val ARG_IS_SYSTEM = "isSystem"
        private const val ARG_USE_PARENT_HOST = "useParentHost"

        /**
         * @see ComponentInspector.getComponentModels
         */
        fun newInstance(type: Int): SearchComponentInAllFragment {
            val args = Bundle()
            args.putInt("type", type)
            val f = SearchComponentInAllFragment()
            f.setArguments(args)
            return f
        }

        fun newTabInstance(type: Int, isSystem: Boolean): SearchComponentInAllFragment {
            val args = Bundle()
            args.putInt("type", type)
            args.putBoolean(ARG_IS_SYSTEM, isSystem)
            args.putBoolean(ARG_USE_PARENT_HOST, true)
            args.putBoolean("ignoreToolbar", true)
            args.putBoolean("useParentIfw", true)
            val f = SearchComponentInAllFragment()
            f.setArguments(args)
            return f
        }
    }
}
