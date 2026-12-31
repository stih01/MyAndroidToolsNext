package myandroidtools.next.feature.components

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.text.TextUtils
import android.util.Log
import android.util.LruCache
import androidx.core.database.sqlite.transaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import myandroidtools.next.MatApp
import myandroidtools.next.core.data.DBHelper
import myandroidtools.next.core.data.DBHelper.Companion.getInstance
import myandroidtools.next.core.data.ManualEnableStore
import myandroidtools.next.core.model.AppEntry
import myandroidtools.next.core.model.ComponentModel
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.privileges.ShizukuUtil
import myandroidtools.next.core.system.AppLog
import rikka.shizuku.Shizuku
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.text.Collator
import java.util.regex.Pattern

/**
 * Инспекция установленных пакетов, их компонентов из `AndroidManifest.xml`
 * и запущенных сервисов через `dumpsys activity services`.
 */
object ComponentInspector {
    const val ACTION_SORT_CHANGE: String = "myandroidtools.next.action_sort_change"
    const val ACTION_RECEIVER_FINISH: String = "myandroidtools.next.action_receiver_finish"

    private const val TAG = "ComponentInspector"
    private const val ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android"
    private const val SERVICE_START_MARK = "  * ServiceRecord{"
    private const val SERVICE_START_MARK_APP = "    app="
    private const val COMMAND_GET_RUNNING_SERVICE_FOR_ALL = "dumpsys activity services"
    private const val COMMAND_GET_RUNNING_SERVICE_FOR_SINGLE = "dumpsys activity services %s"

    private val SERVICE_RECORD_PATTERN: Pattern = Pattern.compile("\\w+ \\w+ ([\\w.]+)/(\\S+)")
    private val SERVICE_APP_PATTERN: Pattern =
        Pattern.compile(" +app=ProcessRecord\\{\\w+ (\\d+):\\S+")

    private val addAssetPathMethod: Method by lazy {
        AssetManager::class.java.getMethod("addAssetPath", String::class.java)
    }

    private val assetManagerConstructor: Constructor<AssetManager>? by lazy {
        try {
            AssetManager::class.java.getDeclaredConstructor().apply { isAccessible = true }
        } catch (_: Exception) {
            null
        }
    }

    private fun createStandaloneAssetManager(): AssetManager? {
        return try {
            assetManagerConstructor?.newInstance()
        } catch (_: Exception) {
            null
        }
    }

