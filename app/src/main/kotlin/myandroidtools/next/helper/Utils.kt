package myandroidtools.next.helper

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.widget.Toast
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.database.sqlite.transaction
import androidx.core.net.toUri
import myandroidtools.next.BaseActivity
import myandroidtools.next.MatApp
import myandroidtools.next.R
import myandroidtools.next.helper.DBHelper.Companion.getInstance
import myandroidtools.next.helper.Utils.runMultiPmDisableCommand
import myandroidtools.next.model.AppEntry
import myandroidtools.next.model.ComponentModel
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.lang.reflect.Method
import java.text.Collator
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

object Utils {
    const val ACTION_SORT_CHANGE: String = "myandroidtools.next.action_sort_change"
    const val ACTION_APP_SORT: String = "myandroidtools.next.action_app_sort"
    const val ACTION_RECEIVER_FINISH: String = "myandroidtools.next.action_receiver_finish"
    const val ACTION_ACTIVITY_MOVE: String = "ACTION_ACTIVITY_MOVE"
    const val ACTION_ACTIVITY_TEXTSIZE: String = "ACTION_ACTIVITY_TEXTSIZE"
    private const val TAG = "Utils"
    private const val ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android"
    private const val SERVICE_START_MARK = "  * ServiceRecord{"
    private const val SERVICE_START_MARK_APP = "    app="
    private val PM_DISABLE_ERROR_PATTERN: Pattern =
        Pattern.compile("Component class [^ ]+ does not exist in [^ ]+")

    private val SERVICE_RECORD_PATTERN: Pattern = Pattern.compile("\\w+ \\w+ ([\\w.]+)/(\\S+)")
    private val SERVICE_APP_PATTERN: Pattern =
        Pattern.compile(" +app=ProcessRecord\\{\\w+ (\\d+):\\S+")

    private val addAssetPathMethod: Method by lazy {
        AssetManager::class.java.getMethod("addAssetPath", String::class.java)
    }

    private const val COMMAND_GET_RUNNING_SERVICE_FOR_ALL = "dumpsys activity services"
    private const val COMMAND_GET_RUNNING_SERVICE_FOR_SINGLE = "dumpsys activity services %s"

    @Volatile
    private var mTempDBPath: String? = null

    @Volatile
    private var mTempDBWalPath: String? = null

    @Volatile
    private var mTempSPfrefsPath: String? = null

    fun trimFor160(name: String): String {
        return name.replace(160.toChar().toString().toRegex(), "")
    }

    // Cached to avoid repeated Context#getExternalCacheDir() calls: on MIUI each
    // call performs ensureExternalDirsExistOrFilter() disk checks (up to ~600 ms)
    fun getTempDBPath(context: Context): String {
        var path = mTempDBPath
        if (path == null) {
            path = context.externalCacheDir.toString() + "/temp2.db"
            mTempDBPath = path
        }
        return path
    }

    fun getTempDBWalPath(context: Context): String {
        var path = mTempDBWalPath
        if (path == null) {
            path = context.externalCacheDir.toString() + "/temp2.db-wal"
            mTempDBWalPath = path
        }
        return path
    }

    /**
     * Копирует исходный файл БД (и `-wal`, если `hasWal == true`) во временный кэш приложения.
     * Перед копированием очищает старые `temp2.db`, `-wal` и `-shm`.
     * Если `directFileAccess == true`, копирует напрямую через java.io.File (для файлов с накопителя).
     */
    fun copyDbToTemp(
        context: Context,
        fullPath: String,
        hasWal: Boolean,
        directFileAccess: Boolean = false
    ): Boolean {
        val tempPath = getTempDBPath(context)
        val tempWalPath = getTempDBWalPath(context)
        deleteFile(File(tempPath))
        deleteFile(File(tempWalPath))
        deleteFile(File("$tempPath-shm"))

        if (directFileAccess) {
            return try {
                val srcFile = File(fullPath)
                if (!srcFile.exists() || !srcFile.canRead()) {
                    return false
                }
                srcFile.copyTo(File(tempPath), overwrite = true)
                if (hasWal) {
                    val srcWal = File("$fullPath-wal")
                    if (srcWal.exists() && srcWal.canRead()) {
                        srcWal.copyTo(File(tempWalPath), overwrite = true)
                    }
                }
                true
            } catch (e: Exception) {
                Log.e(TAG, "copyDbToTemp direct failed: $fullPath", e)
                false
            }
        }

        val cmd = wrapRootFsCommand("cat ${quoteSh(fullPath)} > ${quoteSh(tempPath)}")
        if (!hasWal) return runRootCommand(cmd)
        val cmdWal = wrapRootFsCommand("cat ${quoteSh("$fullPath-wal")} > ${quoteSh(tempWalPath)}")
        return runRootCommand(cmd, cmdWal)
    }

