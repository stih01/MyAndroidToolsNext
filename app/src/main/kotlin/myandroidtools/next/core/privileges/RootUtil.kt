package myandroidtools.next.core.privileges

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.widget.Toast
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import myandroidtools.next.MatApp
import myandroidtools.next.R
import myandroidtools.next.core.ui.base.BaseActivity
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

/**
 * Управление root-сессией `libsu`, определением активного канала привилегий
 * и выполнением привилегированных shell-команд.
 */
object RootUtil {
    private const val TAG = "RootUtil"
    private val PM_DISABLE_ERROR_PATTERN: Pattern =
        Pattern.compile("Component class [^ ]+ does not exist in [^ ]+")

    private val rootLock = Any()
    private val rootRefreshPending = AtomicBoolean(false)

    @Volatile
    private var cachedRootGranted: Boolean? = null

    @Volatile
    private var cachedRootFsPrefix: String? = null

    private val _rootStateFlow = MutableStateFlow<Boolean?>(null)
    val rootStateFlow: StateFlow<Boolean?> = _rootStateFlow.asStateFlow()

    private val _channelFlow = MutableStateFlow(BaseActivity.PM_CHANNEL_ROOT_COMMAND)
    val channelFlow: StateFlow<Int> = _channelFlow.asStateFlow()

    /** Синхронизирует поток канала с кэшем настроек при старте процесса. */
    fun syncChannelFromPrefs(prefs: android.content.SharedPreferences) {
        _channelFlow.value = prefs.getInt(
            BaseActivity.PREFERENCE_PM_CHANNER,
            BaseActivity.PM_CHANNEL_ROOT_COMMAND
        )
    }

    /** Уведомляет подписчиков о переключении канала управления. */
    fun notifyChannelChanged(channel: Int) {
        _channelFlow.value = channel
    }

    /** Возвращает `true`, если в настройках выбран канал Shizuku. */
    fun isPmByShizuku(context: Context): Boolean {
        return MatApp.getPrefs(context).getInt(
            BaseActivity.PREFERENCE_PM_CHANNER,
            BaseActivity.PM_CHANNEL_ROOT_COMMAND
        ) == BaseActivity.PM_CHANNEL_SHIZUKU
    }

    /** Возвращает `true`, если в настройках выбран канал IFW. */
    fun isPmByIfw(context: Context): Boolean {
        return MatApp.getPrefs(context).getInt(
            BaseActivity.PREFERENCE_PM_CHANNER,
            BaseActivity.PM_CHANNEL_ROOT_COMMAND
        ) == BaseActivity.PM_CHANNEL_IFW
    }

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

    /** Проверяет доступ к root и при его отсутствии показывает toast с ошибкой. */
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

    /** Выполняет команду от имени root и возвращает строки stdout (или `null`, если root недоступен). */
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

    /** Выполняет команду в текущей кэшированной shell-сессии без повторной проверки root. */
    fun runCommandForResult(cmd: String): MutableList<String?> {
        return Shell.cmd(cmd).exec().out
    }

    /** Выполняет команду в обычном процессе приложения (без root). */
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
            Log.e(TAG, "runCommandWithoutRoot error:", e)
            return null
        }
    }

    /** Проверяет успешность выполнения команды без root (код возврата 0). */
    fun runCommandWithoutRoot(cmd: String?): Boolean {
        try {
            val process = Runtime.getRuntime().exec(cmd)
            return process.waitFor() == 0
        } catch (_: Exception) {
            return false
        }
    }

    /** Выполняет одну или несколько команд от имени root; возвращает `true` при успехе. */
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

    /** Выполняет команду через `su` с mount-master и возвращает объединённый stdout+stderr. */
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
                    TAG,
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
            Log.e(TAG, "runProcess error:", e)
            return null
        }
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

    /** Выполняет пакетную команду `pm disable/enable` и анализирует stderr. */
    fun runMultiPmDisableCommand(command: String): Int =
        analyzePmDisableResult(Shell.cmd(command).exec().err)

    /**
     * Определяет, требуется ли `su -mm/-M/--mount-master -c` для доступа к приватным
     * каталогам `/data/user/0` (mount namespace). Рабочий префикс кэшируется на время
     * жизни процесса; при отказе root результат не кэшируется.
     */
    @JvmStatic
    fun getRootFsPrefix(): String {
        cachedRootFsPrefix?.let { return it }
        if (!isRootGrantedOrInit()) return ""

        val direct = runRootCommandForResult("ls -1 /data/user/0 2>/dev/null | head -n 6")
        if (direct != null && direct.size > 5) {
            cachedRootFsPrefix = ""
            return ""
        }

        val candidates = arrayOf("su -mm -c ", "su -M -c ", "su --mount-master -c ")
        for (candidate in candidates) {
            val diag = runRootCommandForResult(
                "${candidate}'ls -1 /data/user/0 2>/dev/null | head -n 6'"
            )
            if (diag != null && diag.size > 5) {
                cachedRootFsPrefix = candidate
                return candidate
            }
        }
        return ""
    }

    /** Безопасное экранирование аргумента для sh в одинарных кавычках. */
    @JvmStatic
    fun quoteSh(arg: String): String = "'" + arg.replace("'", "'\\''") + "'"

    /** Оборачивает shell-команду в `su -mm -c '...'`, если mount namespace требует `-mm`. */
    @JvmStatic
    fun wrapRootFsCommand(rawCommand: String): String {
        val prefix = getRootFsPrefix()
        return if (prefix.isEmpty()) rawCommand else "$prefix${quoteSh(rawCommand)}"
    }
}