    /** Открытый бинарный `AndroidManifest.xml` пакета и его [Resources]. */
    class ManifestXmlHandle(
        val parser: XmlResourceParser,
        val resources: Resources,
        private val standaloneAssetManager: AssetManager? = null
    ) : AutoCloseable {
        override fun close() {
            try {
                parser.close()
            } catch (_: Exception) {
            }
            try {
                standaloneAssetManager?.close()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Открывает бинарный `AndroidManifest.xml` указанного пакета через изолированный
     * [AssetManager] (чтобы не копить пакеты и таблицы ресурсов в системном ResourcesManager),
     * с фоллбеком на [Context.createPackageContext], если конструктор недоступен.
     */
    @Suppress("DEPRECATION")
    fun openManifestXml(
        context: Context,
        packageName: String,
        sourceDir: String? = null
    ): ManifestXmlHandle? {
        val apkPath = sourceDir ?: context.packageManager.getApplicationInfo(packageName, 0).sourceDir
        if (apkPath.isNullOrEmpty()) return null
        val standaloneAssets = createStandaloneAssetManager()
        if (standaloneAssets != null) {
            try {
                val cookie = (addAssetPathMethod.invoke(standaloneAssets, apkPath) as? Int) ?: 0
                if (cookie == 0) {
                    standaloneAssets.close()
                    return null
                }
                val parser = standaloneAssets.openXmlResourceParser(cookie, "AndroidManifest.xml")
                val baseRes = context.resources
                val resources = Resources(standaloneAssets, baseRes.displayMetrics, baseRes.configuration)
                return ManifestXmlHandle(parser, resources, standaloneAssets)
            } catch (e: Exception) {
                try {
                    standaloneAssets.close()
                } catch (_: Exception) {
                }
                throw e
            }
        }
        val targetContext = context.createPackageContext(packageName, 0)
        val assetManager = targetContext.assets
        val cookie = (addAssetPathMethod.invoke(assetManager, apkPath) as? Int) ?: 0
        if (cookie == 0) return null
        val parser = assetManager.openXmlResourceParser(cookie, "AndroidManifest.xml")
        return ManifestXmlHandle(parser, targetContext.resources)
    }

    /** Приводит краткое имя компонента из манифеста (`.Foo` / `Foo`) к полному имени класса. */
    fun normalizeClassName(packageName: String, rawClassName: String): String = when {
        rawClassName.startsWith(".") -> packageName + rawClassName
        !rawClassName.contains('.') -> "$packageName.$rawClassName"
        else -> rawClassName
    }

    private class CachedPackageComponents(
        val lastUpdateTime: Long,
        val services: List<ComponentModel>,
        val receivers: List<ComponentModel>,
        val activities: List<ComponentModel>,
        val providers: List<ComponentModel>
    ) {
        fun forType(componentType: Int): List<ComponentModel> = when (componentType) {
            0 -> services
            1 -> receivers
            2 -> activities
            3 -> providers
            4 -> ArrayList<ComponentModel>(
                services.size + receivers.size + activities.size + providers.size
            ).apply {
                addAll(services)
                addAll(receivers)
                addAll(activities)
                addAll(providers)
            }
            else -> emptyList()
        }
    }

    private const val MAX_MANIFEST_CACHE_ENTRIES = 256

    // Потокобезопасный ограниченный LRU-кэш распарсенных компонентов по packageName
    // с проверкой lastUpdateTime. Хранит только статическую структуру манифеста;
    // enabled/isIfwed всегда читаются свежими.
    private val manifestCache = LruCache<String, CachedPackageComponents>(MAX_MANIFEST_CACHE_ENTRIES)

    internal val scanConcurrency: Int by lazy {
        Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
    }

    /** Сбрасывает кэш компонентов для указанного пакета (при установке/обновлении). */
    fun invalidatePackageCache(packageName: String?) {
        if (!packageName.isNullOrEmpty()) {
            manifestCache.remove(packageName)
        }
    }

    /** Сокращает или сбрасывает кэш манифестов по сигналу системы о памяти. */
    fun trimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                manifestCache.evictAll()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                manifestCache.trimToSize(MAX_MANIFEST_CACHE_ENTRIES / 2)
            }
        }
    }

    /** Полностью очищает кэш манифестов. */
    fun clearCache() {
        manifestCache.evictAll()
    }

