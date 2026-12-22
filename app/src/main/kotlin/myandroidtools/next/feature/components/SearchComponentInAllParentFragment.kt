package myandroidtools.next.feature.components

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.widget.SearchView
import androidx.core.content.edit
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentPagerAdapter
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.viewpager.widget.ViewPager
import androidx.viewpager.widget.ViewPager.OnPageChangeListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myandroidtools.next.MatApp
import myandroidtools.next.R
import myandroidtools.next.core.data.DataFileHelper
import myandroidtools.next.core.model.CnEntry
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.IfwUtil.IfwEntry
import myandroidtools.next.core.privileges.IfwUtil.loadAllIfwFile
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.ui.base.BaseFragment
import myandroidtools.next.core.ui.list.MultiSelectionRecyclerListFragment.FirstToastDialog
import myandroidtools.next.core.ui.theme.SoftTabBar
import myandroidtools.next.core.ui.theme.TabStyleHelper
import myandroidtools.next.core.ui.theme.ToolbarStyleHelper
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Родительский экран «Все сервисы / ресиверы / активити / провайдеры» с вкладками
 * «Общие» и «Системные». Выполняет однократное сканирование APK и IFW-правил на
 * [Dispatchers.IO], владеет общим [SearchView] в тулбаре и передаёт отфильтрованные
 * срезы и счётчики обеим вкладкам.
 */
