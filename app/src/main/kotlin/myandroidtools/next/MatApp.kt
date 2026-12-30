package myandroidtools.next

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import myandroidtools.next.core.system.ApkIconLoader
import myandroidtools.next.core.system.CrashReportHelper
import myandroidtools.next.core.system.UpdateCheckerHelper
import myandroidtools.next.core.ui.theme.LanguageUtils
import myandroidtools.next.core.ui.theme.ThemeHelper
import myandroidtools.next.feature.components.ComponentInspector
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.system.exitProcess
import myandroidtools.next.core.ui.base.BaseActivity
import myandroidtools.next.core.data.DataFileHelper
import myandroidtools.next.core.data.ManualEnableStore
import myandroidtools.next.core.privileges.RootUtil
import java.io.File

class MatApp : Application(), Thread.UncaughtExceptionHandler {
    private var mDefaultHandler: Thread.UncaughtExceptionHandler? = null

    override fun onCreate() {
        super.onCreate()

        // Экземпляр default SharedPreferences берём один раз при старте процесса
        // (Application.onCreate выполняется до первой Activity и до включения
        // StrictMode в MainActivity.onCreate) и сохраняем для всего приложения:
        // каждый новый вызов getDefaultSharedPreferences() создаёт свой ContextImpl,
        // который делает дисковые проверки (ensurePrivateDirExists/File.exists)
        // и даёт DiskReadViolation на главном потоке.
        defaultPrefs = getSharedPreferences("${packageName}_preferences", MODE_PRIVATE)
        // Локаль кэшируем синхронно прямо при старте процесса, чтобы кэш был готов
        // для BaseActivity.onCreate любой Activity.
        LanguageUtils.cacheChoosedLocale(defaultPrefs)
        ThemeHelper.cacheAccent(defaultPrefs)
        ManualEnableStore.init(defaultPrefs)
        RootUtil.syncChannelFromPrefs(defaultPrefs)
        UpdateCheckerHelper.initFromPrefs(defaultPrefs)

        // Страховка для обновлений со старых версий: раньше иконкой лаунчера
        // управляли через setComponentEnabledSetting (MainActivity/MainDarkActivity),
        // и MainActivity мог остаться в явном состоянии DISABLED. Возвращаем её
        // в DEFAULT, иначе после отказа от алиасов лаунчер не увидит приложение.
        try {
            val pm = packageManager
            val launcherComponent = ComponentName(this, MainActivity::class.java)
            if (pm.getComponentEnabledSetting(launcherComponent) != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
                pm.setComponentEnabledSetting(
                    launcherComponent,
                    PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                    PackageManager.DONT_KILL_APP
                )
            }
        } catch (_: Exception) {
            // Некритично: на свежей установке компонент уже в DEFAULT.
        }

        // Prognosis: чтение SharedPreferences и externalCacheDir на главном потоке
        // вызывает дисковые StrictMode-нарушения и тормозит старт Activity (~290 мс
        // на чтение темы). Прогреваем кеши в фоновом потоке при старте процесса.
        val processStartMs = System.currentTimeMillis()
        thread(start = true) {
            val extCachePath = DataFileHelper.getExternalCachePath(this)
            DataFileHelper.getTempDBPath(this)
            DataFileHelper.getTempDBWalPath(this)
            DataFileHelper.getTempSPfrefsPath(this)
            defaultPrefs.all
            cleanupOrphanCacheFiles(extCachePath, processStartMs)
        }


        mDefaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(this)
        registerScreenTracker()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        ApkIconLoader.trimMemoryIfCreated(level)
        ComponentInspector.trimMemory(level)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        ApkIconLoader.clearCacheIfCreated()
        ComponentInspector.clearCache()
    }

