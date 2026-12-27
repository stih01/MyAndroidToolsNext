package myandroidtools.next.core.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.XmlResourceParser
import android.os.Environment
import android.util.Log
import androidx.annotation.StringRes
import com.topjohnwu.superuser.Shell
import myandroidtools.next.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.privileges.ShizukuUtil
import myandroidtools.next.feature.components.ComponentInspector
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Semaphore

/**
 * Единый менеджер резервирования и восстановления компонентов в новом JSON-формате.
 * Поддерживает каналы PM (Root / Shizuku) и IFW (Root).
 */
object ComponentBackupManager {
    private const val TAG = "ComponentBackupManager"

    const val SCHEMA_VERSION = 1
    const val FILE_EXT = ".json"
    const val BACKUP_DIR_NAME = "MyAndroidTools"
    const val SCOPE_ALL = "all"
    const val SCOPE_APP = "app"

    private const val KEY_VERSION = "version"
    private const val KEY_CREATED_AT = "createdAt"
    private const val KEY_MECHANISM = "mechanism"
    private const val KEY_SCOPE = "scope"
    private const val KEY_TARGET_PACKAGE = "targetPackage"
    private const val KEY_ONLY_3RD = "only3rd"
    private const val KEY_TYPES = "types"
    private const val KEY_COMPONENTS = "components"

    private const val KEY_PACKAGE_NAME = "packageName"
    private const val KEY_CLASS_NAME = "className"
    private const val KEY_TYPE = "type"
    private const val KEY_IS_SYSTEM = "isSystem"
    private const val KEY_STATE = "state"

    private const val PM_CHUNK_SIZE = 80
    private const val MARKER_BEGIN = "__MAT_B__"
    private const val MARKER_END = "__MAT_E__"

    private val componentNotFoundRegex =
        Regex("Component class [^ ]+ does not exist in [^ ]+")

    enum class Mechanism(val key: String) {
        PM("pm"),
        IFW("ifw");

        companion object {
            fun fromKey(key: String?): Mechanism? = entries.firstOrNull { it.key == key }
        }
    }

    enum class ComponentKind(val key: String, val ifwFlag: Int?) {
        SERVICE("service", IfwUtil.COMPONENT_FLAG_SERVICE),
        RECEIVER("receiver", IfwUtil.COMPONENT_FLAG_RECEIVER),
        ACTIVITY("activity", IfwUtil.COMPONENT_FLAG_ACTIVITY),
        PROVIDER("provider", null);

        companion object {
            fun fromKey(key: String?): ComponentKind? = entries.firstOrNull { it.key == key }

            fun fromCheckedArray(checkedItems: BooleanArray?, mechanism: Mechanism): Set<ComponentKind> {
                val result = LinkedHashSet<ComponentKind>()
                val flags = checkedItems ?: booleanArrayOf(true, true, true, true)
                if (flags.getOrElse(0) { false }) result.add(SERVICE)
                if (flags.getOrElse(1) { false }) result.add(RECEIVER)
                if (flags.getOrElse(2) { false }) result.add(ACTIVITY)
                if (mechanism == Mechanism.PM && flags.getOrElse(3) { false }) result.add(PROVIDER)
                return result
            }

            fun allFor(mechanism: Mechanism): Set<ComponentKind> =
                if (mechanism == Mechanism.IFW) {
                    setOf(SERVICE, RECEIVER, ACTIVITY)
                } else {
                    setOf(SERVICE, RECEIVER, ACTIVITY, PROVIDER)
                }
        }
    }

    data class BackupComponent(
        val packageName: String,
        val className: String,
        val type: ComponentKind,
        val isSystem: Boolean,
        val state: Int? = null
    )

    data class BackupDocument(
        val version: Int,
        val createdAt: Long,
        val mechanism: Mechanism,
        val scope: String,
        val targetPackage: String?,
        val only3rd: Boolean,
        val types: Set<ComponentKind>,
        val components: List<BackupComponent>
    )

    data class BackupFileMeta(
        val name: String,
        val path: String,
        val lastModified: Long,
        val size: Long,
        val mechanism: Mechanism,
        val scope: String,
        val targetPackage: String?,
        val count: Int
    )

