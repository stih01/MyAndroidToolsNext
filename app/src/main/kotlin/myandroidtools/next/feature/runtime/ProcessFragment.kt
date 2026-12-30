package myandroidtools.next.feature.runtime

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Process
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
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SearchView
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentPagerAdapter
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager.widget.ViewPager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import myandroidtools.next.core.ui.theme.showToast
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myandroidtools.next.R
import myandroidtools.next.core.model.ProcessEntry
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.privileges.ShizukuUtil
import myandroidtools.next.core.system.ApkIconLoader
import myandroidtools.next.core.ui.base.BaseActivity
import myandroidtools.next.core.ui.base.BaseFragment
import myandroidtools.next.core.ui.base.RecyclerListFragment
import myandroidtools.next.core.ui.base.SearchMenuHelper
import myandroidtools.next.core.ui.dialog.EnsureDialogFragment
import myandroidtools.next.core.ui.theme.SoftTabBar
import myandroidtools.next.core.ui.theme.TabStyleHelper
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.util.Locale
import java.util.regex.Pattern

class ProcessFragment : BaseFragment(), MenuProvider, SearchView.OnQueryTextListener {
    private val searchMenuHelper = SearchMenuHelper()
    private val _snapshotFlow = MutableStateFlow<ProcessSnapshot>(ProcessSnapshot.Loading)
    internal val snapshotFlow: StateFlow<ProcessSnapshot> = _snapshotFlow

    private var viewPager: ViewPager? = null
    private var tabBar: SoftTabBar? = null
    private var pageChangeListener: ViewPager.OnPageChangeListener? = null
    private var loadProcessesJob: Job? = null
    private var loadedChannel: Int? = null
    private var currentQuery: String = ""

