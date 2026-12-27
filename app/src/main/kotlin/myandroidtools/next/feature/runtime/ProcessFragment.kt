package myandroidtools.next.feature.runtime

import android.content.Context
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
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R
import myandroidtools.next.core.system.ApkIconLoader
import myandroidtools.next.core.privileges.ShizukuUtil
import myandroidtools.next.core.model.ProcessEntry
import myandroidtools.next.core.ui.base.SearchWithToolbarRecyclerFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.util.Locale
import java.util.regex.Pattern
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.ui.base.BaseActivity

class ProcessFragment : SearchWithToolbarRecyclerFragment() {
    private var adapter: ProcessAdapter? = null
    private var loadProcessesJob: Job? = null
    private var loadedChannel: Int? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        adapter = ProcessAdapter(requireContext()).apply {
            setOnKillClickListener { entry ->
                killProcess(entry)
            }
        }
        setAdapter(adapter)

        initActionbar(0, getString(R.string.process))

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

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateMenu(menu, inflater)
        setSearchHint(getString(R.string.hint_process_search))

        val refreshItem = menu.add(0, R.id.process_refresh, 1, R.string.refresh)
        refreshItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        refreshItem.setIcon(R.drawable.ic_refresh_white)
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.process_refresh) {
            scrollToPosition(0)
            startLoadProcesses()
            return true
        }
        return super.onMenuItemSelected(item)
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
                setListShown(false, animate = true)
                val list = withContext(Dispatchers.IO) {
                    loadAllProcessUpper21(useShizuku)
                }
                loadedChannel = taskChannel
                // Подпись пустого списка задаётся по исходу КАЖДОЙ загрузки: если не починить
                // её здесь, то после ошибки доступа («failed_to_gain_root») следующая
                // успешная загрузка с пустым списком покажет устаревший текст ошибки.
                if (list == null) {
                    setEmptyText(
                        getString(
                            if (useShizuku) R.string.restore_shizuku_unavailable
                            else R.string.failed_to_gain_root
                        )
                    )
                } else {
                    setEmptyText(getString(R.string.empty))
                }
                adapter?.setData(list)
                setListShown(true, isResumed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Load processes failed", e)
                setListShown(shown = true, animate = true)
            }
        }
    }

    private fun killProcess(entry: ProcessEntry) {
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
                    KillOutcome.NO_PRIVILEGES -> Toast.makeText(
                        requireContext(),
                        if (useShizuku) R.string.restore_shizuku_unavailable
                        else R.string.failed_to_gain_root,
                        Toast.LENGTH_SHORT
                    ).show()
                    KillOutcome.NEED_ROOT -> Toast.makeText(
                        requireContext(),
                        R.string.process_stop_requires_root,
                        Toast.LENGTH_SHORT
                    ).show()
                    KillOutcome.FAILED -> Toast.makeText(
                        requireContext(),
                        R.string.failed_to_stop_process,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Kill process failed", e)
            }
        }
    }

    private fun loadAllProcessUpper21(useShizuku: Boolean): MutableList<ProcessEntry?>? {
        val ctx = context?.applicationContext ?: return null
        val result: MutableList<ProcessEntry?> = ArrayList()
        val stdout = runPs(useShizuku)
        // Нет доступа ни через Shizuku, ни через root: вернём null как сигнал
        // вызывающей стороне показать подпись о недоступности.
        if (stdout == null) return null
        if (stdout.isEmpty()) return result

        val FIRST_APP_USER_ID = 10000
        // Формат вывода `ps` и карта групп регекспа — см. PS_MAIN_PATTERN
        // в companion object (minSdk 30 > API 17, ветка JELLY_BEAN_MR1 не нужна).
        for (line in stdout) {
            val matcher = PS_MAIN_PATTERN.matcher(line)
            if (!matcher.matches()) continue
            val sUid = matcher.group(1)?.toIntOrNull() ?: continue
            val sPid = matcher.group(2)?.toIntOrNull() ?: continue
            val sMemory = matcher.group(3)?.toIntOrNull() ?: continue
            val entry = ProcessEntry()
            entry.uid = sUid + FIRST_APP_USER_ID
            entry.pid = sPid
            entry.memory = sMemory
            val name = matcher.group(4)
            entry.processName = name
            entry.pkgName = if (name != null) resolvePkgName(name) else null
            entry.metaText = buildMetaText(ctx, entry)
            result.add(entry)
        }

        if (result.isEmpty()) {
            // Fallback-формат busybox, карта групп — см. PS_BUSYBOX_PATTERN
            // в companion object.
            for (line in stdout) {
                val matcher = PS_BUSYBOX_PATTERN.matcher(line)
                if (!matcher.matches()) continue
                val userid = matcher.group(2)?.toIntOrNull() ?: continue
                if (userid <= 0) continue
                val pid = matcher.group(1)?.toIntOrNull() ?: continue
                val entry = ProcessEntry()
                entry.pid = pid
                val name = matcher.group(3)
                entry.processName = name
                entry.uid = -100
                entry.memory = -100
                entry.pkgName = if (name != null) resolvePkgName(name) else null
                entry.metaText = buildMetaText(ctx, entry)
                result.add(entry)
            }
        }

        if (result.isEmpty()) {
            val path = ctx.externalCacheDir!!
                .toString() + File.separator + "process_result"
            try {
                FileWriter(path).use { writer ->
                    for (line in stdout) {
                        writer.write(line)
                        writer.write("\r\n")
                    }
                    writer.flush()
                    Log.e(TAG, "process result parse empty,saved at $path")
                }
            } catch (_: IOException) {
            }
        }
        return result
    }

    private fun buildMetaText(ctx: Context, entry: ProcessEntry): String {
        val sb = StringBuilder(40)
        sb.append(ctx.getString(R.string.pre_pid, entry.pid))
        if (entry.uid >= 0) {
            sb.append(" · ").append(ctx.getString(R.string.pre_uid, entry.uid))
        }
        if (entry.memory >= 0) {
            sb.append(" · ").append(ctx.getString(R.string.pre_rss_memory, entry.memory.toFloat() / 1024f))
        }
        return sb.toString()
    }

    /** Исход остановки процесса: успех / процесса уже нет / нет привилегий / нужен root / ошибка. */
    private enum class KillOutcome { SUCCESS, ALREADY_GONE, NO_PRIVILEGES, NEED_ROOT, FAILED }

    /**
     * Выполняет `ps` выбранным каналом без несанкционированного fallback в root.
     * null — канал недоступен (права не получены / поток оборван).
     */
    private fun runPs(useShizuku: Boolean): MutableList<String?>? {
        return if (useShizuku) {
            if (!ShizukuUtil.isAuthorisedSync()) null
            else ShizukuUtil.runShizukuCommandForAllResult("ps")
        } else {
            RootUtil.runRootCommandForResult("ps")
        }
    }

    /**
     * Проверяет по свежему `ps`, что за PID всё ещё стоит тот же процесс,
     * который был показан в списке. Ядро может переиспользовать освободившийся
     * PID для другого процесса — «убивать» вслепую в таком случае нельзя.
     */
    private fun isSameProcess(entry: ProcessEntry, useShizuku: Boolean): Boolean {
        val wantedName = entry.processName ?: return false
        val stdout = runPs(useShizuku) ?: return false
        for (line in stdout) {
            val main = PS_MAIN_PATTERN.matcher(line)
            if (main.matches() &&
                main.group(2)?.toIntOrNull() == entry.pid &&
                main.group(4) == wantedName
            ) {
                return true
            }
            val fallback = PS_BUSYBOX_PATTERN.matcher(line)
            if (fallback.matches() &&
                fallback.group(1)?.toIntOrNull() == entry.pid &&
                fallback.group(3) == wantedName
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
        val userId = Process.myUid() / 100_000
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


    private class VHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val processName: TextView = itemView.findViewById(R.id.processName)
        val meta: TextView = itemView.findViewById(R.id.meta)
        val icon: ImageView = itemView.findViewById(R.id.icon)
        val stop: View = itemView.findViewById(R.id.stop)
    }

    private inner class ProcessAdapter(private val context: Context) :
        RecyclerView.Adapter<VHolder?>(), Filterable {
        private val mLock = Any()
        private val iconLoader = ApkIconLoader.instance
        private var data: List<ProcessEntry> = emptyList()
        private var originalData: List<ProcessEntry>? = null
        private var mFilter: ProcessFilter? = null
        private var onKillClickListener: ((ProcessEntry) -> Unit)? = null

        fun setOnKillClickListener(listener: (ProcessEntry) -> Unit) {
            onKillClickListener = listener
        }

        fun setData(list: MutableList<ProcessEntry?>?) {
            val nextData = if (list != null) list.filterNotNull() else emptyList()
            synchronized(mLock) {
                data = nextData
                originalData = null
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
            val pkg = entry.pkgName ?: entry.processName?.let(::resolvePkgName)
            iconLoader.load(context, pkg, holder.icon)
            holder.processName.text = entry.processName
            holder.meta.text = entry.metaText ?: buildMetaText(context, entry)

            holder.stop.setOnClickListener { _: View? ->
                onKillClickListener?.invoke(entry)
            }
        }

        override fun getItemCount(): Int {
            return data.size
        }

        override fun getFilter(): Filter {
            if (mFilter == null) mFilter = ProcessFilter()
            return mFilter!!
        }

        private inner class FilterPayload(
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
                    if (originalData == null) originalData = data
                    oldSnapshot = data
                    baseList = originalData!!
                }
                val newValues: List<ProcessEntry> = if (TextUtils.isEmpty(constraint)) {
                    baseList
                } else {
                    val filtered = ArrayList<ProcessEntry>()
                    val q = constraint.toString()
                    val locale = Locale.getDefault()
                    val qLower = q.lowercase(locale)
                    for (entry in baseList) {
                        if (entry.pid.toString().contains(q) || entry.uid.toString().contains(q)
                            || (entry.processName != null && entry.processName!!.lowercase(locale)
                                .contains(qLower))
                        ) {
                            filtered.add(entry)
                        }
                    }
                    filtered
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
        private const val TAG = "ProcessFragment"

        /**
         * Основной формат вывода `ps` (MIUI): USER PID PPID VSIZE RSS WCHAN PC STAT NAME
         *   u0_a53    706   247   876068 10592 __skb_recv 00000000 S com.mipay.wallet
         *
         * И вариация той же оболочки с лишней колонкой ADJ — её поглощает
         * необязательная группа `(?:-?\d+ +)?` (без неё такие строки не совпадут):
         *   u0_a92    1909  200   796   1937456 141844 SyS_epoll_ 7f9a1da9b4 S com.touchtype.swiftkey
         *  (USER     PID   ADJ   PPID    VSIZE    RSS   WCHAN         PC             S  NAME)
         *
         * Группы:
         *   group(1) — число после "u<user>_a": uid процесса (к нему добавляется
         *              FIRST_APP_USER_ID = 10000);
         *   group(2) — PID;
         *   group(3) — RSS (в КБ; в UI делится на 1024 для вывода в МБ);
         *   group(4) — имя процесса (часто вида "pkg:process").
         *
         * ВАЖНО: формат жёстко привязан к MIUI-`ps`. Другие оболочки (toybox и т.п.)
         * печатают иные колонки (доп. TTY/TIME) — такие строки просто не совпадут,
         * список останется пустым, а дамп вывода сохранится в process_result.
         * Менять шаблон можно только вместе с образцом вывода с реального устройства.
         */
        internal val PS_MAIN_PATTERN: Pattern = Pattern.compile(
            "u\\d+_a(\\d+) +(\\d+) +(?:-?\\d+ +)?\\d+ +\\d+ +(\\d+) +\\S+ +\\S+ +\\S+ +([\\w:./-]+)"
        )

        /**
         * Fallback-формат (busybox):
         *   1688 1000       0:00 {otion.superuser} com.genymotion.superuser
         *    PID  UID  TIME      {имя потока}        имя процесса
         *
         * group(1) — PID; group(2) — настоящий UID (в отличие от суффикса u0_a*,
         * который используется в основном формате); group(3) — имя процесса.
         * Для строк этого формата uid/memory выставляются в -100 и скрываются в UI.
         */
        internal val PS_BUSYBOX_PATTERN: Pattern = Pattern.compile(
            " ?(\\d+) +(\\d+) +\\d+:\\d+ +\\{[\\w:./-]+\\} +([\\w:./-]+) ?"
        )

        /**
         * Имя пакета из имени процесса: для процесса вида "com.example.app:remote"
         * возвращается часть до первого двоеточия, иначе имя как есть.
         */
        internal fun resolvePkgName(processName: String): String {
            val quoteIndex = processName.indexOf(":")
            return if (quoteIndex < 0) processName else processName.substring(0, quoteIndex)
        }
    }
}
