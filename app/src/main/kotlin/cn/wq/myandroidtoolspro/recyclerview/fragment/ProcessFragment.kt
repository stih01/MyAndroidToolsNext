package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.Filter
import android.widget.Filterable
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.ApkIconLoader
import cn.wq.myandroidtoolspro.helper.ShizukuUtil
import cn.wq.myandroidtoolspro.helper.Utils
import cn.wq.myandroidtoolspro.model.ProcessEntry
import cn.wq.myandroidtoolspro.recyclerview.toolbar.SearchWithToolbarRecyclerFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.util.Locale
import java.util.regex.Pattern

class ProcessFragment : SearchWithToolbarRecyclerFragment() {
    private var adapter: ProcessAdapter? = null
    private var sharedPreferences: SharedPreferences? = null
    private var loadProcessesJob: Job? = null

    /** Флаг «использовать root по умолчанию»; синхронизирован с SharedPreferences. */
    private var isUseRoot = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        adapter = ProcessAdapter(requireContext()).apply {
            setOnKillClickListener { entry ->
                killProcess(entry)
            }
        }
        setAdapter(adapter)

        initActionbar(0, getString(R.string.process))

        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        isUseRoot = sharedPreferences!!.getBoolean(PROCESS_KEY, true)

        startLoadProcesses()
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateMenu(menu, inflater)
        setSearchHint(getString(R.string.hint_process_search))

        val menuItem = menu.add(0, R.id.process_root_default, 1, R.string.process_root_default)
        menuItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menuItem.isCheckable = true
        menuItem.isChecked = isUseRoot

