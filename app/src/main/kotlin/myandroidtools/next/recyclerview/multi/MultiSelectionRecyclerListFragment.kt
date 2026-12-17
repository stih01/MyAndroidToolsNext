package myandroidtools.next.recyclerview.multi

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.ActionMode
import androidx.appcompat.widget.SearchView
import androidx.core.content.edit
import androidx.core.view.MenuProvider
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.BaseActivity
import myandroidtools.next.MatApp
import myandroidtools.next.R
import myandroidtools.next.helper.IfwUtil
import myandroidtools.next.helper.IfwUtil.IfwEntry
import myandroidtools.next.helper.IfwUtil.loadAllIfwFile
import myandroidtools.next.helper.ShizukuUtil
import myandroidtools.next.helper.ToolbarStyleHelper
import myandroidtools.next.helper.Utils
import myandroidtools.next.model.ComponentEntry
import myandroidtools.next.model.ServiceEntry
import myandroidtools.next.recyclerview.adapter.AbstractComponentAdapter
import myandroidtools.next.recyclerview.base.RecyclerListFragment
import myandroidtools.next.recyclerview.base.RecyclerListView.OnRecyclerItemClickListener
import myandroidtools.next.recyclerview.fragment.AppInfoForManageFragment2
import myandroidtools.next.recyclerview.fragment.CustomProgressDialogFragment
import myandroidtools.next.recyclerview.multi.MultiSelectionUtils.attach
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Objects
import java.util.concurrent.Semaphore
import java.util.regex.Matcher
import kotlin.math.max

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
        lhs.className!!.substring(lhs.className!!.lastIndexOf(".") + 1)
            .compareTo(rhs!!.className!!.substring(rhs.className!!.lastIndexOf(".") + 1))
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

    fun addActionModeLefecycleCallback(callback: ActionModeLefecycleCallback?) {
        mActionModeCallBack = callback
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        requireActivity().addMenuProvider(this, getViewLifecycleOwner(), Lifecycle.State.RESUMED)
        mAdapter = generateAdapter()
        setAdapter(mAdapter)
        setEmptyText(getString(R.string.empty))

        val data = arguments
        if (data != null) {
            useParentIfw = data.getBoolean("useParentIfw", false)
        }

        this.multiController = attach(this)
        multiController!!.restoreInstanceState(savedInstanceState)

        startLoadData()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                Utils.rootStateFlow.collect { granted ->
                    if (granted == true && isSupportIfw && !useParentIfw && loadedWithoutRootInIfw
                        && mContext != null && Utils.isPmByIfw(mContext!!)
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

    private fun startLoadData() {
        viewLifecycleOwner.lifecycleScope.launch {
            setListShown(shown = false, animate = true)
            try {
                val list = withContext(Dispatchers.IO) { loadData() }
                setListShown(shown = true, animate = true)
                mAdapter!!.setData(list)
                loadedWithoutRootInIfw = isSupportIfw && !useParentIfw
                    && Utils.isPmByIfw(mContext!!)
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
                if (!useParentIfw && Utils.isPmByIfw(mContext!!) && !hasLoadIfw && mIfwEntry != null && mIfwEntry!!.status < 0) {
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
            mIfwEntry = (parentFragment as? AppInfoForManageFragment2)?.mIfwEntry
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
        val parent = if (useParentIfw) parentFragment as? AppInfoForManageFragment2 else null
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
            mAdapter?.filter?.filter(sv.query)
        }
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

    protected abstract fun loadData(): MutableList<T?>?

    protected abstract fun generateAdapter(): AbstractComponentAdapter<T?>?

    protected abstract fun reloadData(vararg checkedItemPositions: Int?)

    protected abstract fun disableByIfw(vararg positions: Int?): Boolean

    protected open val isSupportIfw: Boolean
        get() = false

    override fun onCreateActionMode(mode: ActionMode, menu: Menu?): Boolean {
        mode.setTitle(R.string.multi_select)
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
            R.id.ok -> {
                val selectedPos = multiController!!.selectedItemsPosition
                if (Objects.requireNonNull<ArrayList<Int?>?>(selectedPos).isEmpty()) {
                    mode?.finish()
                    return true
                }
                mSelectedItems = selectedPos!!.toTypedArray<Int?>()
                executeDisableTask(mSelectedItems)
                mode?.finish()
                return true
            }

            R.id.copy -> {
                val selectedPos = multiController!!.selectedItemsPosition
                val sb = StringBuilder()
                for (checkedItemId in Objects.requireNonNull<ArrayList<Int?>?>(selectedPos)) {
                    val entry: ComponentEntry? = mAdapter!!.getItem(checkedItemId!!)
                    if (mAdapter!!.isFullName) {
                        sb.append(entry!!.packageName).append("/").append(entry.className)
                    } else {
                        sb.append(entry!!.className!!.substring(entry.className!!.lastIndexOf(".") + 1))
                    }
                    sb.append(" ")
                }
                val clipboardManager =
                    mContext!!.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager?
                clipboardManager?.setPrimaryClip(ClipData.newPlainText(null, sb.toString()))
                Toast.makeText(mContext, R.string.copy_toast, Toast.LENGTH_SHORT).show()
                return true
            }

            R.id.selectAll -> {
                val recyclerView: RecyclerView? = recyclerListView
                if (multiController!!.selectedItemsPosition!!.size == mAdapter!!.itemCount) {
                    for (i in 0..<mAdapter!!.itemCount) {
                        val holder =
                            recyclerView!!.findViewHolderForLayoutPosition(i) as MultiSelectableViewHolder?
                        multiController!!.onStateChanged(i, false)
                        if (holder != null) holder.isSelected = false
                    }
                    mode?.finish()
                } else {
                    for (i in 0..<mAdapter!!.itemCount) {
                        val holder =
                            recyclerView!!.findViewHolderForLayoutPosition(i) as MultiSelectableViewHolder?
                        multiController!!.onStateChanged(i, true)
                        if (holder != null) holder.isSelected = true
                    }
                }
                return true
            }

            else -> return false
        }
    }

    private fun executeDisableTask(positions: Array<Int?>) {
        val parallelThreshold = 8
        val pmChannel = MatApp.getPrefs(mContext!!)
            .getInt(BaseActivity.PREFERENCE_PM_CHANNER, BaseActivity.PM_CHANNEL_ROOT_COMMAND)

        val concurrency =
            if (positions.size <= parallelThreshold || pmChannel == BaseActivity.PM_CHANNEL_IFW) 1 else Runtime.getRuntime()
                .availableProcessors() + 1

        val dialogFm = activity?.takeIf { !it.isFinishing }?.supportFragmentManager
        viewLifecycleOwner.lifecycleScope.launch {
            CustomProgressDialogFragment.showProgressDialog(PROGRESS_DIALOG_TAG, dialogFm)
            try {
                val chunkSize = max(1, positions.size / concurrency)
                val chunks = positions.toList().chunked(chunkSize)
                val semaphore = Semaphore(concurrency)
                val results = coroutineScope {
                    chunks.map { chunk ->
                        async(Dispatchers.IO) {
                            try {
                                semaphore.acquire()
                                try {
                                    performDisable(chunk.toTypedArray<Int?>(), pmChannel)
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
                    reloadData(*mSelectedItems)
                }
                if (missingComponentCount > 0) {
                    Toast.makeText(
                        mContext,
                        if (positions.size == 1) R.string.component_not_exist else R.string.a_component_not_exist,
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

    private fun performDisable(params: Array<Int?>, pmChannel: Int): DisableResult {
        var result = DisableResult()
        if (pmChannel == BaseActivity.PM_CHANNEL_SHIZUKU) {
            return disableByShizuku(params)
        } else if (pmChannel == BaseActivity.PM_CHANNEL_IFW && this.isSupportIfw) {
            result.success = disableByIfw(*params)
            if (!result.success) {
                result.errorType = if (!Utils.isRootGrantedOrInit()) 0 else 4
            }
        } else {
            result = disableByPm(params)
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

    private fun disableByShizuku(params: Array<Int?>): DisableResult {
        val result = DisableResult()
        val pm = mContext!!.getPackageManager()
        for (i in params) {
            if (i!! >= mAdapter!!.itemCount) continue
            val entry: T = mAdapter!!.getItem(i) ?: continue
            val cName = ComponentName(entry.packageName!!, entry.className!!)
            val newState =
                if (pm.getComponentEnabledSetting(cName) <= PackageManager.COMPONENT_ENABLED_STATE_ENABLED) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            try {
                val cmd =
                    "pm " + (if (newState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) "enable " else "disable ") + cName.flattenToString()
                val process = ShizukuUtil.newShizukuProcess(cmd)
                if (process.waitFor() != 0) throw Exception("Exit code " + process.exitValue())
            } catch (e: Exception) {
                result.errorType = 3
                result.errorMessage = e.message
                return result
            }
        }
        result.success = true
        return result
    }

    private fun disableByPm(params: Array<Int?>): DisableResult {
        val result = DisableResult()
        val builder = StringBuilder()
        val pm = mContext!!.getPackageManager()
        for (i in params) {
            if (i!! >= mAdapter!!.itemCount) continue
            val entry: T = mAdapter!!.getItem(i) ?: continue
            val cName = ComponentName(entry.packageName!!, entry.className!!)
            builder.append(if (pm.getComponentEnabledSetting(cName) <= PackageManager.COMPONENT_ENABLED_STATE_ENABLED) "pm disable " else "pm enable ")
            builder.append(entry.packageName).append("/")
                .append(Matcher.quoteReplacement(entry.className)).append("\n")
        }

        if (Utils.isRootGrantedOrInit()) {
            val r = Utils.runMultiPmDisableCommand(builder.toString())
            if (r == -2) result.errorType = 2
            result.success = r > 0
            if (!result.success && r != -2) {
                Utils.refreshRootAccess(force = true)
            }
        } else {
            result.success = false
        }
        return result
    }

    override fun onQueryTextChange(query: String?): Boolean {
        if (mAdapter != null) mAdapter!!.getFilter().filter(query)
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

    private class DisableResult {
        var success: Boolean = false
        var errorType: Int = 0
        var errorMessage: String? = null
    }

    class FirstToastDialog : DialogFragment() {
        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            return AlertDialog.Builder(requireContext())
                .setTitle(R.string.hint_first_time)
                .setView(R.layout.dialog_first_toast)
                .setPositiveButton(R.string.ok, null)
                .create()
        }
    }

    companion object {
        private const val TAG = "MultiSelRecyclerLF"
        private const val PROGRESS_DIALOG_TAG = "dialog"
    }
}