    /**
     * Копирует временный файл БД (и -wal при наличии) обратно в источник.
     * Для root-путей использует `wrapRootFsCommand` и экранирование аргументов через `quoteSh`.
     */
    @Throws(Exception::class)
    fun saveTempDbToSource(
        context: Context,
        fullPath: String?,
        hasWal: Boolean,
        directFileAccess: Boolean = false
    ) {
        if (fullPath.isNullOrEmpty()) throw IllegalArgumentException("Empty target DB path")
        val cachePath = getTempDBPath(context)
        val cacheWalPath = getTempDBWalPath(context)

        if (directFileAccess) {
            File(cachePath).copyTo(File(fullPath), overwrite = true)
            if (hasWal) {
                val walFile = File(cacheWalPath)
                if (walFile.exists()) {
                    walFile.copyTo(File("$fullPath-wal"), overwrite = true)
                }
            }
            return
        }

        val cmd1 = wrapRootFsCommand("cat ${quoteSh(cachePath)} > ${quoteSh(fullPath)}")
        val result: Boolean = if (!hasWal) {
            runRootCommand(cmd1)
        } else {
            val cmd2 = wrapRootFsCommand("cat ${quoteSh(cacheWalPath)} > ${quoteSh("$fullPath-wal")}")
            runRootCommand(cmd1, cmd2)
        }
        if (!result) throw Exception("Save Failed")
    }

    fun getTempSPfrefsPath(context: Context): String {
        var path = mTempSPfrefsPath
        if (path == null) {
            path = context.externalCacheDir.toString() + "/temp2.xml"
            mTempSPfrefsPath = path
        }
        return path
    }

    @Volatile
    private var mExternalCachePath: String? = null

    fun getExternalCachePath(context: Context): String? {
        var path = mExternalCachePath
        if (path == null) {
            path = context.externalCacheDir?.absolutePath
            mExternalCachePath = path
        }
        return path
    }

    /** true, если в системе сейчас включён ночной режим. */
    @JvmStatic
    fun isSystemNightMode(context: Context): Boolean {
        return (context.resources.configuration.uiMode
                and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    /**
     * Совместимая замена deprecated Activity.overridePendingTransition().
     * На API 34+ используется новый метод overrideActivityTransition(OPEN),
     * на более старых — прежний overridePendingTransition().
     */
    @JvmStatic
    fun overrideActivityTransition(activity: Activity, enterAnim: Int, exitAnim: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                Activity.OVERRIDE_TRANSITION_OPEN, enterAnim, exitAnim
            )
        } else {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(enterAnim, exitAnim)
        }
    }

    @JvmStatic
    @ColorInt
    fun getColorFromAttr(context: Context, @AttrRes attr: Int): Int {
        val value = TypedValue()
        if (context.theme.resolveAttribute(attr, value, true)) {
            if (value.resourceId != 0) {
                return ContextCompat.getColor(context, value.resourceId)
            }
            if (value.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) {
                return value.data
            }
        }
        return ContextCompat.getColor(context, R.color.obsidian_light_subtext)
    }

    fun getAppLabel(pm: PackageManager, aInfo: ApplicationInfo): String? {
        try {
            val label = aInfo.loadLabel(pm)
            return trimFor160(label.toString())
        } catch (e: Exception) {
            debug(TAG, "getAppLabel error," + aInfo.packageName + "," + e)
        }

        return aInfo.packageName
    }


    fun getAppsWithType(
        context: Context, isSystemApp: Boolean,
        type: Int
    ): MutableList<AppEntry?>? {
        return if (type in 0..3) getAppsForComponent(context, isSystemApp, type) else null
    }