    sealed class BackupResult {
        data class Success(val path: String, val count: Int) : BackupResult()
        data object Empty : BackupResult()
        data class Error(val errorType: BackupErrorType, val detail: String? = null) : BackupResult()
    }

    enum class BackupErrorType {
        ROOT_UNAVAILABLE,
        EMPTY_TYPES,
        IO_ERROR;

        @StringRes
        fun toMessageRes(): Int = when (this) {
            ROOT_UNAVAILABLE -> R.string.failed_to_gain_root
            EMPTY_TYPES -> R.string.backup_no_types_selected
            IO_ERROR -> R.string.operation_failed
        }
    }

    data class RestoreIssue(
        val packageName: String,
        val className: String,
        val reason: String
    )

    enum class FatalRestoreError {
        INVALID_FILE,
        MECHANISM_MISMATCH,
        ROOT_UNAVAILABLE,
        SHIZUKU_UNAVAILABLE,
        IO_ERROR
    }

    data class RestoreReport(
        val mechanism: Mechanism,
        val enableTarget: Boolean,
        val applied: Int,
        val skipped: Int,
        val issues: List<RestoreIssue>,
        val fatalError: FatalRestoreError? = null,
        val fatalDetail: String? = null
    )

    fun activeMechanism(context: Context): Mechanism =
        if (RootUtil.isPmByIfw(context)) Mechanism.IFW else Mechanism.PM

    fun getBackupDir(): File =
        File(Environment.getExternalStorageDirectory(), BACKUP_DIR_NAME)

