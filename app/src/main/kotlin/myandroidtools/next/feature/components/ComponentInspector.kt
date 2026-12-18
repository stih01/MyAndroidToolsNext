package myandroidtools.next.feature.components

import android.app.ActivityManager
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
import androidx.core.database.sqlite.transaction
import myandroidtools.next.MatApp
import myandroidtools.next.core.data.DBHelper
import myandroidtools.next.core.data.DBHelper.Companion.getInstance
import myandroidtools.next.core.model.AppEntry
import myandroidtools.next.core.model.ComponentModel
import myandroidtools.next.core.privileges.IfwUtil
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.core.privileges.ShizukuUtil
import myandroidtools.next.core.system.AppLog
import rikka.shizuku.Shizuku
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
    fun getAppsWithType(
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
    private fun getAppsForComponent(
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
        val aInfos = pm.getInstalledApplications(0)
        val result: MutableList<AppEntry?> = ArrayList()
        val targetDb = if (componentType == 1) {
            getInstance(context.applicationContext).writableDatabase
        } else {
            null
        }

        fun collectApps() {
            for (aInfo in aInfos) {
                if (aInfo == null) {
                    continue
                }
                if (isSystemApp == ((aInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0)) {
                    val models = getComponentModels(
                        context,
                        aInfo.packageName,
                        componentType,
                        aInfo.sourceDir,
                        sort = false
                    )
                    if (models.isEmpty()) continue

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
                    result.add(entry)

                    if (targetDb != null) {
                        val values = ContentValues()
                        values.put("app_name", entry.label)
                        values.put("package_name", entry.packageName)
                        values.put("is_system", if (isSystemApp) 1 else 0)
                        targetDb.insert(DBHelper.APPS_TABLE_NAME, null, values)
                    }
                }
            }
        }

        if (targetDb != null) {
            targetDb.transaction { collectApps() }
        } else {
            collectApps()
        }

        aInfos.clear()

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
                val lString = left!!.label
                val rString = right!!.label
                collator.compare(lString, rString)
            }
        }

        return result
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
                IfwUtil.loadIfwFileForPkg(context.applicationContext, packageName, ifwFlag, false)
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
        val cmd = if (TextUtils.isEmpty(currentPkgName)) {
            COMMAND_GET_RUNNING_SERVICE_FOR_ALL
        } else {
            String.format(COMMAND_GET_RUNNING_SERVICE_FOR_SINGLE, currentPkgName)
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
        sort: Boolean = true
    ): MutableList<ComponentModel?> {
        val result: MutableList<ComponentModel?> = ArrayList()
        var parser: XmlResourceParser? = null
        try {
            val targetContext = context.createPackageContext(packageName, 0)
            val assetManager = targetContext.assets
            val apkPath = sourceDir ?: context.packageManager.getApplicationInfo(packageName, 0).sourceDir
            val cookie = addAssetPathMethod.invoke(assetManager, apkPath) as Int
            parser = assetManager.openXmlResourceParser(cookie, "AndroidManifest.xml")
            val resources = targetContext.resources

            var type: Int
            while ((parser.next().also { type = it }) != XmlResourceParser.END_DOCUMENT) {
                if (type != XmlResourceParser.START_TAG) continue
                val tagName = parser.name ?: continue
                if (!matchesComponentTag(tagName, componentType)) continue

                val name = getAttributeValueByName(parser, resources, "name") ?: continue
                val component = ComponentModel()
                component.className = when {
                    !name.contains('.') -> "$packageName.$name"
                    name.startsWith('.') -> "$packageName$name"
                    else -> name
                }
                component.packageName = packageName
                component.enabledInManifest = parser.getAttributeBooleanValue(
                    ANDROID_NAMESPACE, "enabled", true
                )
                result.add(component)
            }
        } catch (e: Exception) {
            Log.e(TAG, "getComponentModels error, package=$packageName", e)
        } finally {
            try {
                parser?.close()
            } catch (_: Exception) {
            }
        }
        if (sort && result.size > 1) {
            result.sortWith { lhs: ComponentModel?, rhs: ComponentModel? ->
                compareSimpleClassNames(lhs!!.className!!, rhs!!.className!!)
            }
        }
        return result
    }

    private fun matchesComponentTag(tagName: String, componentType: Int): Boolean =
        when (tagName) {
            "service" -> componentType == 0 || componentType == 4
            "receiver" -> componentType == 1 || componentType == 4
            "activity", "activity-alias" -> componentType == 2 || componentType == 4
            "provider" -> componentType == 3 || componentType == 4
            else -> false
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

    /** Читает строковый атрибут из бинарного `AndroidManifest.xml`, включая обфусцированные имена. */
    fun getAttributeValueByName(
        parser: XmlResourceParser,
        resources: Resources,
        name: String?
    ): String? {
        var value = parser.getAttributeValue(ANDROID_NAMESPACE, name)
        if (value == null) {
            for (i in 0..<parser.attributeCount) {
                if (TextUtils.isEmpty(parser.getAttributeName(i))) {
                    val res = parser.getAttributeNameResource(i)
                    if (res != 0 && resources.getResourceEntryName(res) == name) {
                        value = parser.getAttributeValue(i)
                        break
                    }
                }
            }
        }
        return value
    }

    /** Проверяет, включён ли компонент с учётом манифеста и `PackageManager`. */
    fun isComponentEnabled(
        cInfo: ComponentModel,
        pm: PackageManager
    ): Boolean {
        val enabled = pm.getComponentEnabledSetting(
            ComponentName(cInfo.packageName!!, cInfo.className!!)
        )
        return if (enabled == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
            cInfo.enabledInManifest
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

    /** Проверяет, запущен ли конкретный сервис [packageName]/[className]. */
    fun isRunning(
        packageName: String?,
        className: String?,
        rInfos: MutableList<ActivityManager.RunningServiceInfo>
    ): Boolean {
        for (rInfo in rInfos) {
            if (rInfo.restarting != 0L || rInfo.pid == 0) {
                continue
            }
            if (rInfo.service != null && rInfo.service.packageName == packageName
                && rInfo.service.className == className
            ) {
                return true
            }
        }
        return false
    }
}
