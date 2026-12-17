package myandroidtools.next.core.system

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.TrafficStats
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.FileProvider
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import myandroidtools.next.core.ui.base.BaseActivity
import myandroidtools.next.BuildConfig
import myandroidtools.next.MatApp
import myandroidtools.next.R
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import myandroidtools.next.core.privileges.ShizukuUtil
import myandroidtools.next.core.ui.theme.LanguageUtils
import myandroidtools.next.core.ui.theme.ThemeHelper
import myandroidtools.next.core.ui.theme.UiUtils

/**
 * Хранение, форматирование и отправка локальных отчётов о сбоях и обратной связи.
 * Работает без сторонних SDK и фоновой телеметрии: отправка происходит только по действию пользователя.
 */
object CrashReportHelper {
    enum class ReportType {
        CRASH,
        FEEDBACK
    }

    enum class FeedbackInvalidReason {
        TOO_SHORT,
        MEANINGLESS
    }

    sealed interface SubmitLimitStatus {
        data object Allowed : SubmitLimitStatus
        data class Cooldown(val remainingSec: Int) : SubmitLimitStatus
        data object DailyLimitReached : SubmitLimitStatus
    }

    private const val TAG = "CrashReportHelper"
    private const val CRASH_DIR = "crashes"
    private const val PENDING_CRASH_FILE = "pending_crash.txt"
    private const val LAST_CRASH_FILE = "last_crash.txt"
    private const val SHARE_DIR = "logs"
    private const val SHARE_CRASH_FILE = "crash_report.txt"
    private const val SHARE_FEEDBACK_FILE = "bug_report.txt"
    private const val WEB3FORMS_URL = "https://api.web3forms.com/submit"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 25_000

    private const val PREF_LAST_FEEDBACK_SENT_MS = "last_feedback_sent_ms"
    private const val PREF_LAST_FEEDBACK_UPTIME_MS = "last_feedback_uptime_ms"
    private const val PREF_FEEDBACK_DAY = "feedback_sent_day"
    private const val PREF_FEEDBACK_DAY_COUNT = "feedback_sent_day_count"
    private const val PREF_LAST_CRASH_SENT_MS = "last_crash_sent_ms"
    private const val PREF_LAST_CRASH_UPTIME_MS = "last_crash_uptime_ms"

    private const val FEEDBACK_COOLDOWN_STEP1_MS = 60_000L
    private const val FEEDBACK_COOLDOWN_STEP2_MS = 300_000L
    private const val CRASH_COOLDOWN_MS = 60_000L
    const val MAX_FEEDBACK_PER_DAY = 3
    const val MIN_FEEDBACK_LENGTH = 8
    private const val MIN_FEEDBACK_ALNUM = 4
    private const val MIN_FEEDBACK_UNIQUE_CHARS = 3

    private const val MAX_LAST_CRASH_CHARS = 8_000
    private const val MAX_REMOTE_REPORT_CHARS = 20_000
    private const val DIAGNOSTICS_MARKER = "--- Diagnostics ---"
    private const val LAST_CRASH_MARKER = "--- Last crash ---"
    private val MULTIPLE_NEWLINES_REGEX = Regex("\n{3,}")
    private val FAKE_SECTION_REGEX = Regex("(?im)^\\s*-{2,}\\s*(diagnostics|last crash)\\s*-{2,}\\s*$")

    @Volatile
    var lastScreenName: String? = null

    fun isRemoteSubmitEnabled(): Boolean = BuildConfig.WEB3FORMS_ACCESS_KEY.isNotBlank()