    /**
     * Удаляет осиротевшие временные файлы, оставшиеся после принудительного закрытия
     * процесса (когда `MainActivity.onDestroy()` / `Fragment.onDestroy()` не выполнились).
     * Вызывается один раз на старте процесса в фоновом потоке, до открытия экранов.
     */
    private fun cleanupOrphanCacheFiles(extCachePath: String?, processStartMs: Long) {
        try {
            if (!extCachePath.isNullOrEmpty()) {
                val extDir = File(extCachePath)
                if (extDir.isDirectory) {
                    for (name in ORPHAN_EXT_CACHE_FILES) {
                        val file = File(extDir, name)
                        if (file.exists() && file.lastModified() < processStartMs) {
                            file.delete()
                        }
                    }
                    cleanupOrphanTempDirs(extDir, processStartMs)
                }
            }
            val internalCache = cacheDir
            if (internalCache != null && internalCache.isDirectory) {
                cleanupOrphanTempDirs(internalCache, processStartMs)
                val logsDir = File(internalCache, "logs")
                if (logsDir.isDirectory) {
                    val cutoff = processStartMs - LOG_CACHE_MAX_AGE_MS
                    logsDir.listFiles()?.forEach { f ->
                        if (f.isFile && f.lastModified() < cutoff) {
                            f.delete()
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // Фоновая очистка кэша некритична.
        }
    }

    private fun cleanupOrphanTempDirs(parentDir: File, processStartMs: Long) {
        parentDir.listFiles()?.forEach { entry ->
            if (entry.isDirectory &&
                entry.lastModified() < processStartMs &&
                (entry.name.startsWith(IFW_SNAPSHOT_PREFIX) || UUID_DIR_REGEX.matches(entry.name))
            ) {
                DataFileHelper.deleteFile(entry)
            }
        }
    }

    private fun registerScreenTracker() {
        val fragmentCallbacks = object : FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentResumed(fm: FragmentManager, f: Fragment) {
                val activityName = f.activity?.javaClass?.simpleName
                val fragmentName = f.javaClass.simpleName
                CrashReportHelper.lastScreenName = if (activityName != null) {
                    "$activityName/$fragmentName"
                } else {
                    fragmentName
                }
            }
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var startedActivityCount = 0
            private var isChangingConfigurations = false
            private var hasStoppedInBackground = false

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (activity is FragmentActivity) {
                    activity.supportFragmentManager.registerFragmentLifecycleCallbacks(fragmentCallbacks, true)
                }
            }

            override fun onActivityResumed(activity: Activity) {
                if (activity !is FragmentActivity) {
                    CrashReportHelper.lastScreenName = activity.javaClass.simpleName
                } else if (CrashReportHelper.lastScreenName == null) {
                    CrashReportHelper.lastScreenName = activity.javaClass.simpleName
                }
            }

            override fun onActivityStarted(activity: Activity) {
                val returningFromBackground = startedActivityCount == 0 && !isChangingConfigurations
                isChangingConfigurations = false
                startedActivityCount++
                if (hasStoppedInBackground && returningFromBackground) {
                    hasStoppedInBackground = false
                    RootUtil.onAppReturnedToForeground(appScope)
                }
            }

            override fun onActivityPaused(activity: Activity) {}

            override fun onActivityStopped(activity: Activity) {
                isChangingConfigurations = activity.isChangingConfigurations
                startedActivityCount = max(0, startedActivityCount - 1)
                if (startedActivityCount == 0 && !isChangingConfigurations) {
                    hasStoppedInBackground = true
                }
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    override fun uncaughtException(t: Thread, e: Throwable) {
        handleException(t, e)
        if (mDefaultHandler != null) {
            mDefaultHandler!!.uncaughtException(t, e)
        } else {
            Process.killProcess(Process.myPid())
            exitProcess(1)
        }
    }

    private fun handleException(thread: Thread, ex: Throwable?) {
        if (ex == null) {
            return
        }
        collectDeviceInfo(this)
        CrashReportHelper.savePendingCrash(this, thread, ex)
        try {
            Log.e(TAG, "[crash info]", ex)
        } catch (_: Throwable) {
            Log.e(TAG, "Failed to log crash info", ex)
        }
    }

    private fun collectDeviceInfo(ctx: Context) {
        val sb = StringBuilder()
        try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            if (pi != null) {
                val versionName: String = (if (pi.versionName == null) "null" else pi.versionName)!!
                val versionCode = pi.longVersionCode
                sb.append("appVerCode:").append(versionCode)
                    .append(",appVerName:").append(versionName).append(",")
            }
        } catch (e: PackageManager.NameNotFoundException) {
            Log.e(TAG, "Error collecting package info", e)
        }
        sb.append("model:").append(Build.MODEL).append(",sysVerCode:")
            .append(Build.VERSION.SDK_INT).append(",sysVerName:")
            .append(Build.VERSION.RELEASE)
        Log.e(TAG, "[crash device info] $sb")
    }

    companion object {
        private const val TAG = "MatApp"
        private const val IFW_SNAPSHOT_PREFIX = "ifw_snapshot_"
        private const val LOG_CACHE_MAX_AGE_MS = 3L * 24 * 60 * 60 * 1000
        private val ORPHAN_EXT_CACHE_FILES = arrayOf(
            "temp2.db",
            "temp2.db-wal",
            "temp2.db-shm",
            "temp2.xml",
            "process_result"
        )
        private val UUID_DIR_REGEX =
            Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        // Общий in-memory экземпляр дефолтных префов; инициализируется в onCreate
        // раньше любого обращения к нему из Activity/Service/Fragment.
        lateinit var defaultPrefs: SharedPreferences

        // Процессный scope для фоновой очистки/коротких задач вне жизненного цикла экрана.
        val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        @JvmStatic
        fun getPrefs(context: Context): SharedPreferences {
            if (::defaultPrefs.isInitialized) return defaultPrefs
            val appCtx = context.applicationContext ?: context
            return appCtx.getSharedPreferences("${appCtx.packageName}_preferences", MODE_PRIVATE).also {
                defaultPrefs = it
            }
        }
    }
}