    /** Параллельно отображает список на [Dispatchers.IO] с ограничением конкурентности. */
    internal suspend fun <T, R> mapParallel(
        items: List<T>,
        concurrency: Int = scanConcurrency,
        transform: (T) -> R
    ): List<R> {
        if (items.size <= 1) return items.map(transform)
        return coroutineScope {
            val semaphore = Semaphore(concurrency)
            items.map { item ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        transform(item)
                    }
                }
            }.awaitAll()
        }
    }

    /** Удаляет неразрывные пробелы (U+00A0) из имени/названия. */
    fun trimFor160(name: String): String {
        return name.replace(160.toChar().toString().toRegex(), "")
    }

    /** Возвращает человекочитаемое имя приложения (или packageName при ошибке). */
    fun getAppLabel(pm: PackageManager, aInfo: ApplicationInfo): String? {
        try {
            val label = aInfo.loadLabel(pm)
            return trimFor160(label.toString())
        } catch (e: Exception) {
            AppLog.debug(TAG, "getAppLabel error," + aInfo.packageName + "," + e)
        }
        return aInfo.packageName
    }

    /** Возвращает список приложений, содержащих компоненты типа [type] (0..3). */
    suspend fun getAppsWithType(
        context: Context,
        isSystemApp: Boolean,
        type: Int
    ): MutableList<AppEntry?>? {
        return if (type in 0..3) getAppsForComponent(context, isSystemApp, type) else null
    }

    /**
     * Общий скелет списков «приложения с компонентами типа X» (Service/Receiver/Activity/Provider).
     *
     * Различия веток по componentType:
     * - 0 (Service): getRunningServiceInfos вычисляется до цикла, заполняется
     *   runningNum, сортировка по настройке «sort_service» (runningNum/disabledNum/label);
     * - 1 (Receiver): строки дополнительно пишутся в APPS_TABLE_NAME в транзакции;
     * - 2 (Activity): базовый вариант;
     * - 3 (Provider): disabledNum ставится ВСЕГДА через PackageManager — намеренно:
     *   Intent Firewall не управляет провайдерами (в ifw-XML нет тега <provider>).
     *   Для остальных типов в режиме IFW в disabledNum считается число IFW-блокировок.
     */
    private suspend fun getAppsForComponent(
        context: Context,
        isSystemApp: Boolean,
        componentType: Int
    ): MutableList<AppEntry?> {
        val isService = componentType == 0
        val runningCounts = if (isService) {
            buildRunningServiceCounts(getRunningServiceInfos(context, null))
        } else {
            emptyMap()
        }
        val ifwFlag = IfwUtil.ifwFlagForComponentType(componentType)
        val isIfw = ifwFlag != null && RootUtil.isPmByIfw(context)
        val ifwEntry = if (isIfw) IfwUtil.loadAllIfwSnapshot(context, ifwFlag!!) else null

        val pm = context.packageManager
        val allInstalledPkgs = pm.getInstalledPackages(0)
        ManualEnableStore.pruneUninstalledPackages {
            allInstalledPkgs.mapNotNullTo(HashSet(allInstalledPkgs.size)) { it?.packageName }
        }
        val targetPkgs = allInstalledPkgs.filter { pkgInfo ->
            val aInfo = pkgInfo?.applicationInfo ?: return@filter false
            isSystemApp == ((aInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
        }
        val entries = mapParallel(targetPkgs) { pkgInfo ->
            buildAppEntry(
                context, pm, pkgInfo, isSystemApp, componentType,
                isService, runningCounts, isIfw, ifwFlag, ifwEntry
            )
        }
        val result: MutableList<AppEntry?> = ArrayList(entries.size)
        for (entry in entries) {
            if (entry != null) result.add(entry)
        }
        finalizeAppsResult(context, result, isSystemApp, isService, componentType)
        return result
    }

    private fun buildAppEntry(
        context: Context,
        pm: PackageManager,
        pkgInfo: android.content.pm.PackageInfo?,
        isSystemApp: Boolean,
        componentType: Int,
        isService: Boolean,
        runningCounts: Map<String, Int>,
        isIfw: Boolean,
        ifwFlag: Int?,
        ifwEntry: IfwUtil.IfwEntry?
    ): AppEntry? {
        val aInfo = pkgInfo?.applicationInfo ?: return null
        if (isSystemApp != ((aInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0)) {
            return null
        }
        val models = getComponentModels(
            context,
            aInfo.packageName,
            componentType,
            aInfo.sourceDir,
            sort = false,
            lastUpdateTime = pkgInfo.lastUpdateTime
        )
        if (models.isEmpty()) return null

        val entry = AppEntry()
        entry.totalNum = models.size
        entry.label = getAppLabel(pm, aInfo)
        entry.disabledNum = if (isIfw) {
            getComponentIfwedNum(models, ifwFlag!!, ifwEntry)
        } else {
            getComponentDisabledNum(models, pm)
        }
        if (isService) {
            entry.runningNum = runningCounts[aInfo.packageName] ?: 0
        }
        entry.packageName = aInfo.packageName
        return entry
    }

    private fun finalizeAppsResult(
        context: Context,
        result: MutableList<AppEntry?>,
        isSystemApp: Boolean,
        isService: Boolean,
        componentType: Int
    ) {
        if (componentType == 1 && result.isNotEmpty()) {
            val targetDb = getInstance(context.applicationContext).writableDatabase
            val isSysInt = if (isSystemApp) 1 else 0
            targetDb.transaction {
                val values = ContentValues(3)
                for (entry in result) {
                    if (entry == null) continue
                    values.clear()
                    values.put("app_name", entry.label)
                    values.put("package_name", entry.packageName)
                    values.put("is_system", isSysInt)
                    insert(DBHelper.APPS_TABLE_NAME, null, values)
                }
            }
        }

        val locale = context.resources.configuration.locales[0]
        val collator = Collator.getInstance(locale)
        if (isService) {
            val sp = MatApp.getPrefs(context)
            val sortType = sp.getInt("sort_service", 0)
            result.sortWith { left: AppEntry?, right: AppEntry? ->
                if (sortType == 1
                    && left!!.runningNum != right!!.runningNum
                ) {
                    return@sortWith right.runningNum - left.runningNum
                } else if (sortType == 2
                    && left!!.disabledNum != right!!.disabledNum
                ) {
                    return@sortWith right.disabledNum - left.disabledNum
                }
                collator.compare(left!!.label, right!!.label)
            }
        } else {
            result.sortWith { left: AppEntry?, right: AppEntry? ->
                collator.compare(left!!.label, right!!.label)
            }
        }
    }

    /** Подсчитывает количество отключённых компонентов в списке [cModels]. */
    fun getComponentDisabledNum(cModels: MutableList<ComponentModel?>, pm: PackageManager): Int {
        var num = 0
        for (component in cModels) {
            if (component == null) {
                continue
            }
            if (!isComponentEnabled(component, pm)) {
                num++
            }
        }
        return num
    }

    /** Подсчитывает количество компонентов, заблокированных через IFW. */
    fun getComponentIfwedNum(
        cModels: MutableList<ComponentModel?>,
        cType: Int,
        ifwEntry: IfwUtil.IfwEntry?
    ): Int {
        if (ifwEntry == null || ifwEntry.status < 0) {
            return 0
        }
        var num = 0
        for (component in cModels) {
            val pkg = component?.packageName ?: continue
            if (IfwUtil.isComponentInIfw(pkg, component.className, cType, ifwEntry)) {
                num++
            }
        }
        return num
    }

    /** Возвращает количество отключённых (или заблокированных в IFW) компонентов типа [type] для [packageName]. */
    fun getDisabledNum(type: Int, packageName: String, context: Context): Int {
        val models = getComponentModels(context, packageName, type)
        val ifwFlag = IfwUtil.ifwFlagForComponentType(type)
        if (ifwFlag != null && RootUtil.isPmByIfw(context)) {
            val ifwEntry = try {
                IfwUtil.loadIfwFileForPkg(
                    context.applicationContext,
                    packageName,
                    ifwFlag,
                    loadLocalFirst = false,
                    persistLocalCache = false
                )
            } catch (_: Exception) {
                null
            }
            return getComponentIfwedNum(models, ifwFlag, ifwEntry)
        }
        return getComponentDisabledNum(models, context.packageManager)
    }

    private fun cleanServiceName(serviceName: String): String {
        var cleaned = serviceName
        if (cleaned.contains(" ")) {
            cleaned = cleaned.substring(0, cleaned.indexOf(" "))
        }
        if (cleaned.contains("}")) {
            cleaned = cleaned.substring(0, cleaned.indexOf("}"))
        }
        return cleaned
    }

    /** Возвращает список запущенных сервисов (для всех пакетов или [currentPkgName]). */
    fun getRunningServiceInfos(
        context: Context,
        currentPkgName: String?
    ): MutableList<ActivityManager.RunningServiceInfo> {
        val cmd = if (currentPkgName.isNullOrEmpty()) {
            COMMAND_GET_RUNNING_SERVICE_FOR_ALL
        } else {
            String.format(COMMAND_GET_RUNNING_SERVICE_FOR_SINGLE, RootUtil.quoteSh(currentPkgName))
        }

        var result: MutableList<String?>? = null
        if (RootUtil.isPmByShizuku(context) && Shizuku.pingBinder()) {
            result = ShizukuUtil.runShizukuCommandForAllResult(cmd)
        }
        if (result.isNullOrEmpty()) {
            result = RootUtil.runRootCommandForResult(cmd)
        }

        val rInfoList: MutableList<ActivityManager.RunningServiceInfo> = ArrayList()
        if (result != null) {
            var rInfo: ActivityManager.RunningServiceInfo? = null
            for (s in result) {
                if (TextUtils.isEmpty(s)) {
                    continue
                }
                if (s!!.startsWith(SERVICE_START_MARK)) {
                    if (rInfo != null) {
                        rInfoList.add(rInfo)
                    }
                    rInfo = ActivityManager.RunningServiceInfo()
                    val content = s.substring(SERVICE_START_MARK.length)
                    val matcher = SERVICE_RECORD_PATTERN.matcher(content)
                    if (matcher.find()) {
                        val packageName = matcher.group(1)
                        var serviceName = cleanServiceName(matcher.group(2)!!)
                        if (serviceName.startsWith(".") && packageName != null) {
                            serviceName = packageName + serviceName
                        }
                        rInfo.service = ComponentName(packageName!!, serviceName)
                    }
                } else if (s.startsWith(SERVICE_START_MARK_APP)) {
                    if (rInfo != null) {
                        val matcher = SERVICE_APP_PATTERN.matcher(s)
                        if (matcher.matches()) {
                            val pid = matcher.group(1)
                            try {
                                rInfo.pid = pid!!.toInt()
                            } catch (_: Exception) {
                                rInfo.pid = 0
                            }
                            rInfoList.add(rInfo)
                            rInfo = null
                        }
                    }
                }
            }
            if (rInfo != null && rInfo.service != null) {
                rInfoList.add(rInfo)
            }
        }

        return rInfoList
    }

    /** Извлекает компоненты типа [componentType] из `AndroidManifest.xml` пакета [packageName]. */
    @JvmOverloads
    fun getComponentModels(
        context: Context,
        packageName: String,
        componentType: Int,
        sourceDir: String? = null,
        sort: Boolean = true,
        lastUpdateTime: Long? = null
    ): MutableList<ComponentModel?> {
        var resolvedLastUpdateTime = lastUpdateTime ?: -1L
        var resolvedSourceDir = sourceDir
        if (lastUpdateTime == null) {
            try {
                val pkgInfo = context.packageManager.getPackageInfo(packageName, 0)
                resolvedLastUpdateTime = pkgInfo.lastUpdateTime
                if (resolvedSourceDir == null) {
                    resolvedSourceDir = pkgInfo.applicationInfo?.sourceDir
                }
            } catch (_: PackageManager.NameNotFoundException) {
                return ArrayList()
            } catch (_: Exception) {
                // Фоллбек на парсинг без записи в кэш.
            }
        }

        val cached = if (resolvedLastUpdateTime >= 0L) {
            manifestCache.get(packageName)?.takeIf { it.lastUpdateTime == resolvedLastUpdateTime }
        } else {
            null
        }
        val models = if (cached != null) {
            cached.forType(componentType)
        } else {
            val parsed = parsePackageComponents(
                context,
                packageName,
                resolvedSourceDir,
                resolvedLastUpdateTime
            )
            if (parsed != null) {
                if (resolvedLastUpdateTime >= 0L) {
                    manifestCache.put(packageName, parsed)
                }
                parsed.forType(componentType)
            } else {
                emptyList()
            }
        }

        val result: MutableList<ComponentModel?> = ArrayList(models)
        if (sort && result.size > 1) {
            result.sortWith { lhs: ComponentModel?, rhs: ComponentModel? ->
                compareSimpleClassNames(lhs!!.className!!, rhs!!.className!!)
            }
        }
        return result
    }

    /** Парсит все 4 типа компонентов из `AndroidManifest.xml` за один проход. */
    private fun parsePackageComponents(
        context: Context,
        packageName: String,
        sourceDir: String?,
        lastUpdateTime: Long
    ): CachedPackageComponents? {
        val services = ArrayList<ComponentModel>()
        val receivers = ArrayList<ComponentModel>()
        val activities = ArrayList<ComponentModel>()
        val providers = ArrayList<ComponentModel>()
        return try {
            openManifestXml(context, packageName, sourceDir)?.use { handle ->
                val parser = handle.parser
                val resources = handle.resources
                var type: Int
                while ((parser.next().also { type = it }) != XmlResourceParser.END_DOCUMENT) {
                    if (type != XmlResourceParser.START_TAG) continue
                    val targetList = when (parser.name) {
                        "service" -> services
                        "receiver" -> receivers
                        "activity", "activity-alias" -> activities
                        "provider" -> providers
                        else -> continue
                    }

                    val name = getAttributeValueByName(parser, resources, "name") ?: continue
                    val component = ComponentModel()
                    component.className = normalizeClassName(packageName, name)
                    component.packageName = packageName
                    component.enabledInManifest = getAttributeBooleanByName(
                        parser, resources, "enabled", true, android.R.attr.enabled
                    )
                    targetList.add(component)
                }
                CachedPackageComponents(lastUpdateTime, services, receivers, activities, providers)
            }
        } catch (e: Exception) {
            Log.e(TAG, "getComponentModels error, package=$packageName", e)
            null
        }
    }

    /** Сравнение имён классов по простому имени (после последней точки) без аллокации подстрок. */
    @JvmStatic
    fun compareSimpleClassNames(a: String, b: String): Int {
        val aStart = a.lastIndexOf('.') + 1
        val bStart = b.lastIndexOf('.') + 1
        val aLen = a.length - aStart
        val bLen = b.length - bStart
        val minLen = minOf(aLen, bLen)
        for (i in 0 until minLen) {
            val diff = a[aStart + i].code - b[bStart + i].code
            if (diff != 0) return diff
        }
        return aLen - bLen
    }

    private fun buildRunningServiceCounts(
        runningServiceInfos: List<ActivityManager.RunningServiceInfo>?
    ): Map<String, Int> {
        if (runningServiceInfos.isNullOrEmpty()) return emptyMap()
        val counts = HashMap<String, Int>()
        for (rInfo in runningServiceInfos) {
            if (rInfo.restarting != 0L || rInfo.pid == 0) continue
            val pkg = rInfo.service?.packageName ?: continue
            counts[pkg] = (counts[pkg] ?: 0) + 1
        }
        return counts
    }

    private fun findAndroidAttributeIndex(
        parser: XmlResourceParser,
        resources: Resources,
        name: String,
        attrResId: Int = 0
    ): Int {
        for (i in 0..<parser.attributeCount) {
            val attrName = parser.getAttributeName(i)
            if (attrName == name && parser.getAttributeNamespace(i) == ANDROID_NAMESPACE) {
                return i
            }
            if (TextUtils.isEmpty(attrName)) {
                val res = parser.getAttributeNameResource(i)
                if (res != 0) {
                    if (attrResId != 0 && res == attrResId) return i
                    val entryName = try {
                        resources.getResourceEntryName(res)
                    } catch (_: Resources.NotFoundException) {
                        null
                    }
                    if (entryName == name) return i
                }
            }
        }
        return -1
    }

    /** Читает строковый атрибут из бинарного `AndroidManifest.xml`, включая обфусцированные имена. */
    fun getAttributeValueByName(
        parser: XmlResourceParser,
        resources: Resources,
        name: String?
    ): String? {
        if (name.isNullOrEmpty()) return null
        val idx = findAndroidAttributeIndex(parser, resources, name)
        return if (idx >= 0) parser.getAttributeValue(idx) else null
    }

    /**
     * Читает boolean-атрибут из бинарного `AndroidManifest.xml`, разрешая `@bool/...` ссылки
     * через [resources] и обфусцированные имена атрибутов по [attrResId].
     */
    fun getAttributeBooleanByName(
        parser: XmlResourceParser,
        resources: Resources,
        name: String,
        defaultValue: Boolean,
        attrResId: Int = 0
    ): Boolean {
        val idx = findAndroidAttributeIndex(parser, resources, name, attrResId)
        if (idx < 0) return defaultValue
        val resId = parser.getAttributeResourceValue(idx, 0)
        if (resId != 0) {
            return try {
                resources.getBoolean(resId)
            } catch (_: Exception) {
                defaultValue
            }
        }
        return parser.getAttributeBooleanValue(idx, defaultValue)
    }

    /** Проверяет, включён ли компонент с учётом манифеста и `PackageManager`. */
    fun isComponentEnabled(
        cInfo: ComponentModel,
        pm: PackageManager
    ): Boolean {
        return isComponentEnabled(cInfo.packageName!!, cInfo.className!!, cInfo.enabledInManifest, pm)
    }

    /** Проверяет, включён ли компонент [packageName]/[className] с учётом [enabledInManifest] и `PackageManager`. */
    fun isComponentEnabled(
        packageName: String,
        className: String,
        enabledInManifest: Boolean,
        pm: PackageManager
    ): Boolean {
        val enabled = pm.getComponentEnabledSetting(ComponentName(packageName, className))
        return if (enabled == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
            enabledInManifest
        } else {
            enabled <= PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
    }

    /** Считает количество реально запущенных сервисов пакета [packageName] в [runningServiceInfos]. */
    fun getRunningNum(
        packageName: String?,
        runningServiceInfos: MutableList<ActivityManager.RunningServiceInfo>?
    ): Int {
        var num = 0
        if (runningServiceInfos != null) {
            for (rInfo in runningServiceInfos) {
                if (rInfo.restarting != 0L || rInfo.pid == 0) {
                    continue
                }
                val cName = rInfo.service
                if (cName != null && TextUtils.equals(cName.packageName, packageName)) {
                    num++
                }
            }
        }
        return num
    }

    /** Возвращает множество реально запущенных сервисов для O(1)-проверки в списках. */
    fun buildRunningServiceSet(
        rInfos: List<ActivityManager.RunningServiceInfo>?
    ): Set<ComponentName> {
        if (rInfos.isNullOrEmpty()) return emptySet()
        val set = HashSet<ComponentName>(rInfos.size)
        for (rInfo in rInfos) {
            if (rInfo.restarting != 0L || rInfo.pid == 0) continue
            val service = rInfo.service ?: continue
            set.add(service)
        }
        return set
    }
}
