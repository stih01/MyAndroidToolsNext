package myandroidtools.next.feature.runtime

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.net.Uri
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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import myandroidtools.next.R
import myandroidtools.next.core.privileges.ShizukuUtil
import myandroidtools.next.core.ui.theme.ToolbarStyleHelper
import myandroidtools.next.core.ui.base.SearchWithToolbarRecyclerFragment
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.regex.Pattern
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.ui.theme.UiUtils

class LogFragment : SearchWithToolbarRecyclerFragment() {

    private enum class LogChannel { SHIZUKU, ROOT }

    private var mAdapter: LogAdapter? = null
    private var activeChannel: LogChannel? = null

    private var isUserPaused = false
    private var isLifecyclePaused = false
    private var autoScroll = true
    private var hasShownList = false

    private var streamJob: Job? = null
    private val pendingQueue = ConcurrentLinkedQueue<LogEntry>()
    private val pausedBuffer = ArrayDeque<LogEntry>()

    // View-ссылки сбрасываются в onDestroyView
    private var pauseMenuItem: MenuItem? = null
    private var statusDot: View? = null
    private var statusText: TextView? = null
    private var activeFilterChip: TextView? = null
    private var countText: TextView? = null
    private var scrollToBottomBtn: View? = null
    private val levelChips = mutableListOf<Pair<Int, TextView>>()

    private var pendingExportLines: List<String>? = null

    private val createDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        val lines = pendingExportLines
        pendingExportLines = null
        if (uri == null || lines == null) return@registerForActivityResult
        writeLinesToUri(uri, lines)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_logcat, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        statusDot = view.findViewById(R.id.status_dot)
        statusText = view.findViewById(R.id.status_text)
        activeFilterChip = view.findViewById(R.id.active_filter_chip)
        countText = view.findViewById(R.id.count_text)
        scrollToBottomBtn = view.findViewById(R.id.btn_scroll_to_bottom)

        setupLevelChips(view)
        setupActiveFilterChip()
        setupScrollListener()

        scrollToBottomBtn?.setOnClickListener {
            autoScroll = true
            updateScrollPillVisibility()
            scrollToBottom()
        }

        mAdapter = LogAdapter(
            context = requireContext(),
            onItemClick = ::openDetailDialog,
            onCountChanged = { count ->
                countText?.text = count.toString()
            }
        )
        setAdapter(mAdapter)
        initActionbar(0, getString(R.string.logcat))

        view.findViewById<TextView>(android.R.id.empty)?.apply {
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            textSize = 15f
            setTextColor(UiUtils.getColorFromAttr(requireContext(), R.attr.matTextSecondaryColor))
        }

        childFragmentManager.setFragmentResultListener(
            RESULT_FILTER_REQUEST,
            viewLifecycleOwner
        ) { _, result ->
            val tag = result.getString(KEY_FILTER_TAG)
            val pid = result.getString(KEY_FILTER_PID)
            if (!tag.isNullOrEmpty()) {
                mAdapter?.setTagFilter(tag)
                updateActiveFilterChip()
            } else if (!pid.isNullOrEmpty()) {
                mAdapter?.setPidFilter(pid)
                updateActiveFilterChip()
            }
        }