    /**
     * Проверяет локальные антиспам-ограничения (нарастающий кулдаун и суточный лимит для FEEDBACK,
     * короткий таймаут для CRASH) с защитой от сдвига системных часов через [SystemClock.elapsedRealtime].
     */
    fun getSubmitLimitStatus(context: Context, reportType: ReportType): SubmitLimitStatus {
        val prefs = MatApp.getPrefs(context)
        val nowWall = System.currentTimeMillis()
        val nowUptime = SystemClock.elapsedRealtime()

        if (reportType == ReportType.CRASH) {
            val lastWall = prefs.getLong(PREF_LAST_CRASH_SENT_MS, 0L)
            val lastUptime = prefs.getLong(PREF_LAST_CRASH_UPTIME_MS, 0L)
            val remaining = computeRemainingCooldownSec(
                nowWall, nowUptime, lastWall, lastUptime, CRASH_COOLDOWN_MS
            )
            return if (remaining > 0) SubmitLimitStatus.Cooldown(remaining) else SubmitLimitStatus.Allowed
        }

        val today = currentDayInt(nowWall)
        val storedDay = prefs.getInt(PREF_FEEDBACK_DAY, 0)
        val storedCount = prefs.getInt(PREF_FEEDBACK_DAY_COUNT, 0)
        val lastWall = prefs.getLong(PREF_LAST_FEEDBACK_SENT_MS, 0L)
        val lastUptime = prefs.getLong(PREF_LAST_FEEDBACK_UPTIME_MS, 0L)

        if (storedDay > 0 && today <= storedDay) {
            if (storedCount >= MAX_FEEDBACK_PER_DAY) {
                return SubmitLimitStatus.DailyLimitReached
            }
            val requiredMs = when {
                storedCount <= 0 -> 0L
                storedCount == 1 -> FEEDBACK_COOLDOWN_STEP1_MS
                else -> FEEDBACK_COOLDOWN_STEP2_MS
            }
            val remaining = computeRemainingCooldownSec(
                nowWall, nowUptime, lastWall, lastUptime, requiredMs
            )
            if (remaining > 0) {
                return SubmitLimitStatus.Cooldown(remaining)
            }
        } else if (lastWall > 0L) {
            // На смене суток сохраняем минимальную 60-секундную паузу от прошлой отправки.
            val remaining = computeRemainingCooldownSec(
                nowWall, nowUptime, lastWall, lastUptime, FEEDBACK_COOLDOWN_STEP1_MS
            )
            if (remaining > 0) {
                return SubmitLimitStatus.Cooldown(remaining)
            }
        }
        return SubmitLimitStatus.Allowed
    }

    /**
     * Фиксирует успешную отправку отчёта для расчёта кулдауна и суточного счётчика.
     */
    fun markReportSent(context: Context, reportType: ReportType) {
        val prefs = MatApp.getPrefs(context)
        val nowWall = System.currentTimeMillis()
        val nowUptime = SystemClock.elapsedRealtime()

        if (reportType == ReportType.CRASH) {
            prefs.edit()
                .putLong(PREF_LAST_CRASH_SENT_MS, nowWall)
                .putLong(PREF_LAST_CRASH_UPTIME_MS, nowUptime)
                .apply()
            return
        }

        val today = currentDayInt(nowWall)
        val storedDay = prefs.getInt(PREF_FEEDBACK_DAY, 0)
        val storedCount = prefs.getInt(PREF_FEEDBACK_DAY_COUNT, 0)
        val newDay = if (storedDay > today) storedDay else today
        val newCount = if (storedDay > 0 && today <= storedDay) storedCount + 1 else 1

        prefs.edit()
            .putInt(PREF_FEEDBACK_DAY, newDay)
            .putInt(PREF_FEEDBACK_DAY_COUNT, newCount)
            .putLong(PREF_LAST_FEEDBACK_SENT_MS, nowWall)
            .putLong(PREF_LAST_FEEDBACK_UPTIME_MS, nowUptime)
            .apply()
    }

    /**
     * Очищает пользовательский ввод от опасных/невидимых управляющих символов, сжимает лишние
     * пустые строки и нейтрализует подделку служебных заголовков отчёта.
     */
    fun sanitizeUserInput(raw: String): String {
        val clean = stripForbiddenControls(raw)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .trim()
        val collapsed = MULTIPLE_NEWLINES_REGEX.replace(clean, "\n\n")
        return FAKE_SECTION_REGEX.replace(collapsed) { match ->
            "[${match.groupValues[1]}]"
        }
    }