    private val activeTabFilterable = object : Filterable {
        override fun getFilter(): Filter {
            val adapter = activePageFragment()?.recyclerAdapter as? Filterable
            return adapter?.filter ?: NO_OP_FILTER
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return inflater.inflate(R.layout.fragment_component_parent, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initActionbar(0, getString(R.string.process))

        val pager = view.findViewById<ViewPager>(R.id.view_pager)
        pager.adapter = ProcessPagerAdapter(this)
        pager.offscreenPageLimit = 2
        viewPager = pager

        val tabs = view.findViewById<SoftTabBar>(R.id.tab_layout)
        tabs.setupWithViewPager(pager)
        TabStyleHelper.applySoftTint(tabs, this)
        tabBar = tabs

        val listener = object : ViewPager.SimpleOnPageChangeListener() {
            override fun onPageSelected(position: Int) {
                applyQueryToPages(position)
            }
        }
        pager.addOnPageChangeListener(listener)
        pageChangeListener = listener

        childFragmentManager.setFragmentResultListener(REQ_STOP_NATIVE, viewLifecycleOwner) { _, result ->
            if (!result.getBoolean(EnsureDialogFragment.KEY_CONFIRMED, false)) return@setFragmentResultListener
            val target = ProcessEntry().apply {
                pid = result.getInt(KEY_STOP_PID)
                uid = result.getInt(KEY_STOP_UID, -1)
                processName = result.getString(KEY_STOP_NAME)
                pkgName = result.getString(KEY_STOP_PKG)
            }
            if (target.pid > 0 && !target.processName.isNullOrBlank()) {
                killProcess(target)
            }
        }

        requireActivity().addMenuProvider(this, viewLifecycleOwner, Lifecycle.State.RESUMED)

        startLoadProcesses()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                RootUtil.channelFlow.collect { channel ->
                    if (loadedChannel != null && loadedChannel != channel) {
                        startLoadProcesses()
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        searchMenuHelper.detach()
        pageChangeListener?.let { viewPager?.removeOnPageChangeListener(it) }
        pageChangeListener = null
        viewPager = null
        tabBar = null
        super.onDestroyView()
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        searchMenuHelper.onCreateMenu(
            menu,
            inflater,
            getString(R.string.hint_process_search),
            this
        )
        val refreshItem = menu.add(0, R.id.process_refresh, 1, R.string.refresh)
        refreshItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        refreshItem.setIcon(R.drawable.ic_refresh_white)
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.process_refresh) {
            activePageFragment()?.recyclerListView?.scrollToPosition(0)
            startLoadProcesses()
            return true
        }
        return false
    }

    override fun onQueryTextSubmit(query: String?): Boolean = true

    override fun onQueryTextChange(newText: String?): Boolean {
        if (view == null) return true
        currentQuery = newText.orEmpty()
        return searchMenuHelper.onQueryTextChange(
            currentQuery,
            activeTabFilterable,
            viewLifecycleOwner
        )
    }

    internal fun activeFilterFor(tabIndex: Int): String {
        val currentPosition = viewPager?.currentItem ?: TAB_THIRD_PARTY
        return if (currentPosition == tabIndex) currentQuery else ""
    }

    private fun activePageFragment(): ProcessPageFragment? {
        val position = viewPager?.currentItem ?: TAB_THIRD_PARTY
        return findPageFragment(position)
    }

    private fun findPageFragment(tabIndex: Int): ProcessPageFragment? {
        for (fragment in childFragmentManager.fragments) {
            if (fragment is ProcessPageFragment && fragment.tabIndex == tabIndex) {
                return fragment
            }
        }
        return null
    }

    private fun applyQueryToPages(selectedPosition: Int) {
        for (fragment in childFragmentManager.fragments) {
            if (fragment is ProcessPageFragment) {
                fragment.applyFilter(if (fragment.tabIndex == selectedPosition) currentQuery else "")
            }
        }
    }

    private fun updateTabCounts(snapshot: ProcessSnapshot) {
        val tabs = tabBar ?: return
        when (snapshot) {
            is ProcessSnapshot.Loaded -> {
                TabStyleHelper.updateTabCount(tabs, TAB_THIRD_PARTY, snapshot.thirdParty.size)
                TabStyleHelper.updateTabCount(tabs, TAB_SYSTEM, snapshot.system.size)
                TabStyleHelper.updateTabCount(tabs, TAB_NATIVE, snapshot.native.size)
            }
            is ProcessSnapshot.Error -> {
                hideTabCount(tabs, TAB_THIRD_PARTY)
                hideTabCount(tabs, TAB_SYSTEM)
                hideTabCount(tabs, TAB_NATIVE)
            }
            is ProcessSnapshot.Loading -> Unit
        }
    }

    private fun hideTabCount(tabs: SoftTabBar, position: Int) {
        if (position !in 0 until tabs.tabCount) return
        tabs.getTabViewAt(position)?.findViewById<TextView>(R.id.tab_count)?.visibility = View.GONE
    }

    private fun startLoadProcesses() {
        // Гонка: быстрые нажатия «обновить» / переключение канала / повторный kill
        // порождают параллельные загрузки `ps`, и устаревшая загрузка, завершившаяся
        // позже, могла перезаписать свежий список. Отменяем предыдущую задачу.
        val taskChannel = RootUtil.channelFlow.value
        val useShizuku = taskChannel == BaseActivity.PM_CHANNEL_SHIZUKU
        loadProcessesJob?.cancel()
        loadProcessesJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                _snapshotFlow.value = ProcessSnapshot.Loading
                val snapshot = withContext(Dispatchers.IO) {
                    loadProcessSnapshot(useShizuku)
                }
                loadedChannel = taskChannel
                updateTabCounts(snapshot)
                _snapshotFlow.value = snapshot
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load processes failed", e)
                val fallback = ProcessSnapshot.Error(useShizuku)
                updateTabCounts(fallback)
                _snapshotFlow.value = fallback
            }
        }
    }

    internal fun onStopRequested(tabIndex: Int, entry: ProcessEntry) {
        if (tabIndex != TAB_NATIVE) {
            killProcess(entry)
            return
        }
        confirmKillNativeProcess(entry)
    }

    private fun confirmKillNativeProcess(entry: ProcessEntry) {
        if (!isAdded || childFragmentManager.findFragmentByTag(REQ_STOP_NATIVE) != null) return
        val name = entry.processName ?: return
        val critical = isCriticalNativeProcess(entry)
        val title = getString(
            if (critical) R.string.process_stop_critical_title else R.string.process_stop_native_title
        )
        val message = getString(
            if (critical) R.string.process_stop_critical_message else R.string.process_stop_native_message,
            name,
            entry.pid
        )
        val payload = Bundle().apply {
            putInt(KEY_STOP_PID, entry.pid)
            putInt(KEY_STOP_UID, entry.uid)
            putString(KEY_STOP_NAME, name)
            putString(KEY_STOP_PKG, entry.pkgName)
        }
        EnsureDialogFragment.newInstance(
            title = title,
            message = message,
            requestKey = REQ_STOP_NATIVE,
            positiveButtonRes = R.string.stop,
            isDanger = true,
            payload = payload
        ).show(childFragmentManager, REQ_STOP_NATIVE)
    }

    internal fun killProcess(entry: ProcessEntry) {
        val appContext = requireContext().applicationContext
        val useShizuku = RootUtil.isPmByShizuku(appContext)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    if (useShizuku) {
                        if (!ShizukuUtil.isAuthorisedSync()) return@withContext KillOutcome.NO_PRIVILEGES
                        if (!isSameProcess(entry, useShizuku = true)) {
                            return@withContext KillOutcome.ALREADY_GONE
                        }
                        killViaShizuku(appContext, entry)
                    } else {
                        when {
                            // PID за это время мог быть переиспользован ядром: убеждаемся,
                            // что за ним по-прежнему стоит тот же самый процесс.
                            !isSameProcess(entry, useShizuku = false) -> KillOutcome.ALREADY_GONE
                            !RootUtil.isRootGrantedOrInit() -> KillOutcome.NO_PRIVILEGES
                            killWithEscalation(entry) -> KillOutcome.SUCCESS
                            else -> KillOutcome.FAILED
                        }
                    }
                }
                when (outcome) {
                    KillOutcome.SUCCESS, KillOutcome.ALREADY_GONE -> startLoadProcesses()
                    KillOutcome.NO_PRIVILEGES -> showToast(
                        if (useShizuku) R.string.restore_shizuku_unavailable
                        else R.string.failed_to_gain_root
                    )
                    KillOutcome.NEED_ROOT -> showToast(R.string.process_stop_requires_root)
                    KillOutcome.FAILED -> showToast(R.string.failed_to_stop_process)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Kill process failed", e)
            }
        }
    }

    private fun loadProcessSnapshot(useShizuku: Boolean): ProcessSnapshot {
        val ctx = context?.applicationContext ?: return ProcessSnapshot.Error(useShizuku)
        val processes = loadAllProcesses(ctx, useShizuku)
            ?: return ProcessSnapshot.Error(useShizuku)

        val pm = ctx.packageManager
        val pkgFlagsCache = HashMap<String, Int?>()
        val uidTabCache = HashMap<Int, Int?>()
        val thirdParty = ArrayList<ProcessEntry>()
        val system = ArrayList<ProcessEntry>()
        val nativeList = ArrayList<ProcessEntry>()

        for (entry in processes) {
            when (classifyProcess(pm, entry, pkgFlagsCache, uidTabCache)) {
                TAB_THIRD_PARTY -> thirdParty.add(entry)
                TAB_SYSTEM -> system.add(entry)
                else -> nativeList.add(entry)
            }
        }
        thirdParty.sortWith(RSS_DESC_COMPARATOR)
        system.sortWith(RSS_DESC_COMPARATOR)
        nativeList.sortWith(RSS_DESC_COMPARATOR)
        return ProcessSnapshot.Loaded(
            thirdParty = thirdParty,
            system = system,
            native = nativeList
        )
    }

    private fun loadAllProcesses(ctx: Context, useShizuku: Boolean): List<ProcessEntry>? {
        val compactOut = runPs(useShizuku, PS_COMPACT_CMD) ?: return null
        val compactParsed = parseCompactPs(ctx, compactOut)
        if (compactParsed.isNotEmpty()) {
            return compactParsed
        }

        // Fallback на обычный `ps`, если прошивка/busybox не поддерживает `-A -o UID,PID,RSS,NAME`.
        val legacyOut = runPs(useShizuku, PS_LEGACY_CMD) ?: return null
        val legacyParsed = parseLegacyPs(ctx, legacyOut)
        if (legacyParsed.isNotEmpty()) {
            return legacyParsed
        }

        if (compactOut.isNotEmpty() || legacyOut.isNotEmpty()) {
            val dumpLines = if (compactOut.isNotEmpty()) compactOut else legacyOut
            dumpUnparsedPs(ctx, dumpLines)
        }
        return emptyList()
    }

    private fun dumpUnparsedPs(ctx: Context, stdout: List<String?>) {
        val cacheDir = ctx.externalCacheDir ?: return
        val path = cacheDir.toString() + File.separator + "process_result"
        try {
            FileWriter(path).use { writer ->
                for (line in stdout) {
                    if (line == null) continue
                    writer.write(line)
                    writer.write("\r\n")
                }
                writer.flush()
                Log.e(TAG, "process result parse empty,saved at $path")
            }
        } catch (_: IOException) {
        }
    }

    private fun parseCompactPs(ctx: Context, lines: List<String?>): List<ProcessEntry> {
        val result = ArrayList<ProcessEntry>()
        for (line in lines) {
            if (line == null) continue
            val matcher = PS_COMPACT_PATTERN.matcher(line)
            if (!matcher.matches()) continue
            val uidToken = matcher.group(1) ?: continue
            val pid = matcher.group(2)?.toIntOrNull() ?: continue
            val rssKb = matcher.group(3)?.toIntOrNull() ?: continue
            val name = matcher.group(4)?.trim() ?: continue
            if (name.isEmpty() || isKernelThread(name)) continue
            val entry = ProcessEntry()
            entry.uid = parseUidToken(uidToken)
            entry.pid = pid
            entry.memory = rssKb
            entry.processName = name
            entry.pkgName = resolvePkgName(name)
            entry.metaText = buildMetaText(ctx, entry)
            result.add(entry)
        }
        return result
    }

    private fun parseLegacyPs(ctx: Context, lines: List<String?>): List<ProcessEntry> {
        val result = ArrayList<ProcessEntry>()
        for (line in lines) {
            if (line == null) continue
            val matcher = PS_MAIN_PATTERN.matcher(line)
            if (!matcher.matches()) continue
            val uidToken = matcher.group(1) ?: continue
            val pid = matcher.group(2)?.toIntOrNull() ?: continue
            val rssKb = matcher.group(3)?.toIntOrNull() ?: continue
            val name = matcher.group(4)?.trim() ?: continue
            if (name.isEmpty() || isKernelThread(name)) continue
            val entry = ProcessEntry()
            entry.uid = parseUidToken(uidToken)
            entry.pid = pid
            entry.memory = rssKb
            entry.processName = name
            entry.pkgName = resolvePkgName(name)
            entry.metaText = buildMetaText(ctx, entry)
            result.add(entry)
        }

        if (result.isNotEmpty()) return result

        // Fallback-формат busybox.
        for (line in lines) {
            if (line == null) continue
            val matcher = PS_BUSYBOX_PATTERN.matcher(line)
            if (!matcher.matches()) continue
            val pid = matcher.group(1)?.toIntOrNull() ?: continue
            val userid = matcher.group(2)?.toIntOrNull() ?: continue
            if (userid < 0) continue
            val name = matcher.group(3)?.trim() ?: continue
            if (name.isEmpty() || isKernelThread(name)) continue
            val entry = ProcessEntry()
            entry.pid = pid
            entry.uid = userid
            entry.memory = -100
            entry.processName = name
            entry.pkgName = resolvePkgName(name)
            entry.metaText = buildMetaText(ctx, entry)
            result.add(entry)
        }
        return result
    }

    private fun classifyProcess(
        pm: PackageManager,
        entry: ProcessEntry,
        pkgFlagsCache: MutableMap<String, Int?>,
        uidTabCache: MutableMap<Int, Int?>
    ): Int {
        val candidatePkg = entry.pkgName ?: entry.processName?.let(::resolvePkgName)
        if (!candidatePkg.isNullOrBlank()) {
            val flags = getPkgFlags(pm, candidatePkg, pkgFlagsCache)
            if (flags != null) {
                return if ((flags and ApplicationInfo.FLAG_SYSTEM) != 0) TAB_SYSTEM else TAB_THIRD_PARTY
            }
        }
        // Для UID < FIRST_APP_USER_ID (например 1000/system) не резолвим пакеты по UID,
        // иначе нативные процессы вроде servicemanager и qseecomd попали бы в «Системные».
        if (entry.uid < FIRST_APP_USER_ID) return TAB_NATIVE
        // Дочерние нативные бинарники (su, sh, logcat, /system/bin/...) наследуют UID
        // приложения-родителя, но не являются Android-процессами с точкой в имени.
        val procName = entry.processName.orEmpty()
        if (procName.startsWith("/") || !procName.contains('.')) return TAB_NATIVE
        return uidTabCache.getOrPut(entry.uid) {
            val pkgs = try {
                pm.getPackagesForUid(entry.uid)
            } catch (_: Exception) {
                null
            }
            if (pkgs.isNullOrEmpty()) {
                null
            } else if (pkgs.any { pkg ->
                    val flags = getPkgFlags(pm, pkg, pkgFlagsCache)
                    flags == null || (flags and ApplicationInfo.FLAG_SYSTEM) != 0
                }
            ) {
                TAB_SYSTEM
            } else {
                TAB_THIRD_PARTY
            }
        } ?: TAB_NATIVE
    }

    private fun getPkgFlags(
        pm: PackageManager,
        pkgName: String,
        cache: MutableMap<String, Int?>
    ): Int? {
        if (cache.containsKey(pkgName)) return cache[pkgName]
        val flags = try {
            pm.getApplicationInfo(pkgName, 0).flags
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        cache[pkgName] = flags
        return flags
    }

    /** Исход остановки процесса: успех / процесса уже нет / нет привилегий / нужен root / ошибка. */
    private enum class KillOutcome { SUCCESS, ALREADY_GONE, NO_PRIVILEGES, NEED_ROOT, FAILED }

    /**
     * Выполняет `ps` выбранным каналом без несанкционированного fallback в root.
     * null — канал недоступен (права не получены / поток оборван).
     */
    private fun runPs(useShizuku: Boolean, cmd: String): MutableList<String?>? {
        return if (useShizuku) {
            if (!ShizukuUtil.isAuthorisedSync()) {
                null
            } else {
                val res = ShizukuUtil.runShizukuCommandForFullResult(cmd) ?: return null
                if (res.exitCode != 0) mutableListOf() else res.out.toMutableList()
            }
        } else {
            RootUtil.runRootCommandForResult(cmd)
        }
    }

    /**
     * Проверяет по свежему `ps`, что за PID всё ещё стоит тот же процесс,
     * который был показан в списке. Ядро может переиспользовать освободившийся
     * PID для другого процесса — «убивать» вслепую в таком случае нельзя.
     */
    private fun isSameProcess(entry: ProcessEntry, useShizuku: Boolean): Boolean {
        val wantedName = entry.processName ?: return false
        val compactOut = runPs(useShizuku, PS_COMPACT_CMD) ?: return false
        if (matchesCompactPs(compactOut, entry.pid, wantedName)) return true
        if (compactOut.isNotEmpty()) {
            // Если compact-формат вообще сработал (в нём есть валидные строки),
            // значит процесса с таким PID/именем действительно уже нет.
            if (compactOut.any { it != null && PS_COMPACT_PATTERN.matcher(it).matches() }) {
                return false
            }
        }

        val legacyOut = runPs(useShizuku, PS_LEGACY_CMD) ?: return false
        return matchesLegacyPs(legacyOut, entry.pid, wantedName)
    }

    private fun matchesCompactPs(lines: List<String?>, wantedPid: Int, wantedName: String): Boolean {
        for (line in lines) {
            if (line == null) continue
            val matcher = PS_COMPACT_PATTERN.matcher(line)
            if (matcher.matches() &&
                matcher.group(2)?.toIntOrNull() == wantedPid &&
                matcher.group(4)?.trim() == wantedName
            ) {
                return true
            }
        }
        return false
    }

    private fun matchesLegacyPs(lines: List<String?>, wantedPid: Int, wantedName: String): Boolean {
        for (line in lines) {
            if (line == null) continue
            val main = PS_MAIN_PATTERN.matcher(line)
            if (main.matches() &&
                main.group(2)?.toIntOrNull() == wantedPid &&
                main.group(4)?.trim() == wantedName
            ) {
                return true
            }
            val fallback = PS_BUSYBOX_PATTERN.matcher(line)
            if (fallback.matches() &&
                fallback.group(1)?.toIntOrNull() == wantedPid &&
                fallback.group(3)?.trim() == wantedName
            ) {
                return true
            }
        }
        return false
    }

    private fun isInstalledPackage(pm: PackageManager, pkg: String): Boolean {
        return try {
            pm.getPackageInfo(pkg, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    /**
     * В режиме Shizuku Unix `kill` для чужих приложений запрещён ядром (UID 2000),
     * поэтому останавливаем пакет целиком через `am force-stop`.
     */
    private fun killViaShizuku(appContext: Context, entry: ProcessEntry): KillOutcome {
        val pkg = entry.pkgName ?: entry.processName?.let(::resolvePkgName)
        if (pkg.isNullOrBlank() || !isInstalledPackage(appContext.packageManager, pkg)) {
            return KillOutcome.NEED_ROOT
        }
        val userId = Process.myUid() / PER_USER_RANGE
        val cmd = "am force-stop --user $userId ${RootUtil.quoteSh(pkg)}"
        val res = ShizukuUtil.runShizukuCommandForFullResult(cmd)
            ?: return KillOutcome.NO_PRIVILEGES
        if (res.exitCode != 0) {
            return KillOutcome.NEED_ROOT
        }
        Thread.sleep(100)
        return if (isSameProcess(entry, useShizuku = true)) {
            KillOutcome.NEED_ROOT
        } else {
            KillOutcome.SUCCESS
        }
    }

    /**
     * Сначала SIGTERM (штатное завершение); если через 100 мс процесс всё ещё жив —
     * добиваем SIGKILL, т.к. часть процессов игнорирует TERM.
     */
    private fun killWithEscalation(entry: ProcessEntry): Boolean {
        if (!runKillSignal(entry.pid, null)) return false
        Thread.sleep(100)
        if (!isSameProcess(entry, useShizuku = false)) return true
        return runKillSignal(entry.pid, 9)
    }

    /** Отправляет сигнал процессу от имени root; signal == null — SIGTERM. */
    private fun runKillSignal(pid: Int, signal: Int?): Boolean {
        val cmd = if (signal == null) "kill $pid" else "kill -$signal $pid"
        return RootUtil.runRootCommand(cmd)
    }

    private class ProcessPagerAdapter(fragment: Fragment) : FragmentPagerAdapter(
        fragment.childFragmentManager,
        BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT
    ) {
        private val titles: Array<String?> = fragment.resources.getStringArray(
            R.array.process_fragment_title
        )

        override fun getItem(position: Int): Fragment {
            return ProcessPageFragment.newInstance(tabIndex = position)
        }

        override fun getCount(): Int = TAB_COUNT

        override fun getPageTitle(position: Int): CharSequence? = titles.getOrNull(position)
    }

    internal sealed class ProcessSnapshot {
        data object Loading : ProcessSnapshot()
        data class Loaded(
            val thirdParty: List<ProcessEntry>,
            val system: List<ProcessEntry>,
            val native: List<ProcessEntry>
        ) : ProcessSnapshot()
        data class Error(val useShizuku: Boolean) : ProcessSnapshot()
    }

    companion object {
        private const val TAG = "ProcessFragment"
        internal const val TAB_THIRD_PARTY = 0
        internal const val TAB_SYSTEM = 1
        internal const val TAB_NATIVE = 2
        private const val TAB_COUNT = 3
        private const val REQ_STOP_NATIVE = "process_stop_native"
        private const val KEY_STOP_PID = "stop_pid"
        private const val KEY_STOP_UID = "stop_uid"
        private const val KEY_STOP_NAME = "stop_name"
        private const val KEY_STOP_PKG = "stop_pkg"
        private const val PER_USER_RANGE = 100_000
        private const val FIRST_APP_USER_ID = 10_000
        private const val FIRST_ISOLATED_UID = 99_000

        private const val PS_COMPACT_CMD = "ps -A -o UID,PID,RSS,NAME"
        private const val PS_LEGACY_CMD = "ps"

        private val CRITICAL_NATIVE_PROCESSES = setOf(
            "init",
            "ueventd",
            "servicemanager",
            "hwservicemanager",
            "vndservicemanager",
            "system_server",
            "zygote",
            "zygote64",
            "webview_zygote",
            "app_zygote",
            "lmkd",
            "logd",
            "vold",
            "surfaceflinger",
            "keystore2",
            "installd",
            "netd",
            "tombstoned"
        )

        private val RSS_DESC_COMPARATOR = Comparator<ProcessEntry> { a, b ->
            val memCmp = b.memory.compareTo(a.memory)
            if (memCmp != 0) return@Comparator memCmp
            val nameCmp = (a.processName ?: "").compareTo(b.processName ?: "", ignoreCase = true)
            if (nameCmp != 0) return@Comparator nameCmp
            a.pid.compareTo(b.pid)
        }

        internal fun isCriticalNativeProcess(entry: ProcessEntry): Boolean {
            if (entry.pid == 1) return true
            val rawName = entry.processName ?: return false
            val shortName = rawName.substringAfterLast('/').substringBefore(':')
            return shortName in CRITICAL_NATIVE_PROCESSES
        }

        private val NO_OP_FILTER = object : Filter() {
            override fun performFiltering(constraint: CharSequence?): FilterResults = FilterResults()
            override fun publishResults(constraint: CharSequence?, results: FilterResults?) = Unit
        }

        /**
         * Компактный формат вывода `ps -A -o UID,PID,RSS,NAME` (toybox Android 8+):
         *   10213  3253 116019 com.miui.miwallpaper
         *   u0_a213 3253 116019 com.miui.miwallpaper
         *   system 1234  98120 com.android.settings
         */
        internal val PS_COMPACT_PATTERN: Pattern = Pattern.compile(
            "^\\s*(\\S+)\\s+(\\d+)\\s+(\\d+)\\s+(.+?)\\s*$"
        )

        /**
         * Основной legacy-формат вывода `ps` (в т.ч. MIUI с опциональной колонкой ADJ):
         *   USER PID [ADJ] PPID VSIZE RSS WCHAN PC STAT NAME
         */
        internal val PS_MAIN_PATTERN: Pattern = Pattern.compile(
            "^\\s*(\\S+)\\s+(\\d+)\\s+(?:-?\\d+\\s+)?\\d+\\s+\\d+\\s+(\\d+)\\s+\\S+\\s+\\S+\\s+\\S+\\s+(.+?)\\s*$"
        )

        /**
         * Fallback-формат (busybox):
         *   1688 1000 0:00 {otion.superuser} com.genymotion.superuser
         */
        internal val PS_BUSYBOX_PATTERN: Pattern = Pattern.compile(
            "^\\s*(\\d+)\\s+(\\d+)\\s+\\d+:\\d+\\s+\\{[\\w:./-]+\\}\\s+(.+?)\\s*$"
        )

        private val APP_UID_PATTERN: Pattern = Pattern.compile("^u(\\d+)_a(\\d+)$")
        private val ISOLATED_UID_PATTERN: Pattern = Pattern.compile("^u(\\d+)_i(\\d+)$")

        private val NAMED_UIDS = mapOf(
            "root" to 0,
            "system" to 1000,
            "radio" to 1001,
            "bluetooth" to 1002,
            "graphics" to 1003,
            "input" to 1004,
            "audio" to 1005,
            "camera" to 1006,
            "wifi" to 1010,
            "media" to 1013,
            "keystore" to 1017,
            "drm" to 1019,
            "gps" to 1021,
            "nfc" to 1027,
            "logd" to 1036,
            "mediaex" to 1040,
            "audioserver" to 1041,
            "mediacodec" to 1046,
            "cameraserver" to 1047,
            "webview_zygote" to 1053,
            "tombstoned" to 1058,
            "statsd" to 1066,
            "incidentd" to 1067,
            "secure_element" to 1068,
            "lmkd" to 1069,
            "gpu_service" to 1072,
            "network_stack" to 1073,
            "credstore" to 1076,
            "shell" to 2000,
            "nobody" to 9999
        )

        internal fun isKernelThread(name: String): Boolean {
            return name.length >= 2 && name.startsWith("[") && name.endsWith("]")
        }

        internal fun parseUidToken(uidToken: String): Int {
            uidToken.toIntOrNull()?.let { return it }

            val appMatcher = APP_UID_PATTERN.matcher(uidToken)
            if (appMatcher.matches()) {
                val userId = appMatcher.group(1)?.toIntOrNull()
                val appId = appMatcher.group(2)?.toIntOrNull()
                if (userId != null && appId != null) {
                    return userId * PER_USER_RANGE + FIRST_APP_USER_ID + appId
                }
            }

            val isoMatcher = ISOLATED_UID_PATTERN.matcher(uidToken)
            if (isoMatcher.matches()) {
                val userId = isoMatcher.group(1)?.toIntOrNull()
                val isoId = isoMatcher.group(2)?.toIntOrNull()
                if (userId != null && isoId != null) {
                    return userId * PER_USER_RANGE + FIRST_ISOLATED_UID + isoId
                }
            }

            return NAMED_UIDS[uidToken] ?: -1
        }

        internal fun buildMetaText(ctx: Context, entry: ProcessEntry): String {
            val sb = StringBuilder(40)
            sb.append(ctx.getString(R.string.pre_pid, entry.pid))
            if (entry.uid >= 0) {
                sb.append(" · ").append(ctx.getString(R.string.pre_uid, entry.uid))
            }
            if (entry.memory >= 0) {
                sb.append(" · ")
                    .append(ctx.getString(R.string.pre_rss_memory, entry.memory.toFloat() / 1024f))
            }
            return sb.toString()
        }

        /**
         * Имя пакета из имени процесса: для процесса вида "com.example.app:remote"
         * возвращается часть до первого двоеточия, иначе имя как есть.
         */
        internal fun resolvePkgName(processName: String): String {
            val quoteIndex = processName.indexOf(":")
            return if (quoteIndex < 0) processName else processName.substring(0, quoteIndex)
        }

        internal fun matchesQuery(entry: ProcessEntry, query: String): Boolean {
            if (query.isEmpty()) return true
            val locale = Locale.getDefault()
            val qLower = query.lowercase(locale)
            return entry.pid.toString().contains(query) ||
                (entry.uid >= 0 && entry.uid.toString().contains(query)) ||
                (entry.processName != null && entry.processName!!.lowercase(locale).contains(qLower))
        }
    }
}

class ProcessPageFragment : RecyclerListFragment() {
    internal var tabIndex: Int = ProcessFragment.TAB_THIRD_PARTY
        private set

    private var adapter: ProcessAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tabIndex = arguments?.getInt(ARG_TAB_INDEX, ProcessFragment.TAB_THIRD_PARTY)
            ?: ProcessFragment.TAB_THIRD_PARTY
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setEmptyText(getString(R.string.empty))

        val listAdapter = ProcessAdapter(requireContext()).apply {
            setOnKillClickListener { entry ->
                (parentFragment as? ProcessFragment)?.onStopRequested(tabIndex, entry)
            }
        }
        adapter = listAdapter
        setAdapter(listAdapter)

        val host = parentFragment as? ProcessFragment ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                host.snapshotFlow.collect { snapshot ->
                    when (snapshot) {
                        is ProcessFragment.ProcessSnapshot.Loading -> {
                            setListShown(false, animate = true)
                        }
                        is ProcessFragment.ProcessSnapshot.Error -> {
                            setEmptyText(
                                getString(
                                    if (snapshot.useShizuku) R.string.restore_shizuku_unavailable
                                    else R.string.failed_to_gain_root
                                )
                            )
                            adapter?.setData(emptyList(), "")
                            setListShown(true, isResumed)
                        }
                        is ProcessFragment.ProcessSnapshot.Loaded -> {
                            setEmptyText(getString(R.string.empty))
                            val slice = when (tabIndex) {
                                ProcessFragment.TAB_SYSTEM -> snapshot.system
                                ProcessFragment.TAB_NATIVE -> snapshot.native
                                else -> snapshot.thirdParty
                            }
                            val query = host.activeFilterFor(tabIndex)
                            adapter?.setData(slice, query)
                            setListShown(true, isResumed)
                        }
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        adapter = null
        super.onDestroyView()
    }

    internal fun applyFilter(query: String) {
        adapter?.filter?.filter(query)
    }

    private class VHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val processName: TextView = itemView.findViewById(R.id.processName)
        val meta: TextView = itemView.findViewById(R.id.meta)
        val icon: ImageView = itemView.findViewById(R.id.icon)
        val stop: View = itemView.findViewById(R.id.stop)
    }

    private class ProcessAdapter(private val context: Context) :
        RecyclerView.Adapter<VHolder>(), Filterable {
        private val mLock = Any()
        private val iconLoader = ApkIconLoader.instance
        private var data: List<ProcessEntry> = emptyList()
        private var originalData: List<ProcessEntry> = emptyList()
        private var mFilter: ProcessFilter? = null
        private var onKillClickListener: ((ProcessEntry) -> Unit)? = null

        fun setOnKillClickListener(listener: (ProcessEntry) -> Unit) {
            onKillClickListener = listener
        }

        fun setData(list: List<ProcessEntry>, filterQuery: String) {
            val filtered = if (filterQuery.isEmpty()) {
                list
            } else {
                list.filter { ProcessFragment.matchesQuery(it, filterQuery) }
            }
            synchronized(mLock) {
                originalData = list
                data = filtered
            }
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VHolder {
            return VHolder(
                LayoutInflater.from(context).inflate(R.layout.item_process_list, parent, false)
            )
        }

        override fun onBindViewHolder(holder: VHolder, position: Int) {
            val entry = data[position]
            val pkg = entry.pkgName ?: entry.processName?.let(ProcessFragment::resolvePkgName)
            iconLoader.load(context, pkg, holder.icon)
            holder.processName.text = entry.processName
            holder.meta.text = entry.metaText ?: ProcessFragment.buildMetaText(context, entry)

            holder.stop.setOnClickListener {
                onKillClickListener?.invoke(entry)
            }
        }

        override fun getItemCount(): Int = data.size

        override fun getFilter(): Filter {
            if (mFilter == null) mFilter = ProcessFilter()
            return mFilter!!
        }

        private class FilterPayload(
            val oldList: List<ProcessEntry>,
            val newList: List<ProcessEntry>,
            val diff: DiffUtil.DiffResult
        )

        private inner class ProcessFilter : Filter() {
            override fun publishResults(constraint: CharSequence?, results: FilterResults) {
                @Suppress("UNCHECKED_CAST")
                val payload = results.values as? FilterPayload ?: return
                val canDispatchDiff: Boolean
                synchronized(mLock) {
                    canDispatchDiff = data === payload.oldList
                    data = payload.newList
                }
                if (canDispatchDiff) {
                    payload.diff.dispatchUpdatesTo(this@ProcessAdapter)
                } else {
                    notifyDataSetChanged()
                }
            }

            // ВАЖНО: performFiltering вызывается фреймворком Filter на фоновом потоке,
            // publishResults — на главном. Поэтому data/originalData защищены mLock:
            // setData() с главного потока может пересечься с фильтрацией.
            override fun performFiltering(constraint: CharSequence?): FilterResults {
                val results = FilterResults()
                val oldSnapshot: List<ProcessEntry>
                val baseList: List<ProcessEntry>
                synchronized(mLock) {
                    oldSnapshot = data
                    baseList = originalData
                }
                val newValues: List<ProcessEntry> = if (TextUtils.isEmpty(constraint)) {
                    baseList
                } else {
                    val q = constraint.toString()
                    baseList.filter { ProcessFragment.matchesQuery(it, q) }
                }
                val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                    override fun getOldListSize(): Int = oldSnapshot.size
                    override fun getNewListSize(): Int = newValues.size
                    override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                        val oldItem = oldSnapshot[oldItemPosition]
                        val newItem = newValues[newItemPosition]
                        return oldItem.pid == newItem.pid && oldItem.processName == newItem.processName
                    }

                    override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                        val oldItem = oldSnapshot[oldItemPosition]
                        val newItem = newValues[newItemPosition]
                        return oldItem.uid == newItem.uid && oldItem.memory == newItem.memory
                    }
                })
                results.values = FilterPayload(oldSnapshot, newValues, diff)
                results.count = newValues.size
                return results
            }
        }
    }

    companion object {
        private const val ARG_TAB_INDEX = "tab_index"

        fun newInstance(tabIndex: Int): ProcessPageFragment {
            return ProcessPageFragment().apply {
                arguments = Bundle().apply {
                    putInt(ARG_TAB_INDEX, tabIndex)
                }
            }
        }
    }
}
