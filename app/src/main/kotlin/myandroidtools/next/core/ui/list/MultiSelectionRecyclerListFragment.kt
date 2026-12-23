package myandroidtools.next.core.ui.list

import android.app.Dialog
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.ActionMode
import androidx.appcompat.widget.SearchView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.edit
import androidx.core.view.MenuProvider
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.core.ui.base.BaseActivity
import myandroidtools.next.MatApp
import myandroidtools.next.R
import myandroidtools.next.core.data.ManualEnableStore
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.IfwUtil.IfwEntry
import myandroidtools.next.core.privileges.IfwUtil.loadAllIfwFile
import myandroidtools.next.core.privileges.ShizukuUtil
import myandroidtools.next.core.ui.theme.ThemeHelper
import myandroidtools.next.core.ui.theme.ToolbarStyleHelper
import myandroidtools.next.core.ui.theme.UiUtils
import myandroidtools.next.core.model.ComponentEntry
import myandroidtools.next.core.model.ReceiverWithActionEntry
import myandroidtools.next.core.model.ServiceEntry
import myandroidtools.next.core.ui.base.RecyclerListFragment
import myandroidtools.next.core.ui.list.RecyclerListView.OnRecyclerItemClickListener
import myandroidtools.next.feature.apps.AppInfoForManageFragment
import myandroidtools.next.core.ui.dialog.CustomProgressDialogFragment
import myandroidtools.next.core.ui.list.MultiSelectionUtils.attach
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myandroidtools.next.feature.components.ComponentInspector
import java.io.File
import java.util.Objects
import java.util.concurrent.Semaphore
import kotlin.math.max
import myandroidtools.next.core.privileges.RootUtil