    /**
     * Проверяет длину и осмысленность сообщения пользователя. Возвращает `null`, если ввод корректен.
     */
    fun validateFeedbackInput(raw: String): FeedbackInvalidReason? {
        val clean = sanitizeUserInput(raw)
        if (clean.length < MIN_FEEDBACK_LENGTH) {
            return FeedbackInvalidReason.TOO_SHORT
        }
        var alnumCount = 0
        val uniqueChars = HashSet<Char>()
        for (ch in clean) {
            if (ch.isLetterOrDigit()) {
                alnumCount++
            }
            if (!ch.isWhitespace()) {
                uniqueChars.add(ch)
            }
        }
        if (alnumCount < MIN_FEEDBACK_ALNUM || uniqueChars.size < MIN_FEEDBACK_UNIQUE_CHARS) {
            return FeedbackInvalidReason.MEANINGLESS
        }
        return null
    }

    private fun computeRemainingCooldownSec(
        nowWall: Long,
        nowUptime: Long,
        lastWall: Long,
        lastUptime: Long,
        requiredMs: Long
    ): Int {
        if (requiredMs <= 0L || lastWall <= 0L) return 0
        val wallElapsed = nowWall - lastWall
        val uptimeValid = lastUptime > 0L && nowUptime >= lastUptime
        val uptimeElapsed = if (uptimeValid) nowUptime - lastUptime else -1L
        val effectiveElapsed = when {
            wallElapsed >= 0L && uptimeValid -> minOf(wallElapsed, uptimeElapsed)
            wallElapsed >= 0L -> wallElapsed
            uptimeValid -> uptimeElapsed
            else -> 0L
        }
        if (effectiveElapsed >= requiredMs) return 0
        return ((requiredMs - effectiveElapsed + 999L) / 1000L).toInt()
    }