        val refreshItem = menu.add(0, R.id.process_refresh, 2, R.string.refresh)
        refreshItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        refreshItem.setIcon(R.drawable.ic_refresh_white)
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        val itemId = item.itemId
        if (itemId == R.id.process_refresh) {
            scrollToPosition(0)
            startLoadProcesses()
            return true
        } else if (itemId == R.id.process_root_default) {
            // Не полагаемся на то, переключил ли фреймворк isChecked до вызова
            // обработчика: новое значение считаем от текущей настройки, а не
            // инвертируя item.isChecked.
            val newValue = !isUseRoot
            isUseRoot = newValue
            sharedPreferences!!.edit { putBoolean(PROCESS_KEY, newValue) }
            item.isChecked = newValue
            startLoadProcesses()
            return true
        }
        return super.onMenuItemSelected(item)
    }

    private fun startLoadProcesses() {
        // Гонка: быстрые нажатия «обновить» / переключение канала / повторный kill
        // порождают параллельные загрузки `ps`, и устаревшая загрузка, завершившаяся
        // позже, могла перезаписать свежий список. Отменяем предыдущую задачу.
        loadProcessesJob?.cancel()
        loadProcessesJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                setListShown(false, animate = true)
                val list = withContext(Dispatchers.IO) {
                    loadAllProcessUpper21()
                }
                // Подпись пустого списка задаётся по исходу КАЖДОЙ загрузки: если не починить
                // её здесь, то после ошибки доступа («failed_to_gain_root») следующая
                // успешная загрузка с пустым списком покажет устаревший текст ошибки.
                if (list == null) {
                    setEmptyText(getString(R.string.failed_to_gain_root))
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
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    when {
                        // PID за это время мог быть переиспользован ядром: убеждаемся,
                        // что за ним по-прежнему стоит тот же самый процесс.
                        !isSameProcess(entry) -> KillOutcome.ALREADY_GONE
                        !hasKillPrivileges() -> KillOutcome.NO_PRIVILEGES
                        killWithEscalation(entry) -> KillOutcome.SUCCESS
                        else -> KillOutcome.FAILED
                    }
                }
                when (outcome) {
                    KillOutcome.SUCCESS, KillOutcome.ALREADY_GONE -> startLoadProcesses()
                    KillOutcome.NO_PRIVILEGES -> Toast.makeText(
                        requireContext(),
                        R.string.failed_to_gain_root,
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

    private fun loadAllProcessUpper21(): MutableList<ProcessEntry?>? {
        val result: MutableList<ProcessEntry?> = ArrayList()
        val stdout = runPs()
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
            entry.processName = matcher.group(4)
            entry.icon = loadAppIcon(resolvePkgName(entry.processName!!))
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
                entry.processName = matcher.group(3)
                entry.uid = -100
                entry.memory = -100
                entry.icon = loadAppIcon(resolvePkgName(entry.processName!!))
                result.add(entry)
            }
        }

        if (result.isEmpty()) {
            val path = requireContext().externalCacheDir!!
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

    /**
     * Имя пакета из имени процесса: для процесса вида "com.example.app:remote"
     * возвращается часть до первого двоеточия, иначе имя как есть.
     */
    private fun resolvePkgName(processName: String): String {
        val quoteIndex = processName.indexOf(":")
        return if (quoteIndex < 0) processName else processName.substring(0, quoteIndex)
    }

    /**
     * Иконка приложения по имени пакета; если пакет не установлен
     * (системные процессы, shadow-uid и т.п.) — стандартная заглушка.
     * Берётся из общего ApkIconLoader: кэш на всё приложение (1000+ процессов
     * при каждом refresh больше не перечитывает иконки у PackageManager),
     * неустановленный пакет вернёт null — отдаём заглушку, как раньше.
     */
    private fun loadAppIcon(pkgName: String): Drawable? {
        return ApkIconLoader.instance.getDrawable(requireContext(), pkgName)
            ?: ContextCompat.getDrawable(requireContext(), android.R.drawable.sym_def_app_icon)
    }

    /** Исход остановки процесса: успех / процесса уже нет / нет привилегий / команда не прошла. */
    private enum class KillOutcome { SUCCESS, ALREADY_GONE, NO_PRIVILEGES, FAILED }

    /**
     * Выполняет `ps` выбранным каналом (Shizuku → root → обычный shell).
     * null — канал недоступен (права не получены / поток оборван).
     */
    private fun runPs(): MutableList<String?>? {
        return if (Utils.isPmByShizuku(requireContext()) && Shizuku.pingBinder()) {
            ShizukuUtil.runShizukuCommandForAllResult("ps")
        } else if (isUseRoot) {
            Utils.runRootCommandForResult("ps")
        } else {
            Utils.runCommandWithoutRootForResult("ps")
        }
    }

    /**
     * Проверяет по свежему `ps`, что за PID всё ещё стоит тот же процесс,
     * который был показан в списке. Ядро может переиспользовать освободившийся
     * PID для другого процесса — «убивать» вслепую в таком случае нельзя.
     */
    private fun isSameProcess(entry: ProcessEntry): Boolean {
        val wantedName = entry.processName ?: return false
        val stdout = runPs() ?: return false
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

    /** Есть ли привилегии для остановки процессов (для канала «без root» они не нужны). */
    private fun hasKillPrivileges(): Boolean {
        return if (Utils.isPmByShizuku(requireContext())) {
            Shizuku.pingBinder() && runCatching {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
        } else if (isUseRoot) {
            Utils.isRootGrantedOrInit()
        } else {
            true
        }
    }

    /**
     * Сначала SIGTERM (штатное завершение); если через 100 мс процесс всё ещё жив —
     * добиваем SIGKILL, т.к. часть процессов игнорирует TERM.
     */
    private fun killWithEscalation(entry: ProcessEntry): Boolean {
        if (!runKillSignal(entry.pid, null)) return false
        Thread.sleep(100)
        if (!isSameProcess(entry)) return true
        return runKillSignal(entry.pid, 9)
    }

    /** Отправляет сигнал процессу выбранным каналом; signal == null — SIGTERM. */
    private fun runKillSignal(pid: Int, signal: Int?): Boolean {
        val cmd = if (signal == null) "kill $pid" else "kill -$signal $pid"
        return if (Utils.isPmByShizuku(requireContext()) && Shizuku.pingBinder()) {
            ShizukuUtil.newShizukuProcess(cmd).waitFor() == 0
        } else if (isUseRoot) {
            Utils.runRootCommand(cmd)
        } else {
            Utils.runCommandWithoutRoot(cmd)
        }
    }


    private class VHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val processName: TextView = itemView.findViewById(R.id.processName)
        val pid: TextView = itemView.findViewById(R.id.pid)
        val uid: TextView = itemView.findViewById(R.id.uid)
        val memory: TextView = itemView.findViewById(R.id.memory)
        val icon: ImageView = itemView.findViewById(R.id.icon)
        val stop: Button = itemView.findViewById(R.id.stop)
    }

    private inner class ProcessAdapter(private val context: Context) :
        RecyclerView.Adapter<VHolder?>(), Filterable {
        private val mLock = Any()
        private var data: MutableList<ProcessEntry> = ArrayList()
        private var originalData: MutableList<ProcessEntry>? = null
        private var mFilter: ProcessFilter? = null
        private var onKillClickListener: ((ProcessEntry) -> Unit)? = null

        fun setOnKillClickListener(listener: (ProcessEntry) -> Unit) {
            onKillClickListener = listener
        }

        fun setData(list: MutableList<ProcessEntry?>?) {
            this.data.clear()
            if (list != null) this.data.addAll(list.filterNotNull())
            synchronized(mLock) {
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
            holder.pid.text = context.getString(R.string.pre_pid, entry.pid)
            if (entry.uid < 0) holder.uid.visibility = View.GONE
            else {
                holder.uid.visibility = View.VISIBLE
                holder.uid.text = context.getString(R.string.pre_uid, entry.uid)
            }

            holder.icon.setImageDrawable(entry.icon)
            holder.processName.text = entry.processName

            if (entry.memory < 0) holder.memory.visibility = View.GONE
            else {
                holder.memory.text = context.getString(
                    R.string.pre_rss_memory,
                    entry.memory.toFloat() / 1024
                )
                holder.memory.visibility = View.VISIBLE
            }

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

        private inner class ProcessFilter : Filter() {
            override fun publishResults(constraint: CharSequence?, results: FilterResults) {
                val oldSize = data.size
                data = results.values as MutableList<ProcessEntry>
                // Точечные уведомления вместо полного сброса: поиск срабатывает на
                // каждый введённый символ, а списки процессов длинные. Ветка
                // «все процессы скрыты» закрывается одним удалением getItemCount.
                if (oldSize > 0) {
                    notifyItemRangeRemoved(0, oldSize)
                }
                if (data.isNotEmpty()) {
                    notifyItemRangeInserted(0, data.size)
                }
            }

            // ВАЖНО: performFiltering вызывается фреймворком Filter на фоновом потоке,
            // publishResults — на главном. Поэтому data/originalData защищены mLock:
            // setData() с главного потока может пересечься с фильтрацией.
            override fun performFiltering(constraint: CharSequence?): FilterResults {
                val results = FilterResults()
                synchronized(mLock) {
                    if (originalData == null) originalData = ArrayList(data)
                }
                val list: MutableList<ProcessEntry>?
                synchronized(mLock) {
                    list = ArrayList(originalData)
                }
                if (TextUtils.isEmpty(constraint)) {
                    results.values = list
                    results.count = list!!.size
                } else {
                    val newValues: MutableList<ProcessEntry> = ArrayList()
                    val q = constraint.toString()
                    // q.lowercase и Locale вынесены из цикла: раньше пересчитывались
                    // на каждый процесс при каждом нажатом символе поиска.
                    val qLower = q.lowercase(Locale.getDefault())
                    val locale = Locale.getDefault()
                    for (entry in list!!) {
                        if (entry.pid.toString().contains(q) || entry.uid.toString().contains(q)
                            || (entry.processName != null && entry.processName!!.lowercase(locale)
                                .contains(qLower))
                        ) {
                            newValues.add(entry)
                        }
                    }
                    results.values = newValues
                    results.count = newValues.size
                }
                return results
            }
        }
    }

    companion object {
        private const val TAG = "ProcessFragment"

        // Ключ намеренно содержит опечатку («proceess», с двумя e) — так он уже
        // сохранён в SharedPreferences у пользователей. «Исправлять» ключ нельзя
        // без миграции, иначе настройка «root по умолчанию» будет потеряна.
        private const val PROCESS_KEY = "proceess_root_default"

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
        private val PS_MAIN_PATTERN: Pattern = Pattern.compile(
            "u\\d+_a(\\d+) +(\\d+) +(?:-?\\d+ +)?\\d+ +\\d+ +(\\d+) +[\\w:./]+ +\\w+ +\\w +([\\w:./]+)"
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
        private val PS_BUSYBOX_PATTERN: Pattern = Pattern.compile(
            " ?(\\d+) +(\\d+) +\\d+:\\d+ +\\{[\\w:./]+\\} +([\\w:./]+) ?"
        )
    }
}