abstract class MultiSelectionRecyclerListFragment<T : ComponentEntry>
    : RecyclerListFragment(), MenuProvider, ActionMode.Callback, SearchView.OnQueryTextListener,
    OnRecyclerItemClickListener {
    protected val comparator: java.util.Comparator<T?> = Comparator { lhs: T?, rhs: T? ->
        if (lhs is ServiceEntry) {
            val re = rhs as ServiceEntry
            if (lhs.isRunning && !re.isRunning) return@Comparator -1
            else if (!lhs.isRunning && re.isRunning) return@Comparator 1
        }
        if (!lhs!!.enabled && rhs!!.enabled) return@Comparator -1
        else if (lhs.enabled && !rhs!!.enabled) return@Comparator 1
        ComponentInspector.compareSimpleClassNames(lhs.className.orEmpty(), rhs!!.className.orEmpty())
    }
    protected var mIfwEntry: IfwEntry? = null
    protected var hasLoadIfw: Boolean = false
    protected var useParentIfw: Boolean = false
    private var loadedWithoutRootInIfw: Boolean = false
    var multiController: MultiSelectionUtils.Controller? = null
        private set
    private var mAdapter: AbstractComponentAdapter<T?>? = null
    private var searchView: SearchView? = null
    private var searchMenuItem: MenuItem? = null
    private var toggleMenuItem: MenuItem? = null
    private var mSelectedItems: Array<Int?> = emptyArray()
    private var mActionModeCallBack: ActionModeLefecycleCallback? = null
    private var mContext: Context? = null
    private var searchFilterJob: Job? = null

    fun addActionModeLefecycleCallback(callback: ActionModeLefecycleCallback?) {
        mActionModeCallBack = callback
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    protected open val ownsMenu: Boolean
        get() = true

    protected open val autoLoadData: Boolean
        get() = true

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        if (ownsMenu) {
            requireActivity().addMenuProvider(this, getViewLifecycleOwner(), Lifecycle.State.RESUMED)
        }
        mAdapter = generateAdapter()
        setAdapter(mAdapter)
        setEmptyText(getString(R.string.empty))

        val data = arguments
        if (data != null) {
            useParentIfw = data.getBoolean("useParentIfw", false)
        }

        this.multiController = attach(this)
        multiController!!.restoreInstanceState(savedInstanceState)

        if (autoLoadData) {
            startLoadData()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                RootUtil.rootStateFlow.collect { granted ->
                    if (granted == true && isSupportIfw && !useParentIfw && loadedWithoutRootInIfw
                        && mContext != null && RootUtil.isPmByIfw(mContext!!)
                    ) {
                        loadedWithoutRootInIfw = false
                        hasLoadIfw = false
                        startLoadData()
                    }
                }
            }
        }
    }

    internal fun reloadFromParentIfw() {
        if (!isAdded) return
        hasLoadIfw = false
        startLoadData()
    }

    fun closeActionMode() {
        if (this.multiController != null) {
            multiController!!.finish()
        }
    }

    fun startMultiSelect() {
        multiController?.startActionMode()
    }

    internal fun syncParentIfw(entry: IfwEntry?, loaded: Boolean) {
        mIfwEntry = entry
        hasLoadIfw = loaded
    }

    private fun startLoadData() {
        viewLifecycleOwner.lifecycleScope.launch {
            setListShown(shown = false, animate = true)
            try {
                val list = withContext(Dispatchers.IO) {
                    loadData()?.also { loaded ->
                        if (!(isSupportIfw && RootUtil.isPmByIfw(mContext!!))) {
                            ManualEnableStore.reconcileLoadedComponents(loaded)
                        }
                    }
                }
                setListShown(shown = true, animate = true)
                mAdapter!!.setData(list)
                loadedWithoutRootInIfw = isSupportIfw && !useParentIfw
                    && RootUtil.isPmByIfw(mContext!!)
                    && (!hasLoadIfw || mIfwEntry == null || mIfwEntry === IfwEntry.ROOT_ERROR)

                val sharedPreferences = MatApp.getPrefs(mContext!!)
                if (!sharedPreferences.getBoolean("first_toast", false) && isAdded
                    && activity != null && !requireActivity().isFinishing
                ) {
                    val dialog = FirstToastDialog()
                    try {
                        dialog.show(getChildFragmentManager(), "first")
                    } catch (_: Exception) {
                    }
                    sharedPreferences.edit { putBoolean("first_toast", true) }
                }
                if (!useParentIfw && RootUtil.isPmByIfw(mContext!!) && !hasLoadIfw && mIfwEntry != null && mIfwEntry!!.status < 0) {
                    Toast.makeText(
                        mContext,
                        R.string.load_ifw_by_root_failed,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setListShown(shown = true, animate = true)
                Log.e(TAG, "Load data failed", e)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (this.multiController != null) {
            multiController!!.saveInstanceState(outState)
        }
    }

    override fun onDestroyView() {
        searchFilterJob?.cancel()
        searchFilterJob = null

        // Разрываем связь fragment -> MenuItem -> toolbar/menu, чтобы уничтоженное
        // View (MenuItemImpl -> MenuBuilder -> ActionMenuView -> Toolbar) не удерживалось.
        searchView = null
        searchMenuItem = null
        toggleMenuItem = null

        // Разрываем связь fragment -> Controller -> mRecyclerListView -> уничтоженное View.
        // Состояние выделения уже сохранено в onSaveInstanceState (вызывается до onDestroyView),
        // а при пересоздании view onViewCreated создаст новый Controller через attach(this).
        multiController?.release()
        multiController = null

        super.onDestroyView()
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        inflater.inflate(R.menu.component, menu)

        searchMenuItem = menu.findItem(R.id.search_component)
        searchView = searchMenuItem!!.actionView as SearchView?
        if (searchView != null) {
            searchView!!.setQueryHint(getString(R.string.hint_app_search))
            searchView!!.setOnQueryTextListener(this)
        }

        toggleMenuItem = menu.findItem(R.id.toggle_name)
        ToolbarStyleHelper.tintMenu(menu, requireContext())
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        val itemId = item.itemId
        when (itemId) {
            android.R.id.home -> {
                requireActivity().onBackPressed()
                return true
            }

            R.id.toggle_name -> {
                val isFullMode = mAdapter!!.toggleName()
                toggleMenuItem!!.setIcon(if (isFullMode) R.drawable.ic_short_name else R.drawable.ic_full_name_white)
                ToolbarStyleHelper.tintMenuItem(toggleMenuItem, requireContext())
                return true
            }

            R.id.start_multi_select -> {
                multiController!!.startActionMode()
                return true
            }

            else -> return false
        }
    }

    override fun onPrepareMenu(menu: Menu) {
        if (toggleMenuItem != null) {
            toggleMenuItem!!.setIcon(if (mAdapter!!.isFullName) R.drawable.ic_short_name else R.drawable.ic_full_name_white)
            ToolbarStyleHelper.tintMenuItem(toggleMenuItem, requireContext())
        }
    }

    protected fun loadDataForIfw(packageName: String) {
        if (useParentIfw) {
            mIfwEntry = (parentFragment as? AppInfoForManageFragment)?.mIfwEntry
        } else {
            try {
                mIfwEntry = IfwUtil.loadIfwFileForPkg(
                    mContext!!,
                    packageName,
                    IfwUtil.COMPONENT_FLAG_ALL,
                    hasLoadIfw
                )
            } catch (e: Exception) {
                Log.e(TAG, "loadDataForIfw error", e)
            }
            if (mIfwEntry != null && mIfwEntry !== IfwEntry.ROOT_ERROR) {
                hasLoadIfw = true
            }
        }
    }

    /**
     * Возвращает актуальный изменяемый [IfwEntry] для сохранения.
     * Если начальная загрузка завершилась с [IfwEntry.ROOT_ERROR], пытается
     * перечитать системный файл перед записью, чтобы не затереть существующие правила.
     */
    protected fun getOrReloadIfwEntry(packageName: String): IfwEntry? {
        val parent = if (useParentIfw) parentFragment as? AppInfoForManageFragment else null
        var current = parent?.mIfwEntry ?: mIfwEntry
        if (current == null || current === IfwEntry.ROOT_ERROR) {
            val loaded = try {
                IfwUtil.loadIfwFileForPkg(
                    mContext!!,
                    packageName,
                    IfwUtil.COMPONENT_FLAG_ALL,
                    false
                )
            } catch (e: Exception) {
                Log.e(TAG, "Reload IFW entry before save failed", e)
                null
            }
            if (loaded == null || loaded === IfwEntry.ROOT_ERROR) {
                return null
            }
            current = loaded
            mIfwEntry = current
            hasLoadIfw = true
            parent?.mIfwEntry = current
        } else if (current === IfwEntry.EMPTY) {
            current = IfwEntry()
            mIfwEntry = current
            parent?.mIfwEntry = current
        }
        return current
    }

    protected fun reapplySearchFilterIfExpanded() {
        val item = searchMenuItem
        val sv = searchView
        if (item != null && sv != null && item.isActionViewExpanded) {
            triggerSearchFilter(sv.query?.toString(), immediate = true)
        }
    }

    protected fun triggerSearchFilter(query: String?, immediate: Boolean = false) {
        val normalized = query.orEmpty()
        val adapter = mAdapter ?: return
        searchFilterJob?.cancel()
        searchFilterJob = viewLifecycleOwner.lifecycleScope.launch {
            if (!immediate && normalized.isNotEmpty()) {
                delay(SEARCH_DEBOUNCE_MS)
            }
            val snapshot = adapter.getAllItemsSnapshot()
            val fullName = adapter.isFullName
            val filtered = withContext(Dispatchers.Default) {
                AbstractComponentAdapter.filterItems(snapshot, normalized, fullName)
            }
            if (!isAdded || view == null) return@launch
            adapter.submitFilteredList(filtered, normalized) { count ->
                if (isAdded) {
                    onSearchResultCountChanged(normalized, count)
                }
            }
        }
    }

    protected open fun onSearchResultCountChanged(query: String, count: Int) {
    }

    protected fun loadAllMyIfw(ifwTempDir: File) {
        try {
            mIfwEntry = loadAllIfwFile(IfwUtil.COMPONENT_FLAG_ALL, ifwTempDir, hasLoadIfw)
        } catch (e: Exception) {
            Log.e(TAG, "loadAllMyIfw error", e)
        }
        if (mIfwEntry != null && mIfwEntry !== IfwEntry.ROOT_ERROR) {
            hasLoadIfw = true
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!useParentIfw && mIfwEntry != null && mIfwEntry !== IfwEntry.ROOT_ERROR && mIfwEntry !== IfwEntry.EMPTY) {
            mIfwEntry!!.clear()
        }
        mIfwEntry = null
    }

    protected abstract suspend fun loadData(): MutableList<T?>?

    protected abstract fun generateAdapter(): AbstractComponentAdapter<T?>?

    protected abstract fun reloadData(vararg checkedItemPositions: Int?)

    protected abstract fun disableByIfw(vararg positions: Int?): Boolean

    protected open val isSupportIfw: Boolean
        get() = false

    override fun onCreateActionMode(mode: ActionMode, menu: Menu?): Boolean {
        val count = multiController?.selectedCount ?: 0
        mode.title = getString(R.string.multi_select_count, count)
        mode.menuInflater.inflate(R.menu.actionmode, menu)
        ToolbarStyleHelper.tintMenu(menu, requireContext())
        if (mActionModeCallBack != null) {
            mActionModeCallBack!!.onModeCreated()
        }
        return true
    }

    override fun onDestroyActionMode(mode: ActionMode?) {
        if (mActionModeCallBack != null) {
            mActionModeCallBack!!.onModeDestroyed()
        }
    }

    override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean {
        ToolbarStyleHelper.tintMenu(menu, requireContext())
        return true
    }

    override fun onActionItemClicked(mode: ActionMode?, item: MenuItem): Boolean {
        val itemId = item.itemId
        when (itemId) {
            R.id.enable_selected -> {
                val controller = multiController ?: return true
                val selectedPos = controller.resolveSelectedPositions()
                if (selectedPos.isEmpty()) {
                    mode?.finish()
                    return true
                }
                executeDisableTask(selectedPos, BatchAction.ENABLE)
                mode?.finish()
                return true
            }

            R.id.disable_selected -> {
                val controller = multiController ?: return true
                val selectedPos = controller.resolveSelectedPositions()
                if (selectedPos.isEmpty()) {
                    mode?.finish()
                    return true
                }
                executeDisableTask(selectedPos, BatchAction.DISABLE)
                mode?.finish()
                return true
            }

            R.id.copy -> {
                val controller = multiController ?: return true
                val adapter = mAdapter ?: return true
                val entries = adapter.getItemsByKeys(controller.selectedKeys)
                val sb = StringBuilder()
                for (entry in entries) {
                    val className = entry.className.orEmpty()
                    if (adapter.isFullName) {
                        sb.append(entry.packageName.orEmpty()).append("/").append(className)
                    } else {
                        sb.append(className.substring(className.lastIndexOf(".") + 1))
                    }
                    sb.append(" ")
                }
                UiUtils.copyToClipboard(mContext!!, sb.toString())
                return true
            }

            R.id.selectAll -> {
                val controller = multiController ?: return true
                if (controller.areAllVisibleSelected()) {
                    controller.clearSelectionAndFinish()
                } else {
                    controller.selectAllVisible()
                }
                return true
            }

            else -> return false
        }
    }

    private fun filterTargetPositions(
        positions: Array<Int?>,
        batchAction: BatchAction,
        isIfwMode: Boolean
    ): Array<Int?> {
        val adapter = mAdapter ?: return emptyArray()
        val itemCount = adapter.itemCount
        if (batchAction == BatchAction.TOGGLE) {
            return positions.filter { it != null && it in 0 until itemCount }.toTypedArray()
        }
        val wantEnabled = (batchAction == BatchAction.ENABLE)
        return positions.filter { pos ->
            if (pos == null || pos !in 0 until itemCount) return@filter false
            val entry = adapter.getItem(pos) ?: return@filter false
            val currentlyDisabled = if (isIfwMode) entry.isIfwed else !entry.enabled
            if (wantEnabled) currentlyDisabled else !currentlyDisabled
        }.toTypedArray()
    }

    private fun executeDisableTask(
        positions: Array<Int?>,
        batchAction: BatchAction = BatchAction.TOGGLE
    ) {
        val parallelThreshold = 8
        val pmChannel = MatApp.getPrefs(mContext!!)
            .getInt(BaseActivity.PREFERENCE_PM_CHANNER, BaseActivity.PM_CHANNEL_ROOT_COMMAND)
        val isIfwMode = (pmChannel == BaseActivity.PM_CHANNEL_IFW && this.isSupportIfw)
        val targetPositions = filterTargetPositions(positions, batchAction, isIfwMode)
        if (targetPositions.isEmpty()) {
            return
        }
        mSelectedItems = targetPositions

        val concurrency =
            if (targetPositions.size <= parallelThreshold || pmChannel == BaseActivity.PM_CHANNEL_IFW) 1 else Runtime.getRuntime()
                .availableProcessors() + 1

        val dialogFm = activity?.takeIf { !it.isFinishing }?.supportFragmentManager
        viewLifecycleOwner.lifecycleScope.launch {
            CustomProgressDialogFragment.showProgressDialog(PROGRESS_DIALOG_TAG, dialogFm)
            try {
                val chunkSize = max(1, targetPositions.size / concurrency)
                val chunks = targetPositions.toList().chunked(chunkSize)
                val semaphore = Semaphore(concurrency)
                val results = coroutineScope {
                    chunks.map { chunk ->
                        async(Dispatchers.IO) {
                            try {
                                semaphore.acquire()
                                try {
                                    performDisable(chunk.toTypedArray<Int?>(), pmChannel, batchAction)
                                } finally {
                                    semaphore.release()
                                }
                            } catch (e: InterruptedException) {
                                throw e
                            }
                        }
                    }.awaitAll()
                }
                var needReload = false
                var missingComponentCount = 0
                for (result in results) {
                    if (result.success || result.errorType == 2) {
                        needReload = true
                        if (result.errorType == 2) {
                            missingComponentCount++
                        }
                    } else {
                        handleDisableError(result)
                    }
                }
                if (needReload) {
                    if (isIfwMode && hasLoadIfw && mIfwEntry != null && mIfwEntry !== IfwEntry.ROOT_ERROR) {
                        loadedWithoutRootInIfw = false
                    }
                    reloadData(*mSelectedItems)
                }
                if (missingComponentCount > 0) {
                    Toast.makeText(
                        mContext,
                        if (targetPositions.size == 1) R.string.component_not_exist else R.string.a_component_not_exist,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Disable task failed", e)
                Toast.makeText(mContext, R.string.failed_to_gain_root, Toast.LENGTH_SHORT).show()
            } finally {
                CustomProgressDialogFragment.hideProgressDialog(PROGRESS_DIALOG_TAG, dialogFm)
            }
        }
    }

    private fun performDisable(
        params: Array<Int?>,
        pmChannel: Int,
        batchAction: BatchAction
    ): DisableResult {
        var result = DisableResult()
        if (pmChannel == BaseActivity.PM_CHANNEL_SHIZUKU) {
            return disableByShizuku(params, batchAction)
        } else if (pmChannel == BaseActivity.PM_CHANNEL_IFW && this.isSupportIfw) {
            result.success = disableByIfw(*params)
            if (!result.success) {
                result.errorType = if (!RootUtil.isRootGrantedOrInit()) 0 else 4
            }
        } else {
            result = disableByPm(params, batchAction)
        }
        return result
    }

    private fun handleDisableError(result: DisableResult) {
        when (result.errorType) {
            1 -> {
                Toast.makeText(mContext, R.string.disallow_disable_admob, Toast.LENGTH_SHORT).show()
            }

            3 -> {
                Toast.makeText(
                    mContext,
                    getString(
                        R.string.shizuku_run_command_failed,
                        result.errorMessage
                    ),
                    Toast.LENGTH_SHORT
                ).show()
            }

            4 -> {
                Toast.makeText(mContext, R.string.ifw_save_failed, Toast.LENGTH_SHORT).show()
            }

            else -> {
                Toast.makeText(mContext, R.string.failed_to_gain_root, Toast.LENGTH_SHORT).show()
            }
        }
    }

    protected fun saveGroupedIfw(
        positions: Array<out Int?>,
        componentFlag: Int,
        tempDir: File?,
        targetIfw: IfwEntry,
        adapter: AbstractComponentAdapter<T?>
    ): Boolean {
        val ctx = mContext ?: return false
        val grouped = LinkedHashMap<String, MutableList<Int>>()
        val itemCount = adapter.itemCount
        for (pos in positions) {
            if (pos == null || pos < 0 || pos >= itemCount) continue
            val entry = adapter.getItem(pos) ?: continue
            val pkg = entry.packageName ?: continue
            grouped.getOrPut(pkg) { ArrayList() }.add(pos)
        }
        for ((pkg, pkgPositions) in grouped) {
            val saved = IfwUtil.saveComponentIfw(
                ctx,
                pkg,
                targetIfw,
                adapter,
                componentFlag,
                tempDir,
                *pkgPositions.toIntArray()
            )
            if (!saved) {
                return false
            }
        }
        return true
    }

    private fun resolveTargetStates(
        params: Array<Int?>,
        batchAction: BatchAction
    ): List<TargetState> {
        val adapterRef = mAdapter ?: return emptyList()
        val pm = mContext!!.packageManager
        val targets = ArrayList<TargetState>(params.size)
        for (i in params) {
            if (i == null || i >= adapterRef.itemCount) continue
            val entry: T = adapterRef.getItem(i) ?: continue
            val cName = ComponentName(entry.packageName!!, entry.className!!)
            val state = pm.getComponentEnabledSetting(cName)
            val currentlyEnabled = when {
                state != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT ->
                    state <= PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                entry is ReceiverWithActionEntry -> entry.enabled
                else -> entry.enabledInManifest
            }
            val enableTarget = when (batchAction) {
                BatchAction.ENABLE -> true
                BatchAction.DISABLE -> false
                BatchAction.TOGGLE -> !currentlyEnabled
            }
            targets.add(TargetState(cName, enableTarget, entry.enabledInManifest, currentlyEnabled))
        }
        return targets
    }

    private fun disableByShizuku(params: Array<Int?>, batchAction: BatchAction): DisableResult {
        val result = DisableResult()
        val targets = resolveTargetStates(params, batchAction)
        val updates = ArrayList<ManualEnableStore.Update>(targets.size)
        for (target in targets) {
            try {
                val cmd =
                    "pm " + (if (target.enableTarget) "enable " else "disable ") +
                        RootUtil.quoteSh(target.componentName.flattenToString())
                val process = ShizukuUtil.newShizukuProcess(cmd)
                if (process.waitFor() != 0) throw Exception("Exit code " + process.exitValue())
                updates.add(
                    ManualEnableStore.Update(
                        target.componentName.packageName,
                        target.componentName.className,
                        target.enableTarget,
                        target.enabledInManifest,
                        target.wasEnabled
                    )
                )
            } catch (e: Exception) {
                if (updates.isNotEmpty()) {
                    ManualEnableStore.applyUpdates(updates)
                }
                result.errorType = 3
                result.errorMessage = e.message
                return result
            }
        }
        if (updates.isNotEmpty()) {
            ManualEnableStore.applyUpdates(updates)
        }
        result.success = true
        return result
    }

    private fun disableByPm(params: Array<Int?>, batchAction: BatchAction): DisableResult {
        val result = DisableResult()
        val targets = resolveTargetStates(params, batchAction)
        if (targets.isEmpty()) {
            return result
        }
        val builder = StringBuilder()
        for (target in targets) {
            builder.append(if (target.enableTarget) "pm enable " else "pm disable ")
                .append(RootUtil.quoteSh(target.componentName.flattenToString()))
                .append("\n")
        }

        if (RootUtil.isRootGrantedOrInit()) {
            val r = RootUtil.runMultiPmDisableCommand(builder.toString())
            if (r == -2) result.errorType = 2
            result.success = r > 0
            if (result.success || r == -2) {
                ManualEnableStore.applyUpdates(
                    targets.map {
                        ManualEnableStore.Update(
                            it.componentName.packageName,
                            it.componentName.className,
                            it.enableTarget,
                            it.enabledInManifest,
                            it.wasEnabled
                        )
                    }
                )
            }
            if (!result.success && r != -2) {
                RootUtil.refreshRootAccess(force = true)
            }
        } else {
            result.success = false
        }
        return result
    }

    override fun onQueryTextChange(query: String?): Boolean {
        triggerSearchFilter(query)
        return true
    }

    override fun onQueryTextSubmit(query: String?): Boolean {
        return true
    }

    override fun onItemClick(position: Int, v: View?) {
        mSelectedItems = arrayOf(position)
        executeDisableTask(mSelectedItems)
    }

    interface ActionModeLefecycleCallback {
        fun onModeCreated()

        fun onModeDestroyed()
    }

    private enum class BatchAction {
        TOGGLE,
        ENABLE,
        DISABLE
    }

    private data class TargetState(
        val componentName: ComponentName,
        val enableTarget: Boolean,
        val enabledInManifest: Boolean,
        val wasEnabled: Boolean
    )

    private class DisableResult {
        var success: Boolean = false
        var errorType: Int = 0
        var errorMessage: String? = null
    }

    class FirstToastDialog : DialogFragment() {
        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            val ctx = requireContext()
            val content = LayoutInflater.from(ctx).inflate(R.layout.dialog_first_toast, null)
            val manifestDisabledSwitch =
                content.findViewById<SwitchCompat>(R.id.switch_manifest_disabled)
            ThemeHelper.applySwitchThumb(
                manifestDisabledSwitch,
                UiUtils.isSystemNightMode(ctx),
                showManifestDisabledMark = true
            )
            return AlertDialog.Builder(ctx)
                .setTitle(R.string.hint_first_time)
                .setView(content)
                .setPositiveButton(R.string.ok, null)
                .create()
        }
    }

    companion object {
        private const val TAG = "MultiSelRecyclerLF"
        private const val PROGRESS_DIALOG_TAG = "dialog"
        private const val SEARCH_DEBOUNCE_MS = 150L
    }
}
