package myandroidtools.next.helper

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.TrafficStats
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import myandroidtools.next.BuildConfig
import myandroidtools.next.R
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Хранение, форматирование и отправка локальных отчётов о сбоях.
 * Работает без сторонних SDK и фоновой телеметрии: отправка происходит только по действию пользователя.
 */
object CrashReportHelper {
    private const val TAG = "CrashReportHelper"
    private const val CRASH_DIR = "crashes"
    private const val PENDING_CRASH_FILE = "pending_crash.txt"
    private const val LAST_CRASH_FILE = "last_crash.txt"
    private const val SHARE_DIR = "logs"
    private const val SHARE_FILE = "crash_report.txt"
    private const val WEB3FORMS_URL = "https://api.web3forms.com/submit"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 25_000

    @Volatile
    var lastScreenName: String? = null

    fun isRemoteSubmitEnabled(): Boolean = BuildConfig.WEB3FORMS_ACCESS_KEY.isNotBlank()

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

    suspend fun readPendingCrash(context: Context): String? = withContext(Dispatchers.IO) {
        try {
            val file = File(File(context.filesDir, CRASH_DIR), PENDING_CRASH_FILE)
            if (!file.exists() || !file.isFile) return@withContext null
            file.readText(Charsets.UTF_8).takeIf { it.isNotBlank() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read pending crash", e)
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
     * Отправляет отчёт через Web3Forms API (`BuildConfig.WEB3FORMS_ACCESS_KEY`).
     */
    suspend fun sendToRemote(reportText: String): Result<Unit> = withContext(Dispatchers.IO) {
        val accessKey = BuildConfig.WEB3FORMS_ACCESS_KEY.trim()
        if (accessKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("WEB3FORMS_ACCESS_KEY is empty"))
        }

        var conn: HttpURLConnection? = null
        TrafficStats.setThreadStatsTag(0xC8A5)
        try {
            val payload = JSONObject().apply {
                put("access_key", accessKey)
                put("subject", "MyAndroidTools crash v${BuildConfig.VERSION_NAME}")
                put("from_name", "MyAndroidTools")
                put("app_version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                put("device", "${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                put("report", reportText)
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
            Log.e(TAG, "Failed to send crash report", e)
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun createShareIntent(context: Context, reportText: String): Intent = withContext(Dispatchers.IO) {
        val shareDir = File(context.cacheDir, SHARE_DIR)
        if (!shareDir.exists()) {
            shareDir.mkdirs()
        }
        val file = File(shareDir, SHARE_FILE)
        file.writeText(reportText, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            file
        )
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.crash_report_share_subject, BuildConfig.VERSION_NAME))
            putExtra(Intent.EXTRA_TEXT, reportText)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(sendIntent, context.getString(R.string.crash_report_share_chooser))
    }

    fun copyToClipboard(context: Context, reportText: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText(context.getString(R.string.crash_report_title), reportText)
        clipboard.setPrimaryClip(clip)
    }

    private fun buildReport(context: Context, thread: Thread, throwable: Throwable): String {
        val (versionName, versionCode) = try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            (pi.versionName ?: BuildConfig.VERSION_NAME) to pi.longVersionCode
        } catch (_: PackageManager.NameNotFoundException) {
            BuildConfig.VERSION_NAME to BuildConfig.VERSION_CODE.toLong()
        }

        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())
        return buildString {
            appendLine("App: MyAndroidTools $versionName ($versionCode)")
            appendLine("Time: $time")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
            lastScreenName?.takeIf { it.isNotBlank() }?.let { screen ->
                appendLine("Screen: $screen")
            }
            appendLine("Thread: ${thread.name}")
            appendLine()
            append(Log.getStackTraceString(throwable))
        }
    }
}