    private fun currentDayInt(nowWall: Long): Int =
        SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(nowWall)).toInt()

    private fun stripForbiddenControls(text: String): String {
        return buildString(text.length) {
            for (ch in text) {
                val code = ch.code
                val forbidden = when {
                    code < 0x20 -> ch != '\n' && ch != '\t' && ch != '\r'
                    code in 0x7F..0x9F -> true
                    code == 0x200B || code == 0x200C || code == 0x200E || code == 0x200F -> true
                    code in 0x202A..0x202E -> true
                    code in 0x2060..0x2064 -> true
                    code in 0x2066..0x2069 -> true
                    code == 0xFEFF -> true
                    else -> false
                }
                if (!forbidden) {
                    append(ch)
                }
            }
        }
    }

    /**
     * Синхронно сохраняет отчёт о необработанном исключении во внутреннее хранилище.
     * Вызывается из [Thread.UncaughtExceptionHandler] перед завершением процесса.
     */
    fun savePendingCrash(context: Context, thread: Thread, throwable: Throwable) {
        try {
            val report = buildReport(context, thread, throwable)
            val dir = File(context.filesDir, CRASH_DIR)
            if (!dir.exists()) {
                dir.mkdirs()
            }
            File(dir, PENDING_CRASH_FILE).writeText(report, Charsets.UTF_8)
            File(dir, LAST_CRASH_FILE).writeText(report, Charsets.UTF_8)
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to save crash report", e)
        }
    }

    suspend fun readPendingCrash(context: Context): String? =
        readCrashFile(context, PENDING_CRASH_FILE)

    suspend fun readLastCrash(context: Context): String? =
        readCrashFile(context, LAST_CRASH_FILE)

    private suspend fun readCrashFile(context: Context, fileName: String): String? = withContext(Dispatchers.IO) {
        try {
            val file = File(File(context.filesDir, CRASH_DIR), fileName)
            if (!file.exists() || !file.isFile) return@withContext null
            file.readText(Charsets.UTF_8).takeIf { it.isNotBlank() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read crash file: $fileName", e)
            null
        }
    }

    suspend fun clearPendingCrash(context: Context) = withContext(Dispatchers.IO) {
        try {
            val file = File(File(context.filesDir, CRASH_DIR), PENDING_CRASH_FILE)
            if (file.exists()) {
                file.delete()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear pending crash", e)
        }
    }

    /**
     * Собирает диагностическую сводку для ручного отчёта о неисправности
     * (версия, устройство, канал Root/Shizuku/IFW, тема/локаль и последний краш).
     */
    suspend fun buildDiagnostics(context: Context): String = withContext(Dispatchers.IO) {
        val lastCrash = readLastCrash(context)
        val prefs = MatApp.getPrefs(context)
        val channel = prefs.getInt(
            BaseActivity.PREFERENCE_PM_CHANNER,
            BaseActivity.PM_CHANNEL_ROOT_COMMAND
        )
        val channelStatus = buildChannelStatus(context, channel)
        val nightMode = UiUtils.isSystemNightMode(context)
        val accent = if (ThemeHelper.isBlueAccent()) "blue" else "mint"
        val localeTag = LanguageUtils.getCachedChoosedLocale().toLanguageTag()

        buildString {
            appendDeviceSummary(context)
            appendLine("Channel: $channelStatus")
            appendLine("Theme: ${if (nightMode) "dark" else "light"} ($accent), Locale: $localeTag")
            if (!lastCrash.isNullOrBlank()) {
                appendLine()
                appendLine(LAST_CRASH_MARKER)
                val trimmed = if (lastCrash.length > MAX_LAST_CRASH_CHARS) {
                    lastCrash.take(MAX_LAST_CRASH_CHARS) + "\n… [truncated]"
                } else {
                    lastCrash
                }
                append(trimmed)
            }
        }.trimEnd()
    }

    fun composeFeedbackReport(userMessage: String, diagnostics: String?): String {
        val cleanMessage = sanitizeUserInput(userMessage)
        if (diagnostics.isNullOrBlank()) {
            return cleanMessage
        }
        return buildString {
            appendLine(cleanMessage)
            appendLine()
            appendLine(DIAGNOSTICS_MARKER)
            append(diagnostics.trimEnd())
        }
    }

    /**
     * Отправляет отчёт через Web3Forms API (`BuildConfig.WEB3FORMS_ACCESS_KEY`).
     */
    suspend fun sendToRemote(
        reportText: String,
        reportType: ReportType = ReportType.CRASH
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val accessKey = BuildConfig.WEB3FORMS_ACCESS_KEY.trim()
        if (accessKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("WEB3FORMS_ACCESS_KEY is empty"))
        }

        val subjectPrefix = when (reportType) {
            ReportType.CRASH -> "MyAndroidTools crash"
            ReportType.FEEDBACK -> "MyAndroidTools bug report"
        }
        val typeLabel = when (reportType) {
            ReportType.CRASH -> "crash"
            ReportType.FEEDBACK -> "feedback"
        }

        var conn: HttpURLConnection? = null
        TrafficStats.setThreadStatsTag(0xC8A5)
        try {
            val sanitizedPayload = stripForbiddenControls(reportText)
            val boundedReport = if (sanitizedPayload.length > MAX_REMOTE_REPORT_CHARS) {
                sanitizedPayload.take(MAX_REMOTE_REPORT_CHARS) + "\n… [truncated]"
            } else {
                sanitizedPayload
            }
            val payload = JSONObject().apply {
                put("access_key", accessKey)
                put("subject", "$subjectPrefix v${BuildConfig.VERSION_NAME}")
                put("from_name", "MyAndroidTools")
                put("report_type", typeLabel)
                put("app_version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                put("device", "${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                put("report", boundedReport)
            }.toString()

            conn = (URL(WEB3FORMS_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "MyAndroidTools/${BuildConfig.VERSION_NAME} (Android)")
            }

            conn.outputStream.use { os ->
                os.write(payload.toByteArray(Charsets.UTF_8))
            }

            val code = conn.responseCode
            val body = try {
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            } catch (_: Exception) {
                ""
            }

            if (code !in 200..299) {
                Log.e(TAG, "Web3Forms submit failed: HTTP $code: $body")
                return@withContext Result.failure(IllegalStateException("HTTP $code: $body"))
            }
            if (body.isNotBlank()) {
                val json = try { JSONObject(body) } catch (_: Exception) { null }
                if (json != null && !json.optBoolean("success", false)) {
                    Log.e(TAG, "Web3Forms submit rejected: $body")
                    return@withContext Result.failure(IllegalStateException("Rejected: $body"))
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send report ($typeLabel)", e)
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun createShareIntent(
        context: Context,
        reportText: String,
        reportType: ReportType = ReportType.CRASH
    ): Intent = withContext(Dispatchers.IO) {
        val shareDir = File(context.cacheDir, SHARE_DIR)
        if (!shareDir.exists()) {
            shareDir.mkdirs()
        }
        val fileName = when (reportType) {
            ReportType.CRASH -> SHARE_CRASH_FILE
            ReportType.FEEDBACK -> SHARE_FEEDBACK_FILE
        }
        val file = File(shareDir, fileName)
        file.writeText(reportText, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            file
        )
        val subjectRes = when (reportType) {
            ReportType.CRASH -> R.string.crash_report_share_subject
            ReportType.FEEDBACK -> R.string.feedback_share_subject
        }
        val chooserRes = when (reportType) {
            ReportType.CRASH -> R.string.crash_report_share_chooser
            ReportType.FEEDBACK -> R.string.feedback_share_chooser
        }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            setType("text/plain")
            putExtra(Intent.EXTRA_SUBJECT, context.getString(subjectRes, BuildConfig.VERSION_NAME))
            putExtra(Intent.EXTRA_TEXT, reportText)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(sendIntent, context.getString(chooserRes))
    }

    fun copyToClipboard(
        context: Context,
        reportText: String,
        reportType: ReportType = ReportType.CRASH
    ) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val labelRes = when (reportType) {
            ReportType.CRASH -> R.string.crash_report_title
            ReportType.FEEDBACK -> R.string.feedback_title
        }
        val clip = ClipData.newPlainText(context.getString(labelRes), reportText)
        clipboard.setPrimaryClip(clip)
    }

    private fun buildReport(context: Context, thread: Thread, throwable: Throwable): String {
        return buildString {
            appendDeviceSummary(context)
            lastScreenName?.takeIf { it.isNotBlank() }?.let { screen ->
                appendLine("Screen: $screen")
            }
            appendLine("Thread: ${thread.name}")
            appendLine()
            append(Log.getStackTraceString(throwable))
        }
    }

    private fun StringBuilder.appendDeviceSummary(context: Context) {
        val (versionName, versionCode) = try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            (pi.versionName ?: BuildConfig.VERSION_NAME) to pi.longVersionCode
        } catch (_: PackageManager.NameNotFoundException) {
            BuildConfig.VERSION_NAME to BuildConfig.VERSION_CODE.toLong()
        }

        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())
        appendLine("App: MyAndroidTools $versionName ($versionCode)")
        appendLine("Time: $time")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
    }

    private suspend fun buildChannelStatus(context: Context, channel: Int): String {
        return when (channel) {
            BaseActivity.PM_CHANNEL_SHIZUKU -> {
                val binderAlive = try {
                    Shizuku.pingBinder()
                } catch (_: Throwable) {
                    false
                }
                val permGranted = if (binderAlive) {
                    try {
                        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                    } catch (_: Throwable) {
                        false
                    }
                } else {
                    false
                }
                val installed = if (!binderAlive) {
                    try {
                        ShizukuUtil.isShizukuInstalled(context.packageManager)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        false
                    }
                } else {
                    true
                }
                "Shizuku (installed=$installed, binder=$binderAlive, permission=$permGranted)"
            }
            BaseActivity.PM_CHANNEL_IFW -> {
                val root = Shell.isAppGrantedRoot()
                "IFW (root=${root ?: "not_checked"})"
            }
            else -> {
                val root = Shell.isAppGrantedRoot()
                "Root (root=${root ?: "not_checked"})"
            }
        }
    }
}