        updateStatusIndicator()
        startStreamingLogs()
    }

    override fun onDestroyView() {
        streamJob?.cancel()
        streamJob = null
        pendingQueue.clear()
        pausedBuffer.clear()
        pendingExportLines = null
        pauseMenuItem = null
        statusDot = null
        statusText = null
        activeFilterChip = null
        countText = null
        scrollToBottomBtn = null
        levelChips.clear()
        hasShownList = false
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        isLifecyclePaused = false
        flushPausedBufferIfNeeded()
    }

    override fun onStop() {
        super.onStop()
        isLifecyclePaused = true
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateMenu(menu, inflater)
        inflater.inflate(R.menu.logcat, menu)
        setSearchHint(getString(R.string.hint_logcat_search))
        pauseMenuItem = menu.findItem(R.id.log_pause_resume)
        updatePauseMenuItem()
        ToolbarStyleHelper.tintMenu(menu, requireContext())
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.log_pause_resume -> {
                togglePause()
                true
            }
            R.id.save -> {
                showExportDialog()
                true
            }
            R.id.clear -> {
                mAdapter?.clear()
                pausedBuffer.clear()
                pendingQueue.clear()
                autoScroll = true
                updateScrollPillVisibility()
                clearLogcatBuffer()
                true
            }
            else -> super.onMenuItemSelected(item)
        }
    }

    override fun onQueryTextChange(newText: String?): Boolean {
        mAdapter?.filter?.filter(newText)
        return true
    }

    private fun setupLevelChips(root: View) {
        levelChips.clear()
        levelChips += LEVEL_VERBOSE_INT to root.findViewById(R.id.chip_level_all)
        levelChips += LEVEL_DEBUG_INT to root.findViewById(R.id.chip_level_debug)
        levelChips += LEVEL_INFO_INT to root.findViewById(R.id.chip_level_info)
        levelChips += LEVEL_WARN_INT to root.findViewById(R.id.chip_level_warn)
        levelChips += LEVEL_ERROR_INT to root.findViewById(R.id.chip_level_error)

        for ((level, chip) in levelChips) {
            chip.setOnClickListener {
                mAdapter?.setLevel(level)
                updateLevelChipSelection(level)
                if (autoScroll) {
                    scrollToBottom()
                }
            }
        }
        updateLevelChipSelection(LEVEL_VERBOSE_INT)
    }

    private fun updateLevelChipSelection(selectedLevel: Int) {
        val ctx = context ?: return
        val activeColor = UiUtils.getColorFromAttr(ctx, R.attr.matTintTextColor)
        val idleColor = UiUtils.getColorFromAttr(ctx, R.attr.matTextSecondaryColor)
        for ((level, chip) in levelChips) {
            val active = level == selectedLevel
            chip.setBackgroundResource(
                if (active) R.drawable.bg_badge_tint else R.drawable.bg_chip_obsidian_idle
            )
            chip.setTextColor(if (active) activeColor else idleColor)
        }
    }

    private fun setupActiveFilterChip() {
        activeFilterChip?.setOnClickListener {
            mAdapter?.clearTagAndPidFilters()
            updateActiveFilterChip()
        }
    }

    private fun updateActiveFilterChip() {
        val chip = activeFilterChip ?: return
        val adapter = mAdapter ?: return
        val tag = adapter.tagFilter
        val pid = adapter.pidFilter
        val label = when {
            tag != null && pid != null -> "${getString(R.string.log_filter_tag_chip, tag)} · ${getString(R.string.log_filter_pid_chip, pid)} ×"
            tag != null -> "${getString(R.string.log_filter_tag_chip, tag)} ×"
            pid != null -> "${getString(R.string.log_filter_pid_chip, pid)} ×"
            else -> null
        }
        if (label == null) {
            chip.visibility = View.GONE
        } else {
            chip.text = label
            chip.visibility = View.VISIBLE
        }
    }

    private fun setupScrollListener() {
        val rv = recyclerListView ?: return
        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    if (recyclerView.canScrollVertically(1)) {
                        autoScroll = false
                        updateScrollPillVisibility()
                    }
                } else if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    if (!recyclerView.canScrollVertically(1)) {
                        autoScroll = true
                        updateScrollPillVisibility()
                    }
                }
            }

            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy < 0 && recyclerView.canScrollVertically(1)) {
                    if (autoScroll) {
                        autoScroll = false
                        updateScrollPillVisibility()
                    }
                } else if (dy > 0 && !recyclerView.canScrollVertically(1)) {
                    if (!autoScroll) {
                        autoScroll = true
                        updateScrollPillVisibility()
                    }
                }
            }
        })
    }

    private fun updateScrollPillVisibility() {
        val btn = scrollToBottomBtn ?: return
        val hasItems = (mAdapter?.itemCount ?: 0) > 0
        btn.visibility = if (!autoScroll && hasItems) View.VISIBLE else View.GONE
    }

    private fun togglePause() {
        isUserPaused = !isUserPaused
        updatePauseMenuItem()
        updateStatusIndicator()
        if (!isUserPaused) {
            flushPausedBufferIfNeeded()
        }
    }

    private fun updatePauseMenuItem() {
        val item = pauseMenuItem ?: return
        val ctx = context ?: return
        if (isUserPaused) {
            item.setIcon(R.drawable.ic_play_arrow_white_24dp)
            item.setTitle(R.string.log_resume)
        } else {
            item.setIcon(R.drawable.ic_pause_white_24dp)
            item.setTitle(R.string.log_pause)
        }
        ToolbarStyleHelper.tintMenuItem(item, ctx)
    }

    private fun updateStatusIndicator() {
        val ctx = context ?: return
        val dot = statusDot ?: return
        val tv = statusText ?: return
        if (isUserPaused) {
            tv.setText(R.string.log_paused_status)
            val color = ContextCompat.getColor(
                ctx,
                if (UiUtils.isSystemNightMode(ctx)) R.color.log_badge_warn_fg_dark else R.color.log_badge_warn_fg_light
            )
            ViewCompat.setBackgroundTintList(dot, ColorStateList.valueOf(color))
        } else {
            tv.setText(R.string.log_live_status)
            val color = UiUtils.getColorFromAttr(ctx, R.attr.matAccentColor)
            ViewCompat.setBackgroundTintList(dot, ColorStateList.valueOf(color))
        }
    }

    private fun flushPausedBufferIfNeeded() {
        if (isUserPaused || isLifecyclePaused) return
        if (pausedBuffer.isEmpty()) return
        val batch = pausedBuffer.toList()
        pausedBuffer.clear()
        appendBatchToAdapter(batch)
    }

    private fun startStreamingLogs() {
        streamJob?.cancel()
        hasShownList = false
        setListShown(shown = false, animate = true)

        streamJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val channel = withContext(Dispatchers.IO) { resolveAvailableChannel() }
                if (channel == null) {
                    activeChannel = null
                    setEmptyText(getString(R.string.log_no_privileges))
                    setListShown(shown = true, animate = true)
                    return@launch
                }
                activeChannel = channel

                val readerJob = launch(Dispatchers.IO) {
                    streamLogcatProcess(channel)
                }

                // Периодически дренируем очередь батчами, чтобы не перерисовывать UI
                // на каждую строку и не провоцировать лавину кадров SurfaceFlinger.
                while (isActive) {
                    delay(BATCH_INTERVAL_MS)
                    drainPendingQueue()
                    if (!hasShownList && (mAdapter?.itemCount ?: 0) > 0) {
                        showListFirstTime()
                    }
                    if (!readerJob.isActive && pendingQueue.isEmpty()) {
                        break
                    }
                }

                if (!hasShownList) {
                    setEmptyText(getString(R.string.empty))
                    showListFirstTime()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Logcat streaming error", e)
                setEmptyText(getString(R.string.log_no_privileges))
                setListShown(shown = true, animate = true)
            }
        }
    }

    private fun showListFirstTime() {
        hasShownList = true
        setListShown(shown = true, animate = true)
        scrollToBottom()
    }

    private fun drainPendingQueue() {
        if (pendingQueue.isEmpty()) return
        val batch = ArrayList<LogEntry>(MAX_BATCH_DRAIN)
        while (batch.size < MAX_BATCH_DRAIN) {
            val item = pendingQueue.poll() ?: break
            batch.add(item)
        }
        if (batch.isEmpty()) return

        if (isUserPaused || isLifecyclePaused) {
            for (entry in batch) {
                pausedBuffer.addLast(entry)
                if (pausedBuffer.size > MAX_LINES) {
                    pausedBuffer.removeFirst()
                }
            }
            return
        }

        appendBatchToAdapter(batch)
    }

    private fun appendBatchToAdapter(batch: List<LogEntry>) {
        val adapter = mAdapter ?: return
        val addedCount = adapter.addBatch(batch)
        if (!hasShownList && adapter.itemCount > 0) {
            showListFirstTime()
            return
        }
        if (addedCount > 0 && autoScroll) {
            scrollToBottom()
        } else if (addedCount > 0) {
            updateScrollPillVisibility()
        }
    }

    private fun resolveAvailableChannel(): LogChannel? {
        val ctx = context ?: return null
        if (RootUtil.isPmByShizuku(ctx)) {
            val shizukuReady = runCatching {
                Shizuku.pingBinder() &&
                    Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            if (shizukuReady) return LogChannel.SHIZUKU
        }
        if (RootUtil.isRootGrantedOrInit()) {
            return LogChannel.ROOT
        }
        // Fallback: если Root не настроен/не выдан, но Shizuku активен
        val shizukuFallback = runCatching {
            Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        return if (shizukuFallback) LogChannel.SHIZUKU else null
    }

    private fun streamLogcatProcess(channel: LogChannel) {
        var process: Process? = null
        try {
            process = when (channel) {
                LogChannel.SHIZUKU -> ShizukuUtil.newShizukuProcess("exec logcat -v time -T $INITIAL_TAIL_LINES")
                LogChannel.ROOT -> Runtime.getRuntime().exec(arrayOf("su", "-c", "exec logcat -v time -T $INITIAL_TAIL_LINES"))
            }
            BufferedReader(InputStreamReader(process.inputStream), 8192).use { reader ->
                while (streamJob?.isActive == true) {
                    val line = reader.readLine() ?: break
                    val entry = parseLogLine(line) ?: continue
                    pendingQueue.offer(entry)
                }
            }
        } catch (e: IOException) {
            Log.e(TAG, "streamLogcatProcess error", e)
        } catch (e: Exception) {
            Log.e(TAG, "streamLogcatProcess error", e)
        } finally {
            process?.destroy()
        }
    }

    private fun parseLogLine(line: String): LogEntry? {
        if (line.length <= TIME_LENGTH || !Character.isDigit(line[0])) return null
        val fullTime = line.substring(0, TIME_LENGTH - 1)
        val matcher = LINE_PATTERN.matcher(line)
        if (!matcher.find(TIME_LENGTH)) return null

        val level = matcher.group(1) ?: return null
        val tag = matcher.group(2)?.trim() ?: return null
        val pid = matcher.group(3) ?: return null
        if (pid.isEmpty()) return null
        val message = line.substring(matcher.end()).trimStart()

        // Шум OEM-прошивки (Xiaomi MI-SF surfaceflinger, chatty, FrameEvents)
        // отсекаем до попадания в очередь: исключаем петлю рендеринга.
        if (tag in NOISE_TAGS) return null
        if (message.contains("MiSurfaceFlingerImpl") ||
            message.contains("MiSurfaceFlingerStub")
        ) return null

        val shortTime = fullTime.substringAfter(' ', fullTime)
        return LogEntry(
            fullTime = fullTime,
            shortTime = shortTime,
            level = level,
            tag = tag,
            pid = pid,
            log = message,
            fullLine = line
        )
    }

    private fun scrollToBottom() {
        val rv = recyclerListView ?: return
        val count = mAdapter?.itemCount ?: 0
        if (count <= 0) return
        rv.post {
            val latestCount = mAdapter?.itemCount ?: 0
            if (latestCount > 0) {
                scrollToPosition(latestCount - 1)
            }
        }
    }

    private fun openDetailDialog(entry: LogEntry) {
        val dialog = LogDetailDialogFragment().apply {
            arguments = bundleOf(
                KEY_FILTER_TAG to entry.tag,
                KEY_LEVEL to entry.level,
                KEY_FILTER_PID to entry.pid,
                KEY_TIME to entry.fullTime,
                KEY_LOG to entry.log,
                KEY_CHANNEL to activeChannel?.name
            )
        }
        dialog.show(childFragmentManager, "log_detail")
    }

    private fun showExportDialog() {
        val adapter = mAdapter ?: return
        val lines = adapter.snapshotFormattedLines()
        if (lines.isEmpty()) {
            Toast.makeText(context, R.string.log_empty_export, Toast.LENGTH_SHORT).show()
            return
        }
        val items = arrayOf(
            getString(R.string.log_save_as),
            getString(R.string.log_share)
        )
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.log_export_title)
            .setItems(items) { _, which ->
                val fileName = buildLogFileName()
                when (which) {
                    0 -> {
                        pendingExportLines = lines
                        createDocumentLauncher.launch(fileName)
                    }
                    1 -> shareLines(fileName, lines)
                }
            }
            .show()
    }

    private fun buildLogFileName(): String {
        val format = SimpleDateFormat("yyyy-MM-dd-HH_mm_ss", Locale.getDefault())
        return "log_${format.format(Date())}.txt"
    }

    private fun writeLinesToUri(uri: Uri, lines: List<String>) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val ok = withContext(Dispatchers.IO) {
                    val resolver = context?.contentResolver ?: return@withContext false
                    resolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
                        for (line in lines) {
                            writer.write(line)
                            writer.newLine()
                        }
                    } != null
                }
                Toast.makeText(
                    context,
                    if (ok) R.string.log_saved else R.string.log_save_failed,
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save logs via SAF", e)
                Toast.makeText(context, R.string.log_save_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun shareLines(fileName: String, lines: List<String>) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val ctx = context ?: return@launch
                val uri = withContext(Dispatchers.IO) {
                    val dir = File(ctx.cacheDir, "logs")
                    if (!dir.exists()) dir.mkdirs()
                    // Очищаем старые временные файлы экспорта, чтобы не копить мусор в кэше
                    dir.listFiles()?.forEach { old -> old.delete() }
                    val file = File(dir, fileName)
                    file.bufferedWriter().use { writer ->
                        for (line in lines) {
                            writer.write(line)
                            writer.newLine()
                        }
                    }
                    FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                }
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(shareIntent, getString(R.string.log_share)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to share logs", e)
                Toast.makeText(context, R.string.log_save_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun clearLogcatBuffer() {
        val channel = activeChannel ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    when (channel) {
                        LogChannel.SHIZUKU -> ShizukuUtil.runShizukuCommandForFullResult("logcat -c")
                        LogChannel.ROOT -> Shell.cmd("logcat -c").exec()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to clear logcat", e)
            }
        }
    }

    private data class LogEntry(
        val fullTime: String,
        val shortTime: String,
        val level: String,
        val tag: String,
        val pid: String,
        val log: String,
        val fullLine: String
    )

    class LogDetailDialogFragment : DialogFragment() {
        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
            val ctx = requireContext()
            val args = requireArguments()
            val tag = args.getString(KEY_FILTER_TAG).orEmpty()
            val levelVal = args.getString(KEY_LEVEL).orEmpty()
            val pid = args.getString(KEY_FILTER_PID).orEmpty()
            val time = args.getString(KEY_TIME).orEmpty()
            val log = args.getString(KEY_LOG).orEmpty()
            val channelName = args.getString(KEY_CHANNEL)

            val root = layoutInflater.inflate(R.layout.dialog_logcat, null)

            val badgeTv = root.findViewById<TextView>(R.id.level_badge)
            val levelTv = root.findViewById<TextView>(R.id.level)
            applyLevelBadgeStyle(ctx, badgeTv, levelVal)
            val levelIndex = LOG_LEVEL_MAP[levelVal]
            val levelNames = resources.getStringArray(R.array.log_level)
            levelTv.text = if (levelIndex != null && levelIndex in levelNames.indices) {
                levelNames[levelIndex]
            } else {
                levelVal
            }

            root.findViewById<TextView>(R.id.tag).text = tag
            root.findViewById<TextView>(R.id.pid).text = pid
            root.findViewById<TextView>(R.id.time).text = time
            root.findViewById<TextView>(R.id.log).text = log

            val processContainer = root.findViewById<View>(R.id.process_container)
            val processTv = root.findViewById<TextView>(R.id.application)
            resolveProcessNameAsync(ctx, pid, channelName, processContainer, processTv)

            root.findViewById<View>(R.id.btn_filter_tag).setOnClickListener {
                parentFragmentManager.setFragmentResult(
                    RESULT_FILTER_REQUEST,
                    bundleOf(KEY_FILTER_TAG to tag)
                )
                dismiss()
            }
            root.findViewById<View>(R.id.btn_filter_pid).setOnClickListener {
                parentFragmentManager.setFragmentResult(
                    RESULT_FILTER_REQUEST,
                    bundleOf(KEY_FILTER_PID to pid)
                )
                dismiss()
            }

            return AlertDialog.Builder(ctx)
                .setTitle(R.string.detail)
                .setView(root)
                .setNeutralButton(R.string.copy) { _, _ ->
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val formatted = "$time $levelVal/$tag($pid): $log"
                    cm.setPrimaryClip(ClipData.newPlainText("logcat", formatted))
                    Toast.makeText(ctx, R.string.copy_toast, Toast.LENGTH_SHORT).show()
                }
                .setPositiveButton(R.string.close, null)
                .create()
        }

        private fun resolveProcessNameAsync(
            ctx: Context,
            pid: String,
            channelName: String?,
            container: View,
            processTv: TextView
        ) {
            val pidInt = pid.toIntOrNull() ?: return
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val fromAm = am?.runningAppProcesses?.firstOrNull { it.pid == pidInt }?.processName
            if (!fromAm.isNullOrBlank()) {
                processTv.text = fromAm
                container.visibility = View.VISIBLE
                return
            }

            lifecycleScope.launch {
                try {
                    val resolved = withContext(Dispatchers.IO) {
                        val cmd = "cat /proc/$pidInt/cmdline 2>/dev/null | tr '\\0' ' '"
                        val out: List<String?>? = when (channelName) {
                            LogChannel.SHIZUKU.name -> ShizukuUtil.runShizukuCommandForAllResult(cmd)
                            LogChannel.ROOT.name -> Shell.cmd(cmd).exec().out
                            else -> null
                        }
                        out?.firstOrNull { !it.isNullOrBlank() }?.trim()
                    }
                    if (!resolved.isNullOrBlank()) {
                        processTv.text = resolved
                        container.visibility = View.VISIBLE
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.d(TAG, "Failed to resolve process for pid=$pidInt", e)
                }
            }
        }
    }

    private class LogAdapter(
        private val context: Context,
        private val onItemClick: (LogEntry) -> Unit,
        private val onCountChanged: (Int) -> Unit
    ) : RecyclerView.Adapter<LogViewHolder>(), Filterable {

        private val allEntries = ArrayDeque<LogEntry>()
        private val visibleEntries = ArrayList<LogEntry>()
        private val isDark = UiUtils.isSystemNightMode(context)
        private val badgeCornerRadiusPx = 6f * context.resources.displayMetrics.density
        private val badgeColorsDebug = badgeColorPair(context, isDark, LEVEL_DEBUG)
        private val badgeColorsInfo = badgeColorPair(context, isDark, LEVEL_INFO)
        private val badgeColorsWarn = badgeColorPair(context, isDark, LEVEL_WARN)
        private val badgeColorsError = badgeColorPair(context, isDark, LEVEL_ERROR)
        private val badgeColorsVerbose = badgeColorPair(context, isDark, LEVEL_VERBOSE)

        private var levelFilter = LEVEL_VERBOSE_INT
        private var searchQuery: String = ""
        var tagFilter: String? = null
            private set
        var pidFilter: String? = null
            private set

        fun setLevel(level: Int) {
            if (level == levelFilter) return
            levelFilter = level
            rebuildVisibleList()
        }

        fun setTagFilter(tag: String?) {
            tagFilter = tag
            rebuildVisibleList()
        }

        fun setPidFilter(pid: String?) {
            pidFilter = pid
            rebuildVisibleList()
        }

        fun clearTagAndPidFilters() {
            if (tagFilter == null && pidFilter == null) return
            tagFilter = null
            pidFilter = null
            rebuildVisibleList()
        }

        @SuppressLint("NotifyDataSetChanged")
        fun clear() {
            allEntries.clear()
            visibleEntries.clear()
            notifyDataSetChanged()
            onCountChanged(0)
        }

        fun addBatch(batch: List<LogEntry>): Int {
            var evictedVisible = 0
            val newlyAdded = ArrayList<LogEntry>()

            for (entry in batch) {
                if (allEntries.size >= MAX_LINES) {
                    val dropped = allEntries.removeFirst()
                    if (visibleEntries.isNotEmpty() && visibleEntries.first() === dropped) {
                        visibleEntries.removeAt(0)
                        evictedVisible++
                    }
                }
                allEntries.addLast(entry)
                if (matchesAllFilters(entry)) {
                    if (visibleEntries.size >= MAX_LINES) {
                        visibleEntries.removeAt(0)
                        evictedVisible++
                    }
                    visibleEntries.add(entry)
                    newlyAdded.add(entry)
                }
            }

            if (evictedVisible > 0) {
                notifyItemRangeRemoved(0, evictedVisible)
            }
            if (newlyAdded.isNotEmpty()) {
                val startPos = visibleEntries.size - newlyAdded.size
                notifyItemRangeInserted(startPos, newlyAdded.size)
            }
            if (evictedVisible > 0 || newlyAdded.isNotEmpty()) {
                onCountChanged(visibleEntries.size)
            }
            return newlyAdded.size
        }

        fun snapshotFormattedLines(): List<String> {
            return visibleEntries.map { entry ->
                "${entry.fullTime} ${entry.level}/${entry.tag}(${entry.pid}): ${entry.log}"
            }
        }

        @SuppressLint("NotifyDataSetChanged")
        private fun rebuildVisibleList() {
            visibleEntries.clear()
            for (entry in allEntries) {
                if (matchesAllFilters(entry)) {
                    visibleEntries.add(entry)
                }
            }
            notifyDataSetChanged()
            onCountChanged(visibleEntries.size)
        }

        private fun matchesAllFilters(entry: LogEntry): Boolean {
            if (levelFilter > LEVEL_VERBOSE_INT) {
                val lvl = LOG_LEVEL_MAP[entry.level]
                if (lvl == null || lvl < levelFilter) return false
            }
            val tf = tagFilter
            if (tf != null && entry.tag != tf) return false
            val pf = pidFilter
            if (pf != null && entry.pid != pf) return false
            if (searchQuery.isNotEmpty()) {
                val q = searchQuery
                val matchPid = entry.pid.contains(q, ignoreCase = true)
                val matchTag = entry.tag.contains(q, ignoreCase = true)
                val matchLog = entry.log.contains(q, ignoreCase = true)
                if (!matchPid && !matchTag && !matchLog) return false
            }
            return true
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LogViewHolder {
            val itemView = LayoutInflater.from(context)
                .inflate(R.layout.item_logcat_list, parent, false)
            return LogViewHolder(itemView) { pos ->
                if (pos in visibleEntries.indices) {
                    onItemClick(visibleEntries[pos])
                }
            }
        }

        override fun onBindViewHolder(holder: LogViewHolder, position: Int) {
            val entry = visibleEntries[position]
            holder.tag.text = entry.tag
            holder.pid.text = "· ${entry.pid}"
            holder.time.text = entry.shortTime
            holder.log.text = entry.log

            val colors = when (entry.level) {
                LEVEL_DEBUG -> badgeColorsDebug
                LEVEL_INFO -> badgeColorsInfo
                LEVEL_WARN -> badgeColorsWarn
                LEVEL_ERROR, LEVEL_ASSERT, LEVEL_FATAL -> badgeColorsError
                else -> badgeColorsVerbose
            }
            holder.level.text = entry.level.ifEmpty { LEVEL_VERBOSE }
            holder.level.setTextColor(colors.second)
            val existing = holder.level.background as? GradientDrawable
            val bg = existing ?: GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = badgeCornerRadiusPx
            }
            bg.setColor(colors.first)
            if (existing == null) {
                holder.level.background = bg
            }
        }

        override fun getItemCount(): Int = visibleEntries.size

        override fun getFilter(): Filter {
            return object : Filter() {
                override fun performFiltering(constraint: CharSequence?): FilterResults {
                    return FilterResults()
                }

                override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
                    val nextQuery = constraint?.toString()?.trim().orEmpty()
                    if (nextQuery != searchQuery) {
                        searchQuery = nextQuery
                        rebuildVisibleList()
                    }
                }
            }
        }
    }

    private class LogViewHolder(
        itemView: View,
        onClick: (Int) -> Unit
    ) : RecyclerView.ViewHolder(itemView) {
        val time: TextView = itemView.findViewById(R.id.time)
        val level: TextView = itemView.findViewById(R.id.level)
        val tag: TextView = itemView.findViewById(R.id.tag)
        val pid: TextView = itemView.findViewById(R.id.pid)
        val log: TextView = itemView.findViewById(R.id.log)

        init {
            itemView.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    onClick(pos)
                }
            }
        }
    }

    companion object {
        private const val TAG = "LogFragment"
        private const val TIME_LENGTH = 19
        private const val INITIAL_TAIL_LINES = 500
        private const val BATCH_INTERVAL_MS = 180L
        private const val MAX_BATCH_DRAIN = 400
        private const val MAX_LINES = 5000

        private const val RESULT_FILTER_REQUEST = "log_filter_request"
        private const val KEY_FILTER_TAG = "tag"
        private const val KEY_FILTER_PID = "pid"
        private const val KEY_LEVEL = "level"
        private const val KEY_TIME = "time"
        private const val KEY_LOG = "log"
        private const val KEY_CHANNEL = "channel"

        private val LINE_PATTERN: Pattern = Pattern.compile("(\\w)/([^(]+)\\(\\s*(\\d+)\\):")

        // Теги системного шума, не имеющего ценности для журнала:
        // MI-SF — Xiaomi surfaceflinger, chatty — свёртка идентичных сообщений,
        // FrameEvents — ошибки графического буфера, замыкающие петлю 60fps при перерисовке.
        private val NOISE_TAGS: Set<String> = setOf("MI-SF", "chatty", "FrameEvents")

        private const val LEVEL_VERBOSE = "V"
        private const val LEVEL_DEBUG = "D"
        private const val LEVEL_INFO = "I"
        private const val LEVEL_WARN = "W"
        private const val LEVEL_ERROR = "E"
        private const val LEVEL_ASSERT = "A"
        private const val LEVEL_FATAL = "F"

        private const val LEVEL_VERBOSE_INT = 0
        private const val LEVEL_DEBUG_INT = 1
        private const val LEVEL_INFO_INT = 2
        private const val LEVEL_WARN_INT = 3
        private const val LEVEL_ERROR_INT = 4
        private const val LEVEL_ASSERT_INT = 5

        private val LOG_LEVEL_MAP: Map<String, Int> = mapOf(
            LEVEL_VERBOSE to LEVEL_VERBOSE_INT,
            LEVEL_DEBUG to LEVEL_DEBUG_INT,
            LEVEL_INFO to LEVEL_INFO_INT,
            LEVEL_WARN to LEVEL_WARN_INT,
            LEVEL_ERROR to LEVEL_ERROR_INT,
            LEVEL_ASSERT to LEVEL_ASSERT_INT,
            LEVEL_FATAL to LEVEL_ASSERT_INT
        )

        private fun badgeColorPair(context: Context, isDark: Boolean, level: String): Pair<Int, Int> {
            val (bgRes, fgRes) = when (level) {
                LEVEL_DEBUG -> if (isDark) {
                    R.color.log_badge_debug_bg_dark to R.color.log_badge_debug_fg_dark
                } else {
                    R.color.log_badge_debug_bg_light to R.color.log_badge_debug_fg_light
                }
                LEVEL_INFO -> if (isDark) {
                    R.color.log_badge_info_bg_dark to R.color.log_badge_info_fg_dark
                } else {
                    R.color.log_badge_info_bg_light to R.color.log_badge_info_fg_light
                }
                LEVEL_WARN -> if (isDark) {
                    R.color.log_badge_warn_bg_dark to R.color.log_badge_warn_fg_dark
                } else {
                    R.color.log_badge_warn_bg_light to R.color.log_badge_warn_fg_light
                }
                LEVEL_ERROR, LEVEL_ASSERT, LEVEL_FATAL -> if (isDark) {
                    R.color.log_badge_error_bg_dark to R.color.log_badge_error_fg_dark
                } else {
                    R.color.log_badge_error_bg_light to R.color.log_badge_error_fg_light
                }
                else -> if (isDark) {
                    R.color.log_badge_verbose_bg_dark to R.color.log_badge_verbose_fg_dark
                } else {
                    R.color.log_badge_verbose_bg_light to R.color.log_badge_verbose_fg_light
                }
            }
            return ContextCompat.getColor(context, bgRes) to ContextCompat.getColor(context, fgRes)
        }

        private fun applyLevelBadgeStyle(context: Context, badgeView: TextView, level: String) {
            val isDark = UiUtils.isSystemNightMode(context)
            val (bgColor, fgColor) = badgeColorPair(context, isDark, level)

            badgeView.text = level.ifEmpty { LEVEL_VERBOSE }
            badgeView.setTextColor(fgColor)

            val existing = badgeView.background as? GradientDrawable
            val bg = existing ?: GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 6f * context.resources.displayMetrics.density
            }
            bg.setColor(bgColor)
            if (existing == null) {
                badgeView.background = bg
            }
        }
    }
}