class SearchComponentInAllParentFragment : BaseFragment(), MenuProvider,
    SearchView.OnQueryTextListener {

    private var type = 0
    private var cType = 0
    private var mContext: Context? = null
    private var mViewPager: ViewPager? = null
    private var mTabLayout: SoftTabBar? = null
    private var searchView: SearchView? = null
    private var searchMenuItem: MenuItem? = null
    private var toggleMenuItem: MenuItem? = null

    internal var ifwTempDir: File? = null
        private set
    internal var mIfwEntry: IfwEntry? = null
    internal var hasLoadIfw: Boolean = false
    internal var loadedWithoutRootInIfw: Boolean = false
    internal var isFullName: Boolean = false
        private set
    internal var searchQuery: String = ""
        private set
    internal var isDataLoaded: Boolean = false
        private set
    internal var isLoading: Boolean = false
        private set

    private var loadedChannel: Int? = null
    private var thirdPartyEntries: MutableList<CnEntry?> = ArrayList()
    private var systemEntries: MutableList<CnEntry?> = ArrayList()

    private val isSupportIfw: Boolean
        get() = cType > 0

    override fun onAttach(context: Context) {
        super.onAttach(context)
        mContext = context
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        type = requireArguments().getInt("type")
        cType = when (type) {
            1 -> IfwUtil.COMPONENT_FLAG_RECEIVER
            2 -> IfwUtil.COMPONENT_FLAG_ACTIVITY
            3 -> 0
            else -> IfwUtil.COMPONENT_FLAG_SERVICE
        }
        val ctx = mContext ?: requireContext()
        val cacheBase = DataFileHelper.getExternalCachePath(ctx) ?: ctx.cacheDir.absolutePath
        ifwTempDir = File(cacheBase, UUID.randomUUID().toString())
        if (savedInstanceState != null) {
            searchQuery = savedInstanceState.getString(STATE_QUERY, "")
            isFullName = savedInstanceState.getBoolean(STATE_FULL_NAME, false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_QUERY, searchQuery)
        outState.putBoolean(STATE_FULL_NAME, isFullName)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val rootView = inflater.inflate(R.layout.fragment_component_parent, container, false)
        mViewPager = rootView.findViewById(R.id.view_pager)
        mViewPager!!.adapter = MyPagerAdapter(this, type)

        mTabLayout = rootView.findViewById(R.id.tab_layout)
        mTabLayout!!.setupWithViewPager(mViewPager)
        TabStyleHelper.applySoftTint(mTabLayout, this)

        mViewPager!!.addOnPageChangeListener(object : OnPageChangeListener {
            private var prevPos = 0

            override fun onPageScrolled(
                position: Int,
                positionOffset: Float,
                positionOffsetPixels: Int
            ) {
            }

            override fun onPageSelected(position: Int) {
                if (prevPos == position) return
                getChildTab(prevPos)?.closeActionMode()
                prevPos = position
            }

            override fun onPageScrollStateChanged(state: Int) {
            }
        })
        return rootView
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val title = when (type) {
            1 -> getString(R.string.search_in_all_receiver)
            2 -> getString(R.string.search_in_all_activity)
            3 -> getString(R.string.search_in_all_provider)
            else -> getString(R.string.search_in_all_services)
        }
        initActionbar(1, title)
        requireActivity().addMenuProvider(this, viewLifecycleOwner, Lifecycle.State.RESUMED)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                RootUtil.rootStateFlow.collect { granted ->
                    val ctx = mContext ?: context
                    if (granted == true && isSupportIfw && loadedWithoutRootInIfw
                        && ctx != null && RootUtil.isPmByIfw(ctx)
                    ) {
                        loadedWithoutRootInIfw = false
                        hasLoadIfw = false
                        startLoadAll()
                    }
                }
            }
        }

        val currentChannel = RootUtil.channelFlow.value
        if (!isDataLoaded || (loadedChannel != null && loadedChannel != currentChannel)) {
            startLoadAll()
        } else {
            pushDataToChildren()
        }
    }

    override fun onDestroyView() {
        searchView = null
        searchMenuItem = null
        toggleMenuItem = null
        mTabLayout = null
        mViewPager = null
        super.onDestroyView()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (mIfwEntry != null && mIfwEntry !== IfwEntry.ROOT_ERROR && mIfwEntry !== IfwEntry.EMPTY) {
            mIfwEntry!!.clear()
        }
        mIfwEntry = null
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

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        inflater.inflate(R.menu.component, menu)

        searchMenuItem = menu.findItem(R.id.search_component)
        searchView = searchMenuItem?.actionView as? SearchView
        val sv = searchView
        val smItem = searchMenuItem
        if (sv != null && smItem != null) {
            sv.queryHint = getString(R.string.hint_app_search)
            if (searchQuery.isNotEmpty()) {
                smItem.expandActionView()
                sv.setQuery(searchQuery, false)
            }
            sv.setOnQueryTextListener(this)
            smItem.setOnActionExpandListener(object : MenuItem.OnActionExpandListener {
                override fun onMenuItemActionExpand(item: MenuItem): Boolean = true

                override fun onMenuItemActionCollapse(item: MenuItem): Boolean {
                    if (searchQuery.isNotEmpty()) {
                        searchQuery = ""
                        applyQueryToChildren()
                    }
                    return true
                }
            })
        }

        toggleMenuItem = menu.findItem(R.id.toggle_name)
        updateToggleIcon()
        ToolbarStyleHelper.tintMenu(menu, requireContext())
    }

    override fun onPrepareMenu(menu: Menu) {
        updateToggleIcon()
        ToolbarStyleHelper.tintMenuItem(toggleMenuItem, requireContext())
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                requireActivity().onBackPressed()
                true
            }

            R.id.toggle_name -> {
                isFullName = !isFullName
                updateToggleIcon()
                ToolbarStyleHelper.tintMenuItem(toggleMenuItem, requireContext())
                for (pos in 0..1) {
                    getChildTab(pos)?.setFullNameFromParent(isFullName, searchQuery)
                }
                true
            }

            R.id.start_multi_select -> {
                val currentPos = mViewPager?.currentItem ?: 0
                getChildTab(currentPos)?.startMultiSelect()
                true
            }

            else -> false
        }
    }

    private fun updateToggleIcon() {
        toggleMenuItem?.setIcon(
            if (isFullName) R.drawable.ic_short_name else R.drawable.ic_full_name_white
        )
    }

    override fun onQueryTextSubmit(query: String?): Boolean = true

    override fun onQueryTextChange(newText: String?): Boolean {
        val nextQuery = newText.orEmpty()
        if (nextQuery == searchQuery && isDataLoaded) {
            return true
        }
        searchQuery = nextQuery
        if (isDataLoaded) {
            applyQueryToChildren()
        }
        return true
    }

    internal fun startLoadAll() {
        val ctx = mContext ?: context ?: return
        val tempDir = ifwTempDir ?: return
        isLoading = true
        loadedChannel = RootUtil.channelFlow.value
        for (pos in 0..1) {
            getChildTab(pos)?.setLoadingFromParent()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val isIfw = isSupportIfw && RootUtil.isPmByIfw(ctx)
                    var loadedIfw: IfwEntry? = mIfwEntry
                    var ifwOk = hasLoadIfw
                    if (isIfw) {
                        loadedIfw = try {
                            loadAllIfwFile(IfwUtil.COMPONENT_FLAG_ALL, tempDir, hasLoadIfw)
                        } catch (e: Exception) {
                            Log.e(TAG, "loadAllMyIfw error", e)
                            null
                        }
                        if (loadedIfw != null && loadedIfw !== IfwEntry.ROOT_ERROR) {
                            ifwOk = true
                        }
                    }
                    val (thirdParty, system) = scanComponentsSplitAsync(ctx, type, cType, isIfw, loadedIfw)
                    LoadResult(thirdParty, system, isIfw, loadedIfw, ifwOk)
                }

                if (!isAdded) return@launch
                mIfwEntry = result.ifwEntry
                hasLoadIfw = result.ifwLoaded
                thirdPartyEntries = result.thirdParty
                systemEntries = result.system
                isDataLoaded = true
                isLoading = false
                loadedWithoutRootInIfw = result.isIfw
                    && (!hasLoadIfw || mIfwEntry == null || mIfwEntry === IfwEntry.ROOT_ERROR)

                pushDataToChildren()

                val prefs = MatApp.getPrefs(ctx)
                if (!prefs.getBoolean("first_toast", false)
                    && activity != null && !requireActivity().isFinishing
                ) {
                    try {
                        FirstToastDialog().show(childFragmentManager, "first")
                    } catch (_: Exception) {
                    }
                    prefs.edit { putBoolean("first_toast", true) }
                }
                if (result.isIfw && !hasLoadIfw && mIfwEntry != null && mIfwEntry!!.status < 0) {
                    Toast.makeText(ctx, R.string.load_ifw_by_root_failed, Toast.LENGTH_SHORT).show()
                }
            } catch (e: CancellationException) {
                isLoading = false
                throw e
            } catch (e: Exception) {
                isLoading = false
                Log.e(TAG, "Load all search components failed", e)
                if (isAdded) {
                    for (pos in 0..1) {
                        getChildTab(pos)?.finishLoadingOnError()
                    }
                }
            }
        }
    }

    internal fun getEntriesForTab(isSystem: Boolean): MutableList<CnEntry?> {
        return if (isSystem) systemEntries else thirdPartyEntries
    }

    private fun pushDataToChildren() {
        val tab0Count = thirdPartyEntries.size
        val tab1Count = systemEntries.size
        if (searchQuery.isBlank()) {
            TabStyleHelper.updateTabCount(mTabLayout, 0, tab0Count)
            TabStyleHelper.updateTabCount(mTabLayout, 1, tab1Count)
        }
        for (pos in 0..1) {
            val child = getChildTab(pos) ?: continue
            child.syncParentIfw(mIfwEntry, hasLoadIfw)
            child.applyParentData(getEntriesForTab(pos == 1), isFullName, searchQuery)
        }
    }

    private fun applyQueryToChildren() {
        for (pos in 0..1) {
            val child = getChildTab(pos)
            if (child != null && child.view != null) {
                child.applySearchQuery(searchQuery)
            } else if (searchQuery.isBlank()) {
                TabStyleHelper.updateTabCount(mTabLayout, pos, getEntriesForTab(pos == 1).size)
            }
        }
    }

    private fun getChildTab(position: Int): SearchComponentInAllFragment? {
        val pager = mViewPager ?: return null
        return childFragmentManager.findFragmentByTag(
            "android:switcher:${pager.id}:$position"
        ) as? SearchComponentInAllFragment
    }

    private class LoadResult(
        val thirdParty: MutableList<CnEntry?>,
        val system: MutableList<CnEntry?>,
        val isIfw: Boolean,
        val ifwEntry: IfwEntry?,
        val ifwLoaded: Boolean
    )

    private class MyPagerAdapter(
        fragment: Fragment,
        private val type: Int
    ) : FragmentPagerAdapter(
        fragment.childFragmentManager,
        BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT
    ) {
        private val titles: Array<String?> = fragment.resources.getStringArray(
            R.array.component_listfragment_title
        )

        override fun getItem(position: Int): Fragment {
            return SearchComponentInAllFragment.newTabInstance(type, position == 1)
        }

        override fun getCount(): Int = titles.size

        override fun getPageTitle(position: Int): CharSequence? = titles[position]
    }

    companion object {
        private const val TAG = "SearchCompAllParent"
        private const val STATE_QUERY = "state_query"
        private const val STATE_FULL_NAME = "state_full_name"

        fun newInstance(type: Int): SearchComponentInAllParentFragment {
            val args = Bundle()
            args.putInt("type", type)
            return SearchComponentInAllParentFragment().apply { arguments = args }
        }

        internal suspend fun scanComponentsSplitAsync(
            ctx: Context,
            type: Int,
            cType: Int,
            isIfw: Boolean,
            ifwEntry: IfwEntry?
        ): Pair<MutableList<CnEntry?>, MutableList<CnEntry?>> {
            val pm = ctx.packageManager
            val pkgInfos = pm.getInstalledPackages(0)
            val perPackage = ComponentInspector.mapParallel(pkgInfos) { pkgInfo ->
                val aInfo = pkgInfo?.applicationInfo ?: return@mapParallel null
                val isSystem = (aInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val models = ComponentInspector.getComponentModels(
                    ctx,
                    aInfo.packageName,
                    type,
                    aInfo.sourceDir,
                    sort = false,
                    lastUpdateTime = pkgInfo.lastUpdateTime
                )
                if (models.isEmpty()) return@mapParallel null
                val appLabel = ComponentInspector.getAppLabel(pm, aInfo)
                val entries = ArrayList<CnEntry>(models.size)
                for (model in models) {
                    if (model == null) continue
                    val entry = CnEntry()
                    entry.isSystem = isSystem
                    entry.packageName = aInfo.packageName
                    entry.className = model.className
                    entry.label = appLabel
                    if (isIfw) {
                        entry.isIfwed = IfwUtil.isComponentInIfw(
                            entry.packageName!!,
                            model.className,
                            cType,
                            ifwEntry
                        )
                    } else {
                        entry.enabled = ComponentInspector.isComponentEnabled(model, pm)
                    }
                    entries.add(entry)
                }
                isSystem to entries
            }
            val thirdParty: MutableList<CnEntry?> = ArrayList()
            val system: MutableList<CnEntry?> = ArrayList()
            for (pair in perPackage) {
                if (pair == null) continue
                if (pair.first) system.addAll(pair.second) else thirdParty.addAll(pair.second)
            }
            val comparator = Comparator<CnEntry?> { lhs, rhs ->
                var result = lhs!!.packageName!!.compareTo(rhs!!.packageName!!)
                if (result == 0) {
                    result = ComponentInspector.compareSimpleClassNames(lhs.className!!, rhs.className!!)
                }
                result
            }
            thirdParty.sortWith(comparator)
            system.sortWith(comparator)
            return Pair(thirdParty, system)
        }

        internal fun scanComponentsSplit(
            ctx: Context,
            type: Int,
            cType: Int,
            isIfw: Boolean,
            ifwEntry: IfwEntry?
        ): Pair<MutableList<CnEntry?>, MutableList<CnEntry?>> {
            val thirdParty: MutableList<CnEntry?> = ArrayList()
            val system: MutableList<CnEntry?> = ArrayList()
            val pm = ctx.packageManager
            val pkgInfos = pm.getInstalledPackages(0)
            for (pkgInfo in pkgInfos) {
                val aInfo = pkgInfo?.applicationInfo ?: continue
                val isSystem = (aInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val models = ComponentInspector.getComponentModels(
                    ctx,
                    aInfo.packageName,
                    type,
                    aInfo.sourceDir,
                    sort = false,
                    lastUpdateTime = pkgInfo.lastUpdateTime
                )
                if (models.isEmpty()) continue
                val appLabel = ComponentInspector.getAppLabel(pm, aInfo)
                val targetList = if (isSystem) system else thirdParty
                for (model in models) {
                    if (model == null) continue
                    val entry = CnEntry()
                    entry.isSystem = isSystem
                    entry.packageName = aInfo.packageName
                    entry.className = model.className
                    entry.label = appLabel
                    if (isIfw) {
                        entry.isIfwed = IfwUtil.isComponentInIfw(
                            entry.packageName!!,
                            model.className,
                            cType,
                            ifwEntry
                        )
                    } else {
                        entry.enabled = ComponentInspector.isComponentEnabled(model, pm)
                    }
                    targetList.add(entry)
                }
            }
            val comparator = Comparator<CnEntry?> { lhs, rhs ->
                var result = lhs!!.packageName!!.compareTo(rhs!!.packageName!!)
                if (result == 0) {
                    result = ComponentInspector.compareSimpleClassNames(lhs.className!!, rhs.className!!)
                }
                result
            }
            thirdParty.sortWith(comparator)
            system.sortWith(comparator)
            return Pair(thirdParty, system)
        }
    }
}
