package myandroidtools.next.core.system

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.TrafficStats
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import myandroidtools.next.BuildConfig
import myandroidtools.next.MatApp
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Проверка наличия новой версии через лёгкий статический JSON-манифест
 * (URL настраивается через `BuildConfig.UPDATE_MANIFEST_URL` из `local.properties`).
 */
object UpdateCheckerHelper {
    data class UpdateInfo(
        val version: String,
        val url: String,
        val changelogRu: String,
        val changelogEn: String
    ) {
        fun localizedChangelog(context: Context): String {
            val lang = context.resources.configuration.locales.get(0)?.language
                ?: Locale.getDefault().language
            val primary = if (lang.equals("ru", ignoreCase = true)) changelogRu else changelogEn
            val fallback = if (lang.equals("ru", ignoreCase = true)) changelogEn else changelogRu
            return primary.ifBlank { fallback }
        }
    }

    sealed interface UpdateCheckResult {
        data object Disabled : UpdateCheckResult
        data class UpdateAvailable(val info: UpdateInfo) : UpdateCheckResult
        data object UpToDate : UpdateCheckResult
        data class Error(val reason: String) : UpdateCheckResult
    }

    sealed interface UpdateIndicatorState {
        data object None : UpdateIndicatorState
        data object Checking : UpdateIndicatorState
        data object UpToDate : UpdateIndicatorState
        data class Available(val version: String) : UpdateIndicatorState
    }

    private data class ParsedVersion(
        val core: List<Int>,
        val preRelease: List<String>
    )

    private const val TAG = "UpdateCheckerHelper"
    private const val PREF_LAST_UPDATE_CHECK_MS = "last_update_check_ms"
    private const val PREF_SKIPPED_UPDATE_VERSION = "skipped_update_version"
    private const val PREF_CACHED_UPDATE_STATUS = "cached_update_status"
    private const val PREF_CACHED_UPDATE_VERSION = "cached_update_version"
    private const val STATUS_UP_TO_DATE = "up_to_date"
    private const val STATUS_AVAILABLE = "available"
    private const val AUTO_CHECK_INTERVAL_MS = 2L * 60L * 60L * 1000L
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_MANIFEST_BYTES = 64 * 1024
    private const val MAX_VERSION_CHARS = 32
    private const val MAX_CHANGELOG_CHARS = 4_000

    private val _indicatorState = MutableStateFlow<UpdateIndicatorState>(UpdateIndicatorState.None)
    val indicatorState: StateFlow<UpdateIndicatorState> = _indicatorState.asStateFlow()

    @Volatile
    private var autoCheckedInSession = false

    fun initFromPrefs(
        prefs: SharedPreferences,
        currentVersion: String = BuildConfig.VERSION_NAME
    ) {
        _indicatorState.value = loadCachedState(prefs, currentVersion)
    }

    fun isConfigured(): Boolean = isSafeHttpsUrl(BuildConfig.UPDATE_MANIFEST_URL)

    fun skipVersion(context: Context, version: String) {
        val normalized = normalizeVersion(version)
        if (normalized.isEmpty()) return
        MatApp.getPrefs(context).edit()
            .putString(PREF_SKIPPED_UPDATE_VERSION, normalized)
            .apply()
    }