    /**
     * Общий скелет списков «приложения с компонентами типа X» (бывшие
     * getAppsAsService/Receiver/Activity/Provider — четыре копии одного кода).
     *
     * Различия копий, сохранённые ветками по componentType:
     * - 0 (Service): getRunningServiceInfos вычисляется до цикла, заполняется
     *   runningNum, сортировка по настройке «sort_service» (runningNum/disabledNum/label);
     * - 1 (Receiver): строки дополнительно пишутся в APPS_TABLE_NAME в транзакции;
     * - 2 (Activity): базовый вариант;
     * - 3 (Provider): disabledNum ставится ВСЕГДА, без isPmByIfw — намеренно:
     *   Intent Firewall не управляет провайдерами (в ifw-XML нет тега <provider>).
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
        val checkDisabled = componentType != 3 && !isPmByIfw(context)

        val pm = context.packageManager
        val aInfos = pm.getInstalledApplications(0)
        val result: MutableList<AppEntry?> = ArrayList()
        // БД нужна только Receiver-вкладке (см. комментарий к классу функции).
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
                    if (checkDisabled) {
                        entry.disabledNum = getComponentDisabledNum(models, pm)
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

    fun getComponentDisabledNum(cModels: MutableList<ComponentModel?>, pm: PackageManager): Int {
        var num = 0
        for (component in cModels) {
            if (component == null) {
                continue
            }

            if ((!isComponentEnabled(component, pm))) {
                num++
            }
        }
        return num
    }

    fun getDisabledNum(type: Int, packageName: String, context: Context): Int {
        return getComponentDisabledNum(
            getComponentModels(context, packageName, type),
            context.packageManager
        )
    }

    fun isPmByShizuku(context: Context): Boolean {
        return MatApp.getPrefs(context).getInt(
            BaseActivity.PREFERENCE_PM_CHANNER,
            BaseActivity.PM_CHANNEL_ROOT_COMMAND
        ) == BaseActivity.PM_CHANNEL_SHIZUKU
    }

    fun isPmByIfw(context: Context): Boolean {
        return MatApp.getPrefs(context).getInt(
            BaseActivity.PREFERENCE_PM_CHANNER,
            BaseActivity.PM_CHANNEL_ROOT_COMMAND
        ) == BaseActivity.PM_CHANNEL_IFW
    }

    private fun cleanServiceName(serviceName: String): String {
        var serviceName = serviceName
        if (serviceName.contains(" ")) {
            serviceName = serviceName.substring(0, serviceName.indexOf(" "))
        }
        if (serviceName.contains("}")) {
            serviceName = serviceName.substring(0, serviceName.indexOf("}"))
        }
        return serviceName
    }

    fun getRunningServiceInfos(
        context: Context,
        currentPkgName: String?
    ): MutableList<ActivityManager.RunningServiceInfo> {
        // Больше не проверяем версию SDK, так как minSdk 30 > API 26 (Oreo)
        val cmd = if (TextUtils.isEmpty(currentPkgName)) {
            COMMAND_GET_RUNNING_SERVICE_FOR_ALL
        } else {
            String.format(COMMAND_GET_RUNNING_SERVICE_FOR_SINGLE, currentPkgName)
        }

        var result: MutableList<String?>? = null

        // Пытаемся получить данные через Shizuku, если выбрано в настройках
        if (isPmByShizuku(context) && Shizuku.pingBinder()) {
            result = runShizukuCommandForResult(cmd)
        }

        // Если Shizuku не сработал или не используется, пробуем Root (libsu)
        if (result.isNullOrEmpty()) {
            result = runRootCommandForResult(cmd)
        }

        val rInfoList: MutableList<ActivityManager.RunningServiceInfo> =
            ArrayList()
        if (result != null) {
            var rInfo: ActivityManager.RunningServiceInfo? = null
            for (s in result) {
                if (TextUtils.isEmpty(s)) {
                    continue
                }

                // Логика парсинга вывода команды dumpsys activity services
                if (s!!.startsWith(SERVICE_START_MARK)) {
                    if (rInfo != null) {
                        rInfoList.add(rInfo)
                    }
                    rInfo = ActivityManager.RunningServiceInfo()
                    val content = s.substring(SERVICE_START_MARK.length)
                    val matcher = SERVICE_RECORD_PATTERN.matcher(content)
                    if (matcher.find()) {
                        val packageName = matcher.group(1)
                        var serviceName =
                            cleanServiceName(matcher.group(2)!!)

                        if (serviceName.startsWith(".")) {
                            if (packageName != null) {
                                serviceName = packageName + serviceName
                            }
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
            // Добавляем последний найденный сервис, если цикл закончился
            if (rInfo != null && rInfo.service != null) {
                rInfoList.add(rInfo)
            }
        }

        return rInfoList
    }

    private fun runShizukuCommandForResult(cmd: String?): MutableList<String?>? {
        // Выполняем команду через ShizukuUtil (там инкапсулирована рефлексия к
        // приватному Shizuku.newProcess); stdout+stderr объединены, как раньше
        return ShizukuUtil.runShizukuCommandForAllResult(cmd)
    }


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

    fun isComponentEnabled(
        cInfo: ComponentModel,
        pm: PackageManager
    ): Boolean {
        val enabled = pm.getComponentEnabledSetting(
            ComponentName(
                cInfo.packageName!!, cInfo.className!!
            )
        )
        return if (enabled == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
            cInfo.enabledInManifest
        } else {
            enabled <= PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
    }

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

    fun isRunning(
        packageName: String?, className: String?,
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

    fun checkSDcard(context: Context?): Boolean {
        if (Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) {
            Toast.makeText(context, R.string.media_not_mounted, Toast.LENGTH_LONG).show()
            return false
        }

        // Проверка для Android 11+ (которая теперь является единственно возможной).
        // Чистая проверка без побочных эффектов: тост при отказе и открытие
        // системного экрана делает вызывающий фрагмент через ActivityResultLauncher
        // (см. createStoragePermissionIntents).
        return Environment.isExternalStorageManager()
    }

    /**
     * Варианты системных экранов для выдачи права «Все файлы» (Android 11+),
     * в порядке предпочтения: экран конкретного приложения, затем общий список
     * приложений.
     *
     * Чистая функция: только строит интенты, ничего не запускает. Вызывающий
     * код пробует их по очереди через ActivityResultLauncher, перехватывая
     * ActivityNotFoundException.
     */
    @JvmStatic
    fun createStoragePermissionIntents(context: Context): MutableList<Intent> {
        val intents = ArrayList<Intent>()
        intents.add(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                .setData(("package:" + context.packageName).toUri())
        )
        intents.add(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        return intents
    }


    private val rootLock = Any()
    private val rootRefreshPending = AtomicBoolean(false)

    @Volatile
    private var cachedRootGranted: Boolean? = null

    private val _rootStateFlow = MutableStateFlow<Boolean?>(null)
    val rootStateFlow: StateFlow<Boolean?> = _rootStateFlow.asStateFlow()

    /**
     * Неблокирующий снимок последнего известного статуса root для UI (индикатор канала и т.п.).
     */
    @JvmStatic
    fun isRootGrantedCached(): Boolean =
        cachedRootGranted ?: (Shell.isAppGrantedRoot() == true)

    /**
     * Возвращает `true`, если статус root уже проверялся и не ожидает фонового обновления.
     */
    @JvmStatic
    fun isRootStateKnown(): Boolean =
        !rootRefreshPending.get() && (cachedRootGranted != null || Shell.isAppGrantedRoot() != null)

    /**
     * Планирует перепроверку root при возврате приложения из фона на передний план.
     * Не трогает `su`, если в текущем сеансе root не выдавался и выбран канал Shizuku.
     */
    fun onAppReturnedToForeground(scope: CoroutineScope) {
        val prevGranted = isRootGrantedCached()
        val channel = MatApp.defaultPrefs.getInt(
            BaseActivity.PREFERENCE_PM_CHANNER,
            BaseActivity.PM_CHANNEL_ROOT_COMMAND
        )
        if (!prevGranted && channel == BaseActivity.PM_CHANNEL_SHIZUKU) {
            return
        }
        rootRefreshPending.set(true)
        scope.launch(Dispatchers.IO) {
            try {
                refreshRootAccess(force = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Background root refresh failed", e)
            }
        }
    }

    /**
     * Закрывает прежнюю кэшированную shell-сессию `libsu` и открывает новую,
     * проверяя актуальность root-прав (и сбрасывая зависимые кэши при потере/смене).
     */
    @JvmStatic
    @JvmOverloads
    fun refreshRootAccess(force: Boolean = true): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return isRootGrantedCached()
        }
        synchronized(rootLock) {
            if (!force && !rootRefreshPending.get() && cachedRootGranted != null) {
                val cached = cachedRootGranted!!
                if (!cached || Shell.getCachedShell()?.isAlive == true) {
                    return cached
                }
            }
            val prevGranted = cachedRootGranted
            try {
                Shell.getCachedShell()?.close()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to close cached shell", e)
            }
            val granted = try {
                val shell = Shell.getShell()
                shell.isRoot && shell.isAlive
            } catch (e: Exception) {
                Log.w(TAG, "Shell.getShell() failed during root refresh", e)
                false
            }
            if (!granted) {
                // Закрываем non-root fallback shell, чтобы не оставлять лишний процесс.
                try {
                    Shell.getCachedShell()?.close()
                } catch (_: Exception) {
                }
            }
            if (prevGranted != granted || !granted) {
                cachedRootFsPrefix = null
            }
            cachedRootGranted = granted
            rootRefreshPending.set(false)
            _rootStateFlow.value = granted
            return granted
        }
    }

