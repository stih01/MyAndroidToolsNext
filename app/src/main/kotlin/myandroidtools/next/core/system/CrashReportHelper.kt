package myandroidtools.next.core.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.TrafficStats
import android.net.Uri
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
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
    private const val SHARE_SCREENSHOT_FILE = "feedback_screenshot.jpg"
    private const val REPORT_LOG_PATH = "/api/log"
    private const val REPORT_SCREENSHOT_PATH = "/api/screenshot"
    private const val HEADER_REPORT_TOKEN = "X-Report-Token"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 25_000
    private const val MAX_SCREENSHOT_DIM_PX = 1600
    private const val MAX_SCREENSHOT_BYTES = 5 * 1024 * 1024
    private const val SCREENSHOT_JPEG_QUALITY = 80
    private const val SCREENSHOT_JPEG_FALLBACK_QUALITY = 60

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

    fun isRemoteSubmitEnabled(): Boolean = BuildConfig.REPORT_BASE_URL.isNotBlank()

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
        val accent = ThemeHelper.getAccent().key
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
     * Отправляет текстовый отчёт на свой VPS (`POST {REPORT_BASE_URL}/api/log`).
     * При успехе возвращает `id` отчёта для привязки скриншота.
     */
    suspend fun sendToRemote(
        reportText: String,
        reportType: ReportType = ReportType.CRASH
    ): Result<String> = withContext(Dispatchers.IO) {
        val baseUrl = BuildConfig.REPORT_BASE_URL.trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("REPORT_BASE_URL is empty"))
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
            val hasDeviceSummary = boundedReport.contains("App: MyAndroidTools")
            val bodyText = buildString {
                appendLine("Type: $typeLabel")
                if (!hasDeviceSummary) {
                    appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                }
                appendLine()
                append(boundedReport)
            }

            conn = (URL("$baseUrl$REPORT_LOG_PATH").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "text/plain; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "MyAndroidTools/${BuildConfig.VERSION_NAME} (Android)")
                val token = BuildConfig.REPORT_API_TOKEN.trim()
                if (token.isNotEmpty()) {
                    setRequestProperty(HEADER_REPORT_TOKEN, token)
                }
            }

            conn.outputStream.use { os ->
                os.write(bodyText.toByteArray(Charsets.UTF_8))
            }

            val code = conn.responseCode
            val body = try {
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            } catch (_: Exception) {
                ""
            }

            if (code !in 200..299) {
                Log.e(TAG, "Report submit failed: HTTP $code: $body")
                return@withContext Result.failure(IllegalStateException("HTTP $code: $body"))
            }
            val json = try { JSONObject(body) } catch (_: Exception) { null }
            if (json == null || !json.optBoolean("ok", false)) {
                Log.e(TAG, "Report submit rejected: $body")
                return@withContext Result.failure(IllegalStateException("Rejected: $body"))
            }
            val reportId = json.optString("id", "").trim()
            if (reportId.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("Missing report id"))
            }
            Result.success(reportId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send report ($typeLabel)", e)
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Сжимает выбранный скриншот (до [MAX_SCREENSHOT_DIM_PX] px, JPEG) и загружает его на VPS
     * с привязкой к [reportId] (`POST {REPORT_BASE_URL}/api/screenshot?id=...`).
     */
    suspend fun uploadScreenshot(
        context: Context,
        reportId: String,
        screenshotUri: Uri
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val baseUrl = BuildConfig.REPORT_BASE_URL.trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("REPORT_BASE_URL is empty"))
        }

        val jpegBytes = compressScreenshotToJpeg(context, screenshotUri)
            ?: run {
                Log.e(TAG, "Screenshot upload aborted: failed to read/compress uri=$screenshotUri")
                return@withContext Result.failure(IllegalStateException("Failed to read/compress screenshot"))
            }
        if (jpegBytes.isEmpty()) {
            Log.e(TAG, "Screenshot upload aborted: compressed buffer is empty uri=$screenshotUri")
            return@withContext Result.failure(IllegalStateException("Empty screenshot"))
        }
        if (jpegBytes.size > MAX_SCREENSHOT_BYTES) {
            Log.e(TAG, "Screenshot upload aborted: size=${jpegBytes.size} exceeds $MAX_SCREENSHOT_BYTES")
            return@withContext Result.failure(IllegalStateException("Screenshot exceeds max size"))
        }

        var conn: HttpURLConnection? = null
        TrafficStats.setThreadStatsTag(0xC8A6)
        try {
            val encodedId = URLEncoder.encode(reportId, Charsets.UTF_8.name())
            conn = (URL("$baseUrl$REPORT_SCREENSHOT_PATH?id=$encodedId").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setFixedLengthStreamingMode(jpegBytes.size)
                setRequestProperty("Content-Type", "image/jpeg")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "MyAndroidTools/${BuildConfig.VERSION_NAME} (Android)")
                val token = BuildConfig.REPORT_API_TOKEN.trim()
                if (token.isNotEmpty()) {
                    setRequestProperty(HEADER_REPORT_TOKEN, token)
                }
            }

            conn.outputStream.use { os ->
                os.write(jpegBytes)
            }

            val code = conn.responseCode
            val body = try {
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            } catch (_: Exception) {
                ""
            }

            if (code !in 200..299) {
                Log.e(TAG, "Screenshot upload failed: HTTP $code: $body")
                return@withContext Result.failure(IllegalStateException("HTTP $code: $body"))
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to upload screenshot for $reportId", e)
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun loadScreenshotThumbnail(
        context: Context,
        uri: Uri,
        maxDimPx: Int = 192
    ): Bitmap? = withContext(Dispatchers.IO) {
        try {
            decodeScaledBitmap(context, uri, maxDimPx)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load screenshot thumbnail uri=$uri", e)
            null
        }
    }

    private fun decodeScaledBitmap(context: Context, uri: Uri, maxDimPx: Int): Bitmap? {
        return try {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setOnPartialImageListener { exception ->
                    Log.w(TAG, "Accepting partial image uri=$uri: ${exception.message}")
                    true
                }
                val srcW = info.size.width
                val srcH = info.size.height
                val maxSide = maxOf(srcW, srcH)
                if (maxSide > maxDimPx) {
                    val scale = maxDimPx.toFloat() / maxSide
                    val newW = (srcW * scale).toInt().coerceAtLeast(1)
                    val newH = (srcH * scale).toInt().coerceAtLeast(1)
                    decoder.setTargetSize(newW, newH)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decode bitmap uri=$uri", e)
            null
        }
    }

    private fun compressScreenshotToJpeg(context: Context, uri: Uri): ByteArray? {
        var decoded: Bitmap? = null
        return try {
            decoded = decodeScaledBitmap(context, uri, MAX_SCREENSHOT_DIM_PX) ?: return null
            val out = ByteArrayOutputStream()
            val ok = decoded.compress(Bitmap.CompressFormat.JPEG, SCREENSHOT_JPEG_QUALITY, out)
            if (!ok) {
                Log.e(TAG, "Bitmap.compress returned false for uri=$uri")
                return null
            }
            if (out.size() > MAX_SCREENSHOT_BYTES) {
                out.reset()
                decoded.compress(Bitmap.CompressFormat.JPEG, SCREENSHOT_JPEG_FALLBACK_QUALITY, out)
            }
            out.toByteArray()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to compress screenshot uri=$uri", e)
            null
        } finally {
            decoded?.takeIf { !it.isRecycled }?.recycle()
        }
    }

    suspend fun createShareIntent(
        context: Context,
        reportText: String,
        reportType: ReportType = ReportType.CRASH,
        screenshotUri: Uri? = null
    ): Intent = withContext(Dispatchers.IO) {
        val shareDir = File(context.cacheDir, SHARE_DIR)
        if (!shareDir.exists()) {
            shareDir.mkdirs()
        }
        val subjectRes = when (reportType) {
            ReportType.CRASH -> R.string.crash_report_share_subject
            ReportType.FEEDBACK -> R.string.feedback_share_subject
        }
        val chooserRes = when (reportType) {
            ReportType.CRASH -> R.string.crash_report_share_chooser
            ReportType.FEEDBACK -> R.string.feedback_share_chooser
        }

        val compressedShot = if (screenshotUri != null) {
            compressScreenshotToJpeg(context, screenshotUri)
        } else {
            null
        }

        val sendIntent = if (compressedShot != null) {
            val imgFile = File(shareDir, SHARE_SCREENSHOT_FILE)
            imgFile.writeBytes(compressedShot)
            val imgUri = FileProvider.getUriForFile(
                context,
                "${BuildConfig.APPLICATION_ID}.fileprovider",
                imgFile
            )
            Intent(Intent.ACTION_SEND).apply {
                setType("image/jpeg")
                putExtra(Intent.EXTRA_SUBJECT, context.getString(subjectRes, BuildConfig.VERSION_NAME))
                putExtra(Intent.EXTRA_TEXT, reportText)
                putExtra(Intent.EXTRA_STREAM, imgUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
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
            Intent(Intent.ACTION_SEND).apply {
                setType("text/plain")
                putExtra(Intent.EXTRA_SUBJECT, context.getString(subjectRes, BuildConfig.VERSION_NAME))
                putExtra(Intent.EXTRA_TEXT, reportText)
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        Intent.createChooser(sendIntent, context.getString(chooserRes))
    }

    fun copyToClipboard(
        context: Context,
        reportText: String,
        reportType: ReportType = ReportType.CRASH
    ) {
        val labelRes = when (reportType) {
            ReportType.CRASH -> R.string.crash_report_title
            ReportType.FEEDBACK -> R.string.feedback_title
        }
        UiUtils.copyToClipboard(
            context,
            reportText,
            label = context.getString(labelRes),
            toastRes = null
        )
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
