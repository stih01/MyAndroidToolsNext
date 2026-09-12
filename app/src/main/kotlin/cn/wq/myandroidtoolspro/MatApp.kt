package cn.wq.myandroidtoolspro

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.preference.PreferenceManager
import cn.wq.myandroidtoolspro.helper.LanguageUtils
import cn.wq.myandroidtoolspro.helper.Utils
import kotlin.concurrent.thread
import kotlin.system.exitProcess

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
        defaultPrefs = PreferenceManager.getDefaultSharedPreferences(this)
        // Локаль кэшируем синхронно прямо при старте процесса, чтобы кэш был готов
        // для BaseActivity.onCreate любой Activity.
        LanguageUtils.cacheChoosedLocale(defaultPrefs)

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
            Utils.getExternalCachePath(this)
            Utils.getTempDBPath(this)
            Utils.getTempDBWalPath(this)
            Utils.getTempSPfrefsPath(this)
            PreferenceManager.getDefaultSharedPreferences(this).all
        }


        mDefaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(this)
    }

    override fun uncaughtException(t: Thread, e: Throwable) {
        handleException(e)
        if (mDefaultHandler != null) {
            mDefaultHandler!!.uncaughtException(t, e)
        } else {
            Process.killProcess(Process.myPid())
            exitProcess(1)
        }
    }

    private fun handleException(ex: Throwable?) {
        if (ex == null) {
            return
        }
        collectDeviceInfo(this)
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
    }
}