    private fun generateBackupFile(targetPackage: String?): File {
        val dir = getBackupDir()
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("Не удалось создать директорию: ${dir.absolutePath}")
        }
        val stamp = SimpleDateFormat("ddMM_HHmmss", Locale.getDefault()).format(Date())
        val baseName = if (targetPackage.isNullOrEmpty()) {
            "backup_$stamp"
        } else {
            val safePkg = targetPackage.replace(Regex("[^A-Za-z0-9._-]"), "_")
            "backup_${safePkg}_$stamp"
        }
        var candidate = File(dir, "$baseName$FILE_EXT")
        var suffix = 1
        while (candidate.exists()) {
            candidate = File(dir, "${baseName}_$suffix$FILE_EXT")
            suffix++
        }
        return candidate
    }

    /**
     * Создаёт JSON-резервную копию отключённых/заблокированных компонентов для активного канала.
     * Если подходящих компонентов нет, файл не создаётся и возвращается [BackupResult.Empty].
     */
    suspend fun createBackup(
        context: Context,
        types: Set<ComponentKind>,
        only3rd: Boolean,
        targetPackage: String? = null
    ): BackupResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val mechanism = activeMechanism(appContext)
        val effectiveTypes = if (mechanism == Mechanism.IFW) {
            types.filterTo(LinkedHashSet()) { it != ComponentKind.PROVIDER }
        } else {
            types.toCollection(LinkedHashSet())
        }
        if (effectiveTypes.isEmpty()) {
            return@withContext BackupResult.Error(BackupErrorType.EMPTY_TYPES)
        }

        val components = when (mechanism) {
            Mechanism.PM -> collectPmDisabled(appContext, effectiveTypes, only3rd, targetPackage)
            Mechanism.IFW -> {
                val ifwResult = collectIfwBlocked(appContext, effectiveTypes, only3rd, targetPackage)
                when (ifwResult) {
                    is IfwCollectResult.Error -> return@withContext ifwResult.error
                    is IfwCollectResult.Ok -> ifwResult.items
                }
            }
        }

        if (components.isEmpty()) {
            return@withContext BackupResult.Empty
        }

        val sorted = components.sortedWith(
            compareBy<BackupComponent>({ it.packageName }, { it.type.ordinal }, { it.className })
        )
        val doc = BackupDocument(
            version = SCHEMA_VERSION,
            createdAt = System.currentTimeMillis(),
            mechanism = mechanism,
            scope = if (targetPackage.isNullOrEmpty()) SCOPE_ALL else SCOPE_APP,
            targetPackage = targetPackage,
            only3rd = only3rd && targetPackage.isNullOrEmpty(),
            types = effectiveTypes,
            components = sorted
        )

        try {
            val file = generateBackupFile(targetPackage)
            writeDocumentAtomic(file, doc)
            BackupResult.Success(file.absolutePath, sorted.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "createBackup write failed", e)
            BackupResult.Error(BackupErrorType.IO_ERROR, e.message)
        }
    }

    private suspend fun collectPmDisabled(
        context: Context,
        types: Set<ComponentKind>,
        only3rd: Boolean,
        targetPackage: String?
    ): List<BackupComponent> {
        val pm = context.packageManager
        val appInfos = if (!targetPackage.isNullOrEmpty()) {
            try {
                listOf(pm.getApplicationInfo(targetPackage, 0))
            } catch (_: PackageManager.NameNotFoundException) {
                emptyList()
            }
        } else {
            pm.getInstalledApplications(0).filterNotNull().filter { info ->
                !(only3rd && (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
            }
        }

        if (appInfos.isEmpty()) return emptyList()

        val maxConcurrency = (Runtime.getRuntime().availableProcessors() + 1).coerceAtLeast(2)
        val collected = coroutineScope {
            val semaphore = Semaphore(maxConcurrency)
            appInfos.map { info ->
                async(Dispatchers.IO) {
                    semaphore.acquire()
                    try {
                        collectPmDisabledForApp(context, pm, info, types)
                    } finally {
                        semaphore.release()
                    }
                }
            }.awaitAll()
        }

        val dedup = LinkedHashMap<String, BackupComponent>()
        for (list in collected) {
            for (item in list) {
                dedup["${item.packageName}/${item.className}#${item.type.key}"] = item
            }
        }
        return dedup.values.toList()
    }

    private fun collectPmDisabledForApp(
        context: Context,
        pm: PackageManager,
        aInfo: ApplicationInfo,
        types: Set<ComponentKind>
    ): List<BackupComponent> {
        val result = ArrayList<BackupComponent>()
        val isSystem = (aInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        try {
            ComponentInspector.openManifestXml(context, aInfo.packageName, aInfo.sourceDir)?.use { handle ->
                val parser = handle.parser
                val resources = handle.resources
                var eventType: Int
                while (parser.next().also { eventType = it } != XmlResourceParser.END_DOCUMENT) {
                    if (eventType != XmlResourceParser.START_TAG) continue
                    val kind = when (parser.name) {
                        "service" -> ComponentKind.SERVICE
                        "receiver" -> ComponentKind.RECEIVER
                        "activity", "activity-alias" -> ComponentKind.ACTIVITY
                        "provider" -> ComponentKind.PROVIDER
                        else -> null
                    } ?: continue
                    if (kind !in types) continue

                    val rawName = ComponentInspector.getAttributeValueByName(parser, resources, "name")
                        ?: continue
                    val className = ComponentInspector.normalizeClassName(aInfo.packageName, rawName)
                    val state = try {
                        pm.getComponentEnabledSetting(ComponentName(aInfo.packageName, className))
                    } catch (_: Exception) {
                        continue
                    }
                    // Только явно отключённые (DISABLED, DISABLED_USER, DISABLED_UNTIL_USED).
                    // DEFAULT (в т.ч. android:enabled="false" в манифесте) игнорируем.
                    if (state > PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                        result.add(
                            BackupComponent(
                                packageName = aInfo.packageName,
                                className = className,
                                type = kind,
                                isSystem = isSystem,
                                state = state
                            )
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "collectPmDisabledForApp skipped ${aInfo.packageName}: ${e.message}")
        }
        return result
    }

    private sealed class IfwCollectResult {
        data class Ok(val items: List<BackupComponent>) : IfwCollectResult()
        data class Error(val error: BackupResult.Error) : IfwCollectResult()
    }

    private fun collectIfwBlocked(
        context: Context,
        types: Set<ComponentKind>,
        only3rd: Boolean,
        targetPackage: String?
    ): IfwCollectResult {
        if (!RootUtil.isRootGrantedOrInit()) {
            return IfwCollectResult.Error(BackupResult.Error(BackupErrorType.ROOT_UNAVAILABLE))
        }
        var mask = 0
        for (kind in types) {
            kind.ifwFlag?.let { mask = mask or it }
        }
        if (mask == 0) {
            return IfwCollectResult.Error(BackupResult.Error(BackupErrorType.EMPTY_TYPES))
        }

        val entry = if (!targetPackage.isNullOrEmpty()) {
            try {
                IfwUtil.loadIfwFileForPkg(
                    context,
                    targetPackage,
                    mask,
                    loadLocalFirst = false,
                    persistLocalCache = false
                )
            } catch (e: Exception) {
                Log.e(TAG, "loadIfwFileForPkg failed for $targetPackage", e)
                return IfwCollectResult.Error(
                    BackupResult.Error(BackupErrorType.IO_ERROR, e.message)
                )
            }
        } else {
            IfwUtil.loadAllIfwSnapshot(context, mask)
        }

        if (entry == null || entry.status < 0) {
            return IfwCollectResult.Error(BackupResult.Error(BackupErrorType.ROOT_UNAVAILABLE))
        }

        val pm = context.packageManager
        val systemCache = HashMap<String, Boolean?>()
        val dedup = LinkedHashMap<String, BackupComponent>()

        fun isSystemPkg(pkg: String): Boolean? = systemCache.getOrPut(pkg) {
            try {
                (pm.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_SYSTEM) != 0
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }

        fun collectMap(kind: ComponentKind, map: Map<String, MutableSet<String?>>) {
            if (kind !in types) return
            for ((pkg, classSet) in map) {
                if (!targetPackage.isNullOrEmpty() && pkg != targetPackage) continue
                val isSysNullable = isSystemPkg(pkg) ?: continue
                if (only3rd && targetPackage.isNullOrEmpty() && isSysNullable) continue
                for (rawCls in classSet) {
                    if (rawCls.isNullOrEmpty()) continue
                    val normalized = ComponentInspector.normalizeClassName(pkg, rawCls)
                    dedup["$pkg/$normalized#${kind.key}"] = BackupComponent(
                        packageName = pkg,
                        className = normalized,
                        type = kind,
                        isSystem = isSysNullable,
                        state = null
                    )
                }
            }
        }

        collectMap(ComponentKind.SERVICE, entry.serviceMap)
        collectMap(ComponentKind.RECEIVER, entry.receiverMap)
        collectMap(ComponentKind.ACTIVITY, entry.activityMap)
        return IfwCollectResult.Ok(dedup.values.toList())
    }

    /** Читает и валидирует список JSON-бэкапов для указанного механизма. */
    fun listBackupFiles(expectedMechanism: Mechanism): List<BackupFileMeta> {
        val dir = getBackupDir()
        val files = dir.listFiles { file ->
            file.isFile && file.name.endsWith(FILE_EXT, ignoreCase = true)
        } ?: return emptyList()

        files.sortByDescending { it.lastModified() }
        val result = ArrayList<BackupFileMeta>(files.size)
        for (file in files) {
            val doc = try {
                readDocument(file)
            } catch (e: Exception) {
                Log.w(TAG, "Skip unreadable backup file ${file.name}: ${e.message}")
                continue
            }
            if (doc.mechanism != expectedMechanism) continue
            result.add(
                BackupFileMeta(
                    name = file.name,
                    path = file.absolutePath,
                    lastModified = file.lastModified(),
                    size = file.length(),
                    mechanism = doc.mechanism,
                    scope = doc.scope,
                    targetPackage = doc.targetPackage,
                    count = doc.components.size
                )
            )
        }
        return result
    }

    /** Загружает и проверяет JSON-документ резервной копии. */
    @Throws(Exception::class)
    fun readDocument(file: File): BackupDocument {
        val text = file.readText(Charsets.UTF_8)
        val root = JSONObject(text)
        val version = root.optInt(KEY_VERSION, -1)
        if (version != SCHEMA_VERSION) {
            throw IllegalArgumentException("Unsupported backup version: $version")
        }
        val mechanism = Mechanism.fromKey(root.optString(KEY_MECHANISM, ""))
            ?: throw IllegalArgumentException("Unknown backup mechanism")
        val createdAt = root.optLong(KEY_CREATED_AT, file.lastModified())
        val scope = root.optString(KEY_SCOPE, SCOPE_ALL)
        val targetPackage = root.optString(KEY_TARGET_PACKAGE, "").takeIf { it.isNotEmpty() }
        val only3rd = root.optBoolean(KEY_ONLY_3RD, false)

        val types = LinkedHashSet<ComponentKind>()
        val typesArray = root.optJSONArray(KEY_TYPES)
        if (typesArray != null) {
            for (i in 0 until typesArray.length()) {
                ComponentKind.fromKey(typesArray.optString(i))?.let { types.add(it) }
            }
        }

        val components = ArrayList<BackupComponent>()
        val compArray = root.optJSONArray(KEY_COMPONENTS) ?: JSONArray()
        for (i in 0 until compArray.length()) {
            val obj = compArray.optJSONObject(i) ?: continue
            val pkg = obj.optString(KEY_PACKAGE_NAME, "").trim()
            val rawCls = obj.optString(KEY_CLASS_NAME, "").trim()
            val kind = ComponentKind.fromKey(obj.optString(KEY_TYPE, ""))
            if (pkg.isEmpty() || rawCls.isEmpty() || kind == null) continue
            val isSystem = obj.optBoolean(KEY_IS_SYSTEM, false)
            val state = if (obj.has(KEY_STATE) && !obj.isNull(KEY_STATE)) {
                obj.optInt(KEY_STATE)
            } else {
                null
            }
            components.add(
                BackupComponent(
                    packageName = pkg,
                    className = ComponentInspector.normalizeClassName(pkg, rawCls),
                    type = kind,
                    isSystem = isSystem,
                    state = state
                )
            )
        }

        return BackupDocument(
            version = version,
            createdAt = createdAt,
            mechanism = mechanism,
            scope = scope,
            targetPackage = targetPackage,
            only3rd = only3rd,
            types = types,
            components = components
        )
    }

    /** Атомарно сохраняет JSON-документ через временный `.tmp`-файл. */
    @Throws(IOException::class)
    fun writeDocumentAtomic(destFile: File, document: BackupDocument) {
        val parent = destFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Failed to create dir: ${parent.absolutePath}")
        }
        val json = JSONObject().apply {
            put(KEY_VERSION, document.version)
            put(KEY_CREATED_AT, document.createdAt)
            put(KEY_MECHANISM, document.mechanism.key)
            put(KEY_SCOPE, document.scope)
            if (!document.targetPackage.isNullOrEmpty()) {
                put(KEY_TARGET_PACKAGE, document.targetPackage)
            } else {
                put(KEY_TARGET_PACKAGE, JSONObject.NULL)
            }
            put(KEY_ONLY_3RD, document.only3rd)
            put(KEY_TYPES, JSONArray().apply {
                document.types.forEach { put(it.key) }
            })
            put(KEY_COMPONENTS, JSONArray().apply {
                document.components.forEach { comp ->
                    put(JSONObject().apply {
                        put(KEY_PACKAGE_NAME, comp.packageName)
                        put(KEY_CLASS_NAME, comp.className)
                        put(KEY_TYPE, comp.type.key)
                        put(KEY_IS_SYSTEM, comp.isSystem)
                        if (comp.state != null) {
                            put(KEY_STATE, comp.state)
                        }
                    })
                }
            })
        }

        val tmpFile = File(parent ?: destFile.absoluteFile.parentFile, "${destFile.name}.tmp")
        try {
            tmpFile.writeText(json.toString(2), Charsets.UTF_8)
            if (destFile.exists() && !destFile.delete()) {
                Log.w(TAG, "Could not delete existing file before rename: ${destFile.absolutePath}")
            }
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
            }
        } finally {
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
        }
    }

    /**
     * Восстанавливает резервную копию строго через активный канал приложения.
     * Возвращает подробный отчёт по применённым, пропущенным и ошибочным компонентам.
     */
    suspend fun restoreBackup(
        context: Context,
        filePath: String,
        enableTarget: Boolean,
        reasonProvider: (ReasonKey, String?) -> String
    ): RestoreReport = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val expectedMechanism = activeMechanism(appContext)
        val doc = try {
            readDocument(File(filePath))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "restoreBackup read failed", e)
            return@withContext RestoreReport(
                mechanism = expectedMechanism,
                enableTarget = enableTarget,
                applied = 0,
                skipped = 0,
                issues = emptyList(),
                fatalError = FatalRestoreError.INVALID_FILE,
                fatalDetail = e.message
            )
        }

        if (doc.mechanism != expectedMechanism) {
            return@withContext RestoreReport(
                mechanism = doc.mechanism,
                enableTarget = enableTarget,
                applied = 0,
                skipped = 0,
                issues = emptyList(),
                fatalError = FatalRestoreError.MECHANISM_MISMATCH
            )
        }

        when (doc.mechanism) {
            Mechanism.PM -> restorePm(appContext, doc.components, enableTarget, reasonProvider)
            Mechanism.IFW -> restoreIfwMerge(appContext, doc.components, enableTarget, reasonProvider)
        }
    }

    enum class ReasonKey {
        APP_NOT_INSTALLED,
        COMPONENT_NOT_FOUND,
        IFW_READ_FAILED,
        IFW_WRITE_FAILED,
        PROVIDER_UNSUPPORTED_IN_IFW,
        COMMAND_FAILED,
        CHANNEL_FAILED
    }

    private fun restorePm(
        context: Context,
        components: List<BackupComponent>,
        enableTarget: Boolean,
        reasonProvider: (ReasonKey, String?) -> String
    ): RestoreReport {
        val useShizuku = RootUtil.isPmByShizuku(context)
        if (useShizuku) {
            if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                return RestoreReport(
                    mechanism = Mechanism.PM,
                    enableTarget = enableTarget,
                    applied = 0,
                    skipped = 0,
                    issues = emptyList(),
                    fatalError = FatalRestoreError.SHIZUKU_UNAVAILABLE
                )
            }
        } else {
            if (!RootUtil.isRootGrantedOrInit()) {
                return RestoreReport(
                    mechanism = Mechanism.PM,
                    enableTarget = enableTarget,
                    applied = 0,
                    skipped = 0,
                    issues = emptyList(),
                    fatalError = FatalRestoreError.ROOT_UNAVAILABLE
                )
            }
        }

        val pm = context.packageManager
        val installedCache = HashMap<String, Boolean>()
        val manifestEnabledCache = HashMap<String, Map<String, Boolean>>()
        val wasEnabledByKey = HashMap<String, Boolean>()
        val pending = ArrayList<BackupComponent>()
        val issues = ArrayList<RestoreIssue>()
        var skipped = 0

        fun isAppInstalled(pkg: String): Boolean = installedCache.getOrPut(pkg) {
            try {
                pm.getApplicationInfo(pkg, 0)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }

        fun getManifestEnabled(pkg: String, cls: String): Boolean? {
            val map = manifestEnabledCache.getOrPut(pkg) {
                ComponentInspector.getComponentModels(context, pkg, 4, sort = false)
                    .filterNotNull()
                    .associate { it.className.orEmpty() to it.enabledInManifest }
            }
            return map[cls]
        }

        for (comp in components) {
            if (!isAppInstalled(comp.packageName)) {
                issues.add(
                    RestoreIssue(
                        comp.packageName,
                        comp.className,
                        reasonProvider(ReasonKey.APP_NOT_INSTALLED, null)
                    )
                )
                continue
            }
            val currentState = try {
                pm.getComponentEnabledSetting(ComponentName(comp.packageName, comp.className))
            } catch (e: Exception) {
                issues.add(
                    RestoreIssue(
                        comp.packageName,
                        comp.className,
                        reasonProvider(ReasonKey.COMMAND_FAILED, e.message)
                    )
                )
                continue
            }

            if (!enableTarget && currentState > PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                skipped++
                continue
            }
            if (enableTarget) {
                if (currentState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                    skipped++
                    continue
                }
                if (currentState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
                    val manifestEnabled = getManifestEnabled(comp.packageName, comp.className)
                    if (manifestEnabled == true) {
                        skipped++
                        continue
                    }
                }
            }
            wasEnabledByKey["${comp.packageName}/${comp.className}"] =
                (currentState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
            pending.add(comp)
        }

        var applied = 0
        val manualUpdates = ArrayList<ManualEnableStore.Update>()
        val actionWord = if (enableTarget) "enable" else "disable"
        val chunks = pending.chunked(PM_CHUNK_SIZE)

        for (chunk in chunks) {
            val script = buildString {
                chunk.forEachIndexed { idx, comp ->
                    val componentArg = RootUtil.quoteSh("${comp.packageName}/${comp.className}")
                    append("echo ").append(MARKER_BEGIN).append(' ').append(idx).append('\n')
                    append("pm ").append(actionWord).append(' ').append(componentArg).append(" 2>&1\n")
                    append("echo ").append(MARKER_END).append(' ').append(idx).append(" ${'$'}?\n")
                }
            }

            val outputLines: List<String?>? = if (useShizuku) {
                val res = ShizukuUtil.runShizukuCommandForFullResult(script)
                res?.let { it.out + it.err }
            } else {
                val res = Shell.cmd(script).exec()
                if (!res.isSuccess && Shell.getCachedShell()?.isAlive != true) {
                    RootUtil.refreshRootAccess(force = true)
                    null
                } else {
                    res.out + res.err
                }
            }

            if (outputLines == null) {
                val reason = reasonProvider(ReasonKey.CHANNEL_FAILED, null)
                chunk.forEach { comp ->
                    issues.add(RestoreIssue(comp.packageName, comp.className, reason))
                }
                continue
            }

            val parsed = parseBatchOutput(outputLines)
            chunk.forEachIndexed { idx, comp ->
                val cmdResult = parsed[idx]
                if (cmdResult == null) {
                    issues.add(
                        RestoreIssue(
                            comp.packageName,
                            comp.className,
                            reasonProvider(ReasonKey.CHANNEL_FAILED, null)
                        )
                    )
                } else if (cmdResult.exitCode == 0) {
                    applied++
                    val manifestEnabled =
                        getManifestEnabled(comp.packageName, comp.className) ?: true
                    val wasEnabled =
                        wasEnabledByKey["${comp.packageName}/${comp.className}"] == true
                    manualUpdates.add(
                        ManualEnableStore.Update(
                            comp.packageName,
                            comp.className,
                            enableTarget,
                            manifestEnabled,
                            wasEnabled
                        )
                    )
                } else {
                    val detail = cmdResult.output.firstOrNull { it.isNotBlank() }?.trim()
                    val reason = if (cmdResult.output.any { componentNotFoundRegex.containsMatchIn(it) }) {
                        reasonProvider(ReasonKey.COMPONENT_NOT_FOUND, null)
                    } else {
                        reasonProvider(ReasonKey.COMMAND_FAILED, detail)
                    }
                    issues.add(RestoreIssue(comp.packageName, comp.className, reason))
                }
            }
        }

        if (manualUpdates.isNotEmpty()) {
            ManualEnableStore.applyUpdates(manualUpdates)
        }

        return RestoreReport(
            mechanism = Mechanism.PM,
            enableTarget = enableTarget,
            applied = applied,
            skipped = skipped,
            issues = issues
        )
    }

    private data class BatchItemResult(
        val exitCode: Int,
        val output: List<String>
    )

    private fun parseBatchOutput(lines: List<String?>): Map<Int, BatchItemResult> {
        val result = HashMap<Int, BatchItemResult>()
        var currentIdx: Int? = null
        val buffer = ArrayList<String>()

        for (raw in lines) {
            val line = raw ?: continue
            if (line.startsWith("$MARKER_BEGIN ")) {
                currentIdx = line.substring(MARKER_BEGIN.length + 1).trim().toIntOrNull()
                buffer.clear()
                continue
            }
            if (line.startsWith("$MARKER_END ")) {
                val parts = line.substring(MARKER_END.length + 1).trim().split(' ')
                val idx = parts.getOrNull(0)?.toIntOrNull()
                val exitCode = parts.getOrNull(1)?.toIntOrNull() ?: 1
                if (idx != null) {
                    result[idx] = BatchItemResult(exitCode, ArrayList(buffer))
                }
                currentIdx = null
                buffer.clear()
                continue
            }
            if (currentIdx != null) {
                buffer.add(line)
            }
        }
        return result
    }

    private fun restoreIfwMerge(
        context: Context,
        components: List<BackupComponent>,
        enableTarget: Boolean,
        reasonProvider: (ReasonKey, String?) -> String
    ): RestoreReport {
        if (!RootUtil.isRootGrantedOrInit()) {
            return RestoreReport(
                mechanism = Mechanism.IFW,
                enableTarget = enableTarget,
                applied = 0,
                skipped = 0,
                issues = emptyList(),
                fatalError = FatalRestoreError.ROOT_UNAVAILABLE
            )
        }

        val pm = context.packageManager
        val issues = ArrayList<RestoreIssue>()
        var applied = 0
        var skipped = 0

        val grouped = components.groupBy { it.packageName }
        for ((pkg, pkgComponents) in grouped) {
            val isInstalled = try {
                pm.getApplicationInfo(pkg, 0)
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }

            // При блокировке пропускаем удалённые приложения с отчётом.
            // При разблокировке чистим правила даже если пакет уже удалён.
            if (!enableTarget && !isInstalled) {
                val reason = reasonProvider(ReasonKey.APP_NOT_INSTALLED, null)
                pkgComponents.forEach { comp ->
                    issues.add(RestoreIssue(comp.packageName, comp.className, reason))
                }
                continue
            }

            val ifwEntry = try {
                IfwUtil.loadIfwFileForPkg(
                    context,
                    pkg,
                    IfwUtil.COMPONENT_FLAG_ALL,
                    loadLocalFirst = false,
                    persistLocalCache = false
                )
            } catch (e: Exception) {
                Log.e(TAG, "loadIfwFileForPkg failed for $pkg", e)
                IfwUtil.IfwEntry.ROOT_ERROR
            }

            if (ifwEntry === IfwUtil.IfwEntry.ROOT_ERROR) {
                val reason = reasonProvider(ReasonKey.IFW_READ_FAILED, null)
                pkgComponents.forEach { comp ->
                    issues.add(RestoreIssue(comp.packageName, comp.className, reason))
                }
                continue
            }

            val pendingForPkg = ArrayList<BackupComponent>()
            var changed = false
            for (comp in pkgComponents) {
                val targetMap = when (comp.type) {
                    ComponentKind.SERVICE -> ifwEntry.serviceMap
                    ComponentKind.RECEIVER -> ifwEntry.receiverMap
                    ComponentKind.ACTIVITY -> ifwEntry.activityMap
                    ComponentKind.PROVIDER -> {
                        issues.add(
                            RestoreIssue(
                                comp.packageName,
                                comp.className,
                                reasonProvider(ReasonKey.PROVIDER_UNSUPPORTED_IN_IFW, null)
                            )
                        )
                        continue
                    }
                }

                val set = targetMap[pkg]
                if (!enableTarget) {
                    val workingSet = set ?: HashSet<String?>().also { targetMap[pkg] = it }
                    if (workingSet.add(comp.className)) {
                        changed = true
                        pendingForPkg.add(comp)
                    } else {
                        skipped++
                    }
                } else {
                    if (set != null && set.remove(comp.className)) {
                        if (set.isEmpty()) {
                            targetMap.remove(pkg)
                        }
                        changed = true
                        pendingForPkg.add(comp)
                    } else {
                        skipped++
                    }
                }
            }

            if (changed) {
                val saved = IfwUtil.savePackageIfwEntry(context, pkg, ifwEntry)
                if (saved) {
                    applied += pendingForPkg.size
                } else {
                    val reason = reasonProvider(ReasonKey.IFW_WRITE_FAILED, null)
                    pendingForPkg.forEach { comp ->
                        issues.add(RestoreIssue(comp.packageName, comp.className, reason))
                    }
                }
            }
        }

        return RestoreReport(
            mechanism = Mechanism.IFW,
            enableTarget = enableTarget,
            applied = applied,
            skipped = skipped,
            issues = issues
        )
    }
}
