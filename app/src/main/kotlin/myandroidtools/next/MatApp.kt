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
import myandroidtools.next.core.system.CrashReportHelper
import myandroidtools.next.core.ui.theme.LanguageUtils
import myandroidtools.next.core.ui.theme.ThemeHelper
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.system.exitProcess
import myandroidtools.next.core.ui.base.BaseActivity
import myandroidtools.next.core.data.DataFileHelper
import myandroidtools.next.core.data.ManualEnableStore
import myandroidtools.next.core.privileges.RootUtil
import myandroidtools.next.debug.DebugPaletteBridge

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
        thread(start = true) {
            DataFileHelper.getExternalCachePath(this)
            DataFileHelper.getTempDBPath(this)
            DataFileHelper.getTempDBWalPath(this)
            DataFileHelper.getTempSPfrefsPath(this)
            defaultPrefs.all
        }


        mDefaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(this)
        registerScreenTracker()
        DebugPaletteBridge.init(this)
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