    /**
     * Возвращает, есть ли у приложения доступ к root, учитывая актуальный кэш
     * и отложенную перепроверку после возврата из фона.
     * На главном потоке не блокируется и возвращает `false`.
     */
    @JvmStatic
    fun isRootGrantedOrInit(): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // На главном потоке не блокируемся ожиданием ответа на su-запрос.
            return false
        }
        val cached = cachedRootGranted
        if (cached != null && !rootRefreshPending.get()) {
            if (!cached || Shell.getCachedShell()?.isAlive == true) {
                return cached
            }
        }
        return refreshRootAccess(force = false)
    }

    fun checkRootAccess(context: Context?): Boolean {
        val granted = if (Looper.myLooper() == Looper.getMainLooper()) {
            isRootGrantedCached()
        } else {
            isRootGrantedOrInit()
        }
        if (!granted && context != null) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context, R.string.failed_to_gain_root, Toast.LENGTH_SHORT).show()
            }
        }
        return granted
    }


    fun runRootCommandForResult(cmd: String): MutableList<String?>? {
        if (!isRootGrantedOrInit()) {
            return null
        }
        val result = Shell.cmd(cmd).exec()
        if (!result.isSuccess && Shell.getCachedShell()?.isAlive != true) {
            refreshRootAccess(force = true)
            return null
        }
        return result.out
    }

    fun runCommandForResult(cmd: String): MutableList<String?> {
        return Shell.cmd(cmd).exec().out
    }

    // Выполнение команды в обычном shell приложения (без root)
    fun runCommandWithoutRootForResult(cmd: String?): MutableList<String?>? {
        try {
            val process = Runtime.getRuntime().exec(cmd)
            val stdout = BufferedReader(InputStreamReader(process.inputStream))
            val lines: MutableList<String?> = ArrayList()
            var line: String?
            while ((stdout.readLine().also { line = it }) != null) lines.add(line)
            process.waitFor()
            return lines
        } catch (e: Exception) {
            Log.e("Utils", "runCommandWithoutRoot error:", e)
            return null
        }
    }

    // Проверка выполнения команды без root
    fun runCommandWithoutRoot(cmd: String?): Boolean {
        try {
            val process = Runtime.getRuntime().exec(cmd)
            return process.waitFor() == 0
        } catch (_: Exception) {
            return false
        }
    }

    fun runRootCommand(vararg cmd: String?): Boolean {
        if (isRootGrantedOrInit()) {
            val result = Shell.cmd(*cmd).exec()
            if (!result.isSuccess && Shell.getCachedShell()?.isAlive != true) {
                refreshRootAccess(force = true)
            }
            return result.isSuccess
        } else {
            return false
        }
    }


    fun runRootCommandForAllResultMountMaster(cmd: String?): MutableList<String?>? {
        val suVariants = arrayOf<Array<String?>?>(
            arrayOf("su", "-M", "-c", cmd),
            arrayOf("su", "--mount-master", "-c", cmd),
            arrayOf("su", "-c", cmd)
        )
        for (suArgs in suVariants) {
            val output = runProcess(*suArgs!!)
            if (output != null) {
                Log.d(
                    "Utils",
                    "runRootCommandForAllResultMountMaster: вариант [" + TextUtils.join(
                        " ",
                        suArgs
                    ) + "] -> " + output
                )
                return output
            }
        }
        return null
    }

    private fun runProcess(vararg args: String?): MutableList<String?>? {
        try {
            val process = Runtime.getRuntime().exec(args)
            val stdout = BufferedReader(InputStreamReader(process.inputStream))
            val stderr = BufferedReader(InputStreamReader(process.errorStream))
            val lines: MutableList<String?> = ArrayList()
            var line: String?
            while ((stdout.readLine().also { line = it }) != null) {
                lines.add(line)
            }
            while ((stderr.readLine().also { line = it }) != null) {
                lines.add(line)
            }
            process.waitFor()
            return lines
        } catch (e: Exception) {
            Log.e("Utils", "runProcess error:", e)
            return null
        }
    }

    fun deleteFile(file: File?) {
        if (file == null || !file.exists()) return
        if (file.isDirectory()) {
            val files = file.listFiles()
            if (files != null) {
                for (f in files) deleteFile(f)
            }
        }
        file.delete()
    }

    /**
     * Анализирует stderr выполнения нескольких команд `pm disable/enable`.
     * Семантика идентична историческому поведению [runMultiPmDisableCommand]:
     * @return -2 — найдена ошибка "Component class ... does not exist ..."
     *          (часть компонентов уже не существует, при восстановлении бэкапа это
     *           допустимо и трактуется как успех);
     *         1 — знакомых ошибок нет.
     */
    fun analyzePmDisableResult(errLines: List<String?>): Int {
        for (line in errLines) {
            if (line != null && PM_DISABLE_ERROR_PATTERN.matcher(line).find()) {
                return -2
            }
        }
        return 1
    }

    fun runMultiPmDisableCommand(command: String): Int =
        analyzePmDisableResult(Shell.cmd(command).exec().err)


    @Volatile
    private var cachedRootFsPrefix: String? = null

    /**
     * Определяет, требуется ли `su -mm -c` для доступа к приватным каталогам `/data/data`
     * (mount namespace). Результат кэшируется на время жизни процесса.
     */
    @JvmStatic
    fun getRootFsPrefix(): String {
        cachedRootFsPrefix?.let { return it }
        val mmDiag = runRootCommandForResult("su -mm -c 'ls -1 /data/data 2>/dev/null'")
        val prefix = if (mmDiag != null && mmDiag.size > 5) "su -mm -c " else ""
        cachedRootFsPrefix = prefix
        return prefix
    }

    /** Безопасное экранирование аргумента для sh в одинарных кавычках. */
    @JvmStatic
    fun quoteSh(arg: String): String = "'" + arg.replace("'", "'\\''") + "'"

    /** Безопасное экранирование SQL-идентификатора (таблицы/столбца) для SQLite. */
    @JvmStatic
    fun quoteSqlId(identifier: String): String = "`" + identifier.replace("`", "``") + "`"

    /** Оборачивает shell-команду в `su -mm -c '...'`, если mount namespace требует `-mm`. */
    @JvmStatic
    fun wrapRootFsCommand(rawCommand: String): String {
        val prefix = getRootFsPrefix()
        return if (prefix.isEmpty()) rawCommand else "$prefix${quoteSh(rawCommand)}"
    }

    fun debug(tag: String?, msg: String?) {
        if (isDebugForUser && !msg.isNullOrEmpty()) {
            Log.d(tag ?: TAG, msg)
        }
    }

    fun err(tag: String?, msg: String?, e: Exception?) {
        if (isDebugForUser && !msg.isNullOrEmpty()) {
            Log.e(tag ?: TAG, msg, e)
        }
    }

    val isDebugForUser: Boolean
        get() = false

    val isTestForWindowManager: Boolean
        get() = false

    val isRemoveAccessibilityForGoogle: Boolean
        get() = true
}