    fun openDownloadPage(context: Context, url: String): Boolean {
        val trimmed = url.trim()
        if (!isSafeHttpsUrl(trimmed)) return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open update URL", e)
            false
        }
    }

    suspend fun checkForUpdate(
        context: Context,
        manual: Boolean
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val manifestUrl = BuildConfig.UPDATE_MANIFEST_URL.trim()
        if (!isSafeHttpsUrl(manifestUrl)) {
            _indicatorState.value = UpdateIndicatorState.None
            return@withContext UpdateCheckResult.Disabled
        }

        val prefs = MatApp.getPrefs(context)
        val currentVersion = getInstalledVersionName(context)
        val cachedState = loadCachedState(prefs, currentVersion)

        if (!manual) {
            if (autoCheckedInSession) {
                _indicatorState.value = cachedState
                return@withContext UpdateCheckResult.UpToDate
            }
            val now = System.currentTimeMillis()
            val lastCheck = prefs.getLong(PREF_LAST_UPDATE_CHECK_MS, 0L)
            val elapsed = now - lastCheck
            if (lastCheck > 0L && elapsed in 0L until AUTO_CHECK_INTERVAL_MS) {
                autoCheckedInSession = true
                _indicatorState.value = cachedState
                return@withContext UpdateCheckResult.UpToDate
            }
            autoCheckedInSession = true
        }

        val previousState = _indicatorState.value
            .takeUnless { it is UpdateIndicatorState.Checking }
            ?: cachedState
        _indicatorState.value = UpdateIndicatorState.Checking

        val body = try {
            fetchManifestJson(manifestUrl)
        } catch (e: CancellationException) {
            _indicatorState.value = previousState
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Update check failed: ${e.message}")
            _indicatorState.value = previousState
            return@withContext UpdateCheckResult.Error(e.message ?: "Network error")
        }

        val info = parseManifest(body)
        if (info == null) {
            _indicatorState.value = previousState
            return@withContext UpdateCheckResult.Error("Invalid update manifest")
        }

        val nowMs = System.currentTimeMillis()
        if (!isVersionNewer(info.version, currentVersion)) {
            prefs.edit()
                .putLong(PREF_LAST_UPDATE_CHECK_MS, nowMs)
                .putString(PREF_CACHED_UPDATE_STATUS, STATUS_UP_TO_DATE)
                .putString(PREF_CACHED_UPDATE_VERSION, normalizeVersion(currentVersion))
                .apply()
            _indicatorState.value = UpdateIndicatorState.UpToDate
            return@withContext UpdateCheckResult.UpToDate
        }

        prefs.edit()
            .putLong(PREF_LAST_UPDATE_CHECK_MS, nowMs)
            .putString(PREF_CACHED_UPDATE_STATUS, STATUS_AVAILABLE)
            .putString(PREF_CACHED_UPDATE_VERSION, info.version)
            .apply()
        _indicatorState.value = UpdateIndicatorState.Available(info.version)

        if (!manual) {
            val skipped = prefs.getString(PREF_SKIPPED_UPDATE_VERSION, null).orEmpty()
            if (skipped.isNotEmpty() && skipped.equals(normalizeVersion(info.version), ignoreCase = true)) {
                return@withContext UpdateCheckResult.UpToDate
            }
        }

        UpdateCheckResult.UpdateAvailable(info)
    }

    private fun loadCachedState(
        prefs: SharedPreferences,
        currentVersion: String
    ): UpdateIndicatorState {
        val status = prefs.getString(PREF_CACHED_UPDATE_STATUS, null).orEmpty()
        val cachedVersion = normalizeVersion(prefs.getString(PREF_CACHED_UPDATE_VERSION, null).orEmpty())
        return when (status) {
            STATUS_AVAILABLE -> {
                if (cachedVersion.isNotEmpty() && isVersionNewer(cachedVersion, currentVersion)) {
                    UpdateIndicatorState.Available(cachedVersion)
                } else {
                    prefs.edit()
                        .remove(PREF_CACHED_UPDATE_STATUS)
                        .remove(PREF_CACHED_UPDATE_VERSION)
                        .apply()
                    UpdateIndicatorState.None
                }
            }

            STATUS_UP_TO_DATE -> {
                if (cachedVersion.isEmpty() || !isVersionNewer(currentVersion, cachedVersion)) {
                    UpdateIndicatorState.UpToDate
                } else {
                    prefs.edit()
                        .remove(PREF_CACHED_UPDATE_STATUS)
                        .remove(PREF_CACHED_UPDATE_VERSION)
                        .apply()
                    UpdateIndicatorState.None
                }
            }

            else -> UpdateIndicatorState.None
        }
    }

    private fun getInstalledVersionName(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
                ?: BuildConfig.VERSION_NAME
        } catch (_: PackageManager.NameNotFoundException) {
            BuildConfig.VERSION_NAME
        }
    }

    private fun fetchManifestJson(manifestUrl: String): String {
        var conn: HttpURLConnection? = null
        TrafficStats.setThreadStatsTag(0xC8A6)
        try {
            conn = (URL(manifestUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("User-Agent", "MyAndroidTools/${BuildConfig.VERSION_NAME} (Android)")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            if (!conn.url.protocol.equals("https", ignoreCase = true)) {
                throw IllegalStateException("Insecure redirect protocol")
            }
            val declaredLength = conn.contentLengthLong
            if (declaredLength > MAX_MANIFEST_BYTES) {
                throw IllegalStateException("Manifest too large: $declaredLength")
            }
            return conn.inputStream.use { readBoundedUtf8(it, MAX_MANIFEST_BYTES) }
        } finally {
            conn?.disconnect()
        }
    }

    private fun readBoundedUtf8(stream: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw IllegalStateException("Manifest exceeds $maxBytes bytes")
            }
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun parseManifest(raw: String): UpdateInfo? {
        val json = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return null
        }

        val rawVersion = json.optString("version", "").trim().take(MAX_VERSION_CHARS)
        val version = normalizeVersion(rawVersion)
        val url = json.optString("url", "").trim()
        if (version.isEmpty() || !isSafeHttpsUrl(url)) {
            return null
        }

        val genericChangelog = json.optString("changelog", "")
        val changelogRu = cleanText(json.optString("changelog_ru", "").ifBlank { genericChangelog })
        val changelogEn = cleanText(json.optString("changelog_en", "").ifBlank { genericChangelog })

        return UpdateInfo(
            version = version,
            url = url,
            changelogRu = changelogRu,
            changelogEn = changelogEn
        )
    }

    private fun cleanText(raw: String): String {
        val sanitized = CrashReportHelper.sanitizeUserInput(raw)
        return if (sanitized.length > MAX_CHANGELOG_CHARS) {
            sanitized.take(MAX_CHANGELOG_CHARS) + "\n…"
        } else {
            sanitized
        }
    }

    internal fun isVersionNewer(remoteVersion: String, currentVersion: String): Boolean {
        val remote = parseSemVer(remoteVersion) ?: return false
        val current = parseSemVer(currentVersion) ?: return false

        val maxCore = maxOf(remote.core.size, current.core.size)
        for (i in 0 until maxCore) {
            val rSeg = remote.core.getOrElse(i) { 0 }
            val cSeg = current.core.getOrElse(i) { 0 }
            if (rSeg != cSeg) {
                return rSeg > cSeg
            }
        }

        if (remote.preRelease.isEmpty() && current.preRelease.isNotEmpty()) return true
        if (remote.preRelease.isNotEmpty() && current.preRelease.isEmpty()) return false
        if (remote.preRelease.isEmpty() && current.preRelease.isEmpty()) return false

        val minPre = minOf(remote.preRelease.size, current.preRelease.size)
        for (i in 0 until minPre) {
            val rPre = remote.preRelease[i]
            val cPre = current.preRelease[i]
            val rNum = rPre.toIntOrNull()
            val cNum = cPre.toIntOrNull()
            val cmp = when {
                rNum != null && cNum != null -> rNum.compareTo(cNum)
                rNum != null -> -1
                cNum != null -> 1
                else -> rPre.lowercase(Locale.US).compareTo(cPre.lowercase(Locale.US))
            }
            if (cmp != 0) return cmp > 0
        }
        return remote.preRelease.size > current.preRelease.size
    }

    private fun parseSemVer(raw: String): ParsedVersion? {
        val normalized = normalizeVersion(raw).substringBefore('+')
        if (normalized.isEmpty()) return null
        val dashIdx = normalized.indexOf('-')
        val corePart = if (dashIdx >= 0) normalized.substring(0, dashIdx) else normalized
        val prePart = if (dashIdx >= 0) normalized.substring(dashIdx + 1) else ""

        val coreSegments = corePart.split('.')
        val core = ArrayList<Int>(coreSegments.size)
        for (seg in coreSegments) {
            val num = seg.trim().toIntOrNull() ?: return null
            if (num < 0) return null
            core.add(num)
        }
        if (core.isEmpty()) return null

        val pre = if (prePart.isNotEmpty()) {
            prePart.split('.').map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            emptyList()
        }
        return ParsedVersion(core, pre)
    }

    private fun normalizeVersion(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("v", ignoreCase = true)) {
            trimmed.substring(1).trim()
        } else {
            trimmed
        }
    }

    private fun isSafeHttpsUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        val uri = Uri.parse(trimmed)
        return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
    }
}
