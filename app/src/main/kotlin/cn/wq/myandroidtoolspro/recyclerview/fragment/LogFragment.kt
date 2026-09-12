package cn.wq.myandroidtoolspro.recyclerview.fragment

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.os.Bundle
import android.os.Environment
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Filter
import android.widget.Filter.FilterListener
import android.widget.Filterable
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import cn.wq.myandroidtoolspro.R
import cn.wq.myandroidtoolspro.helper.launchStoragePermissionRequest
import cn.wq.myandroidtoolspro.helper.registerStoragePermissionLauncher
import cn.wq.myandroidtoolspro.recyclerview.toolbar.SearchWithToolbarRecyclerFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.LinkedList
import java.util.Locale
import java.util.regex.Pattern

class LogFragment : SearchWithToolbarRecyclerFragment(), FilterListener {
    private val pattern: Pattern = Pattern.compile("(\\w)/([^(]+)\\(\\s*(\\d+)\\):")
    private var mAdapter: LogAdapter? = null
    private var mPause = false
    private var mFlagLastLineReceived = false
    private var mFlagListViewShowed = false
    private var mLastLine: String? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        mAdapter = LogAdapter(requireContext(), this)
        setAdapter(mAdapter)
        initActionbar(0, getString(R.string.logcat))
        startStreamingLogs()
    }

    private fun startStreamingLogs() {
        viewLifecycleOwner.lifecycleScope.launch {
            setListShown(shown = false, animate = true)
            try {
                mLastLine = withContext(Dispatchers.IO) { loadLastLine() }
                createLogcatFlow()
                    .flowOn(Dispatchers.IO)
                    .onEach { entry -> handleNewLogEntry(entry) }
                    .catch { throwable ->
                        Log.e(TAG, "Logcat streaming error", throwable)
                        Toast.makeText(
                            context,
                            R.string.failed_to_gain_root,
                            Toast.LENGTH_SHORT
                        ).show()
                        setListShown(shown = true, animate = true)
                    }
                    .collect { }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Logcat streaming error", e)
                Toast.makeText(
                    context,
                    R.string.failed_to_gain_root,
                    Toast.LENGTH_SHORT
                ).show()
                setListShown(shown = true, animate = true)
            }
        }
    }

    private fun loadLastLine(): String? {
        try {
            val process = Runtime.getRuntime().exec("su")
            try {
                DataOutputStream(process.outputStream).use { out ->
                    BufferedReader(
                        InputStreamReader(process.inputStream), 8192
                    ).use { reader ->
                        out.writeBytes("logcat -v time -d\n")
                        out.writeBytes("exit\n")
                        out.flush()
                        var last: String? = null
                        var line: String?
                        while ((reader.readLine().also { line = it }) != null) last = line
                        return last
                    }
                }
            } finally {
                process.destroy()
            }
        } catch (e: IOException) {
            Log.e(TAG, "loadLastLine error", e)
            return null
        }
    }

    private fun createLogcatFlow(): Flow<LogEntry> = callbackFlow {
        var process: Process? = null
        try {
            process = Runtime.getRuntime().exec("su")
            DataOutputStream(process.outputStream).use { out ->
                BufferedReader(
                    InputStreamReader(process.inputStream), 8192
                ).use { reader ->
                    out.writeBytes("logcat -v time\n")
                    out.flush()
                    var line: String?
                    while ((reader.readLine()
                            .also { line = it }) != null && isActive
                    ) {
                        if (line!!.length <= TIME_LENGTH || !Character.isDigit(line[0])) continue
                        val entry = LogEntry()
                        entry.time = line.substring(0, TIME_LENGTH - 1)
                        val matcher = pattern.matcher(line)
                        if (matcher.find(TIME_LENGTH)) {
                            entry.level = matcher.group(1)
                            entry.tag = matcher.group(2)
                            entry.pid = matcher.group(3)
                            entry.log = line.substring(matcher.end())
                        }
                        if (TextUtils.isEmpty(entry.pid)) continue
                        // Шум OEM-прошивки (Xiaomi MI-SF surfaceflinger, chatty)
                        // отсекаем до попадания в адаптер: каждая вставка в список
                        // вызывает перерисовку, surfaceflinger логирует её как
                        // MI-SF, журнал снова читает строку — получается бесконечная
                        // петля спама, из-за которой журнал невозможно читать.
                        val noiseTag = entry.tag
                        if (noiseTag != null && noiseTag in NOISE_TAGS) continue
                        if (entry.log != null && entry.log!!.contains("MiSurfaceFlingerImpl")) continue
                        entry.fullLine = line
                        trySend(entry)
                    }
                }
            }
        } catch (e: IOException) {
            if (isActive) close(e)
        } finally {
            process?.destroy()
        }
        awaitClose {
            process?.destroy()
        }
    }
        .flowOn(Dispatchers.IO)

    private fun handleNewLogEntry(entry: LogEntry) {
        if (mPause) {
            mAdapter!!.justAdd(entry)
            return
        }

        if (mLastLine == null) {
            mFlagLastLineReceived = true
        }

        if (entry.fullLine == mLastLine) mFlagLastLineReceived = true

        if (mFlagLastLineReceived) {
            if (!mFlagListViewShowed) {
                setListShown(shown = true, animate = true)
                mFlagListViewShowed = true
                // Один прыжок к свежим записям при первом показе; далее список
                // неподвижен — новые строки дописываются ниже, читаем скроллом.
                // Постоянный автоскролл убран: непрерывное микродвижение делает
                // текст размытым и генерирует лишние кадры (MI-SF спам).
                scrollToBottom()
            }
            mAdapter!!.add(entry)
        } else {
            mAdapter!!.justAdd(entry)
        }
    }

    private fun scrollToBottom() {
        recyclerListView!!.post { scrollToPosition(mAdapter!!.itemCount - 1) }
    }

    override fun onResume() {
        super.onResume()
        mPause = false
    }

    override fun onStop() {
        super.onStop()
        mPause = true
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateMenu(menu, inflater)
        inflater.inflate(R.menu.logcat, menu)
        setSearchHint(getString(R.string.hint_logcat_search))
    }

    override fun onFilterComplete(count: Int) {
        scrollToPosition(count - 1)
    }

    override fun onQueryTextSubmit(query: String?): Boolean {
        return super.onQueryTextSubmit(query)
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        val itemId = item.itemId
        if (itemId == R.id.clear) {
            mAdapter!!.clear()
            clearLogcatBuffer()
            return true
        } else if (itemId == R.id.save) {
            saveLogsToFile()
            return true
        } else {
            var level = -1
            when (itemId) {
                R.id.level_default -> level = 0
                R.id.level_debug -> level = 1
                R.id.level_info -> level = 2
                R.id.level_warn -> level = 3
                R.id.level_error -> level = 4
                R.id.level_assert -> level = 5
            }

            if (level >= 0) {
                mAdapter!!.setLevel(level)
                item.isChecked = true
                scrollToPosition(mAdapter!!.itemCount - 1)
                return true
            }
        }
        return super.onMenuItemSelected(item)
    }

    private val storagePermissionLauncher = registerStoragePermissionLauncher()

    private fun saveLogsToFile() {
        if (Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) {
            Toast.makeText(context, R.string.need_external_storage, Toast.LENGTH_LONG).show()
            return
        }

        // На Android 11+ запись во внешнее хранилище требует отдельного
        // разрешения (Scoped Storage). Запрашиваем его именно сейчас (JIT):
        // пользователь только что явно попросил сохранить логи.
        if (!Environment.isExternalStorageManager()) {
            launchStoragePermissionRequest(storagePermissionLauncher)
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val path = withContext(Dispatchers.IO) {
                    val format = SimpleDateFormat("yyyy-MM-dd-HH_mm_ss", Locale.getDefault())
                    val path = Environment.getExternalStorageDirectory()
                        .toString() + File.separator + "log_" + format.format(
                        Date()
                    ) + ".txt"
                    FileWriter(path).use { writer ->
                        val count = mAdapter!!.itemCount
                        for (i in 0..<count) {
                            val entry: LogEntry = mAdapter!!.getItem(i) as LogEntry
                            writer.write(entry.time + ": " + entry.level + "/" + entry.tag + "(" + entry.pid + "): " + entry.log + "\n")
                        }
                        writer.flush()
                    }
                    path
                }
                Toast.makeText(
                    context,
                    getString(R.string.format_save_path, path),
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(
                    TAG,
                    "Failed to save logs",
                    e
                )
            }
        }
    }

    private fun clearLogcatBuffer() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val process = Runtime.getRuntime().exec("su")
                    try {
                        DataOutputStream(process.outputStream).use { out ->
                            out.writeBytes("logcat -c\n")
                            out.writeBytes("exit\n")
                            out.flush()
                        }
                    } catch (e: IOException) {
                        Log.e(TAG, "clearLogcatBuffer error", e)
                    } finally {
                        process.destroy()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(
                    TAG,
                    "Failed to clear logcat",
                    e
                )
            }
        }
    }

    private class LogEntry {
        var time: String? = null
        var level: String? = null
        var tag: String? = null
        var pid: String? = null
        var log: String? = null
        var fullLine: String? = null
    }

    class MyDialogFragment : DialogFragment() {
        @SuppressLint("SetTextI18n")
        override fun onCreateView(
            inflater: LayoutInflater,
            container: ViewGroup?,
            savedInstanceState: Bundle?
        ): View? {
            if (dialog != null) dialog!!.setTitle(R.string.detail)
            val root = inflater.inflate(R.layout.dialog_logcat, container, false)
            val args = arguments ?: return root

            root.findViewById<TextView>(R.id.tag).text = args.getString("tag")
            val levelVal = args.getString("level")
            val levelTv = root.findViewById<TextView>(R.id.level)
            val index: Int? = LogLevelMap[levelVal]
            if (index != null) {
                levelTv.text = resources.getStringArray(R.array.log_level)[index]
                levelTv.setTextColor(getLogColorForLevel(requireContext(), levelVal!!))
            }
            root.findViewById<TextView>(R.id.pid).text = "PID:" + args.getString("pid")
            root.findViewById<TextView>(R.id.time).text = getString(
                R.string.pre_time,
                args.getString("time")
            )

            val pid = args.getString("pid")
            val am = requireContext().getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val processes = am.runningAppProcesses
            if (processes != null) {
                for (p in processes) {
                    if (p.pid.toString() == pid) {
                        root.findViewById<TextView>(R.id.application).text = p.processName
                        break
                    }
                }
            }
            root.findViewById<TextView>(R.id.log).text = args.getString("debug")
            root.findViewById<View>(R.id.button)
                .setOnClickListener { dismiss() }
            return root
        }
    }

    private class LogAdapter(private val context: Context, private val fragment: LogFragment) :
        RecyclerView.Adapter<VHolder?>(),
        Filterable {
        private val originalData: LinkedList<LogEntry> = LinkedList<LogEntry>()
        private val mLock = Any()
        private var list: LinkedList<LogEntry> = LinkedList<LogEntry>()
        private var mLevel = 0
        private var query: CharSequence? = null

        @SuppressLint("NotifyDataSetChanged")
        fun setLevel(level: Int) {
            if (level == mLevel) return
            mLevel = level
            list.clear()
            synchronized(mLock) {
                for (entry in originalData) {
                    if (checkLevel(entry) && checkSearch(entry, query)) list.add(entry)
                }
            }
            notifyDataSetChanged()
        }

        @SuppressLint("NotifyDataSetChanged")
        fun clear() {
            synchronized(mLock) {
                list.clear()
                originalData.clear()
            }
            notifyDataSetChanged()
        }

        // Точечное уведомление вместо notifyDataSetChanged(): журнал получает
        // десятки строк в секунду, и полная перерисовка списка на каждую из них
        // зря грузит UI (и провоцирует OEM-surfaceflinger на новые записи).
        fun add(entry: LogEntry) {
            // list находится на пределе MAX_LINES — после вставки голова будет
            // вытеснена, нужно уведомить и об удалении.
            var removedHead = false
            synchronized(mLock) { removedHead = list.size >= MAX_LINES }
            val inserted = justAdd(entry)
            if (!inserted) return
            if (removedHead) {
                notifyItemRemoved(0)
                notifyItemInserted(list.size - 1)
            } else {
                notifyItemInserted(list.size - 1)
            }
        }

        fun justAdd(entry: LogEntry): Boolean {
            synchronized(mLock) {
                originalData.add(entry)
                if (originalData.size > MAX_LINES) originalData.removeFirst()
                if (checkSearch(entry, query) && checkLevel(entry)) {
                    list.add(entry)
                    if (list.size > MAX_LINES) list.removeFirst()
                    return true
                }
                return false
            }
        }

        fun getItem(position: Int): Any {
            return list[position]
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VHolder {
            return fragment.VHolder(
                LayoutInflater.from(context).inflate(R.layout.item_logcat_list, parent, false)
            )
        }

        override fun onBindViewHolder(holder: VHolder, position: Int) {
            val entry = list[position]
            holder.tag.text = entry.tag
            holder.pid.text = entry.pid
            holder.time.text = entry.time
            holder.level.text = entry.level
            holder.log.text = entry.log
            holder.level.setBackgroundColor(
                getLogColorForLevel(
                    context,
                    entry.level!!
                )
            )
            if (entry.tag != null) holder.tag.setTextColor(entry.tag.hashCode() or -0xddddde)
        }

        override fun getItemCount(): Int {
            return list.size
        }

        fun checkSearch(entry: LogEntry, constraint: CharSequence?): Boolean {
            if (TextUtils.isEmpty(constraint)) return true
            val q = constraint.toString().lowercase(Locale.getDefault())
            return (entry.pid != null && entry.pid!!.contains(q)) || (entry.log != null && entry.log!!.lowercase(
                Locale.getDefault()
            ).contains(q))
                    || (entry.tag != null && entry.tag!!.lowercase(Locale.getDefault()).contains(q))
        }

        fun checkLevel(entry: LogEntry): Boolean {
            if (mLevel == 0) return true
            val level: Int? = LogLevelMap[entry.level]
            return level != null && level >= mLevel
        }

        override fun getFilter(): Filter {
            return object : Filter() {
                // Типизированный результат performFiltering(): publishResults()
                // выполняется на main-потоке строго после завершения
                // performFiltering() в worker-потоке (контракт Filter),
                // поэтому поле можно читать без дополнительной синхронизации.
                // Позволяет обойтись без unchecked-каста result.values.
                private var lastFiltered: LinkedList<LogEntry> = LinkedList()

                @SuppressLint("NotifyDataSetChanged")
                override fun publishResults(constraint: CharSequence?, result: FilterResults) {
                    list = lastFiltered
                    notifyDataSetChanged()
                }

                override fun performFiltering(constraint: CharSequence?): FilterResults {
                    query = constraint
                    val results = FilterResults()
                    val filtered: LinkedList<LogEntry> = LinkedList<LogEntry>()
                    synchronized(mLock) {
                        for (entry in originalData) {
                            if (checkSearch(entry, constraint) && checkLevel(entry)) filtered.add(
                                entry
                            )
                        }
                    }
                    lastFiltered = filtered
                    results.values = filtered
                    results.count = filtered.size
                    return results
                }
            }
        }

        companion object {
            private const val MAX_LINES = 10000
        }
    }

    private inner class VHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val time: TextView = itemView.findViewById(R.id.time)
        val level: TextView = itemView.findViewById(R.id.level)
        val tag: TextView = itemView.findViewById(R.id.tag)
        val pid: TextView = itemView.findViewById(R.id.pid)
        val log: TextView = itemView.findViewById(R.id.log)

        init {
            itemView.setOnClickListener { _: View? ->
                val entry: LogEntry = mAdapter!!.getItem(layoutPosition) as LogEntry
                val dialog = MyDialogFragment()
                val args = Bundle()
                args.putString("tag", entry.tag)
                args.putString("level", entry.level)
                args.putString("pid", entry.pid)
                args.putString("time", entry.time)
                args.putString("debug", entry.log)
                dialog.setArguments(args)
                dialog.show(getChildFragmentManager(), "dialog")
            }
        }
    }

    companion object {
        private const val TAG = "LogFragment"
        private const val TIME_LENGTH = 19

        // Теги системного шума, не имеющего ценности для журнала (см. фильтр
        // в createLogcatObservable): MI-SF — Xiaomi surfaceflinger, chatty —
        // свёртка идентичных сообщений логгером, FrameEvents — ошибки
        // графического буфера самого приложения. FrameEvents критично
        // исключать: они сыплются на каждый кадр при непрерывном рендеринге
        // и, попадая в список, замыкают петлю «строка → перерисовка → кадр →
        // новая строка» (вечный спам 60fps при открытом drawer поверх журнала).
        private val NOISE_TAGS: Set<String> = setOf("MI-SF", "chatty", "FrameEvents")
        private const val LEVEL_VERBOSE = "V"
        private const val LEVEL_DEBUG = "D"
        private const val LEVEL_INFO = "I"
        private const val LEVEL_WARN = "W"
        private const val LEVEL_ERROR = "E"
        private const val LEVEL_ASSERT = "A"
        private val LogLevelMap: MutableMap<String?, Int?> = HashMap()

        init {
            LogLevelMap[LEVEL_VERBOSE] = 0
            LogLevelMap[LEVEL_DEBUG] = 1
            LogLevelMap[LEVEL_INFO] = 2
            LogLevelMap[LEVEL_WARN] = 3
            LogLevelMap[LEVEL_ERROR] = 4
            LogLevelMap[LEVEL_ASSERT] = 5
        }

        private fun getLogColorForLevel(context: Context, level: String): Int {
            val colorId = when (level) {
                LEVEL_DEBUG -> R.color.log_debug
                LEVEL_ERROR, LEVEL_ASSERT -> R.color.log_error
                LEVEL_WARN -> R.color.log_warn
                LEVEL_INFO -> R.color.log_info
                else -> android.R.color.black
            }
            return ContextCompat.getColor(context, colorId)
        }
    }
}
