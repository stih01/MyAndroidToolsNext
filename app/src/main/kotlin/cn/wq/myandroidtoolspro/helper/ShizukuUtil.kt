package cn.wq.myandroidtoolspro.helper

import android.content.pm.PackageManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
import java.io.BufferedReader
import java.io.InputStreamReader

object ShizukuUtil {
    private const val TAG = "ShizukuUtil"

    /**
     * Запуск команды через [Shizuku] (`sh -c cmd`).
     *
     * ВАЖНО: в shizuku-api 13.1.x метод `Shizuku.newProcess(String[], String[], String)`
     * объявлен private и deprecated (заявлено удаление в API 14), поэтому вызывается
     * через рефлексию. Чтобы R8 не переименовал метод в release-сборке (иначе
     * рефлексия по имени упадёт с NoSuchMethodException), в proguard-rules.pro есть
     * keep-правило для этого метода.
     *
     * @throws NoSuchMethodException если API библиотеки изменился
     * @throws IllegalStateException если Shizuku не подключён / binder недоступен
     */
    @JvmStatic
    fun newShizukuProcess(cmd: String): Process {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        method.isAccessible = true
        return method.invoke(
            null,
            arrayOf("sh", "-c", cmd),
            null,
            null
        ) as Process
    }

    /**
     * Выполняет команду через Shizuku и возвращает объединённый вывод
     * (stdout + stderr).
     *
     * Возвращает `null` при любой ошибке (включая недоступность Shizuku),
     * а не пустой список. Пустой список означает «команда выполнена, но
     * вывода нет». Это позволяет вызывающей стороне отличать недоступность
     * канала от корректного результата: например, `ProcessFragment`
     * показывает подпись об ошибке именно при `null`.
     */
    @JvmStatic
    fun runShizukuCommandForAllResult(cmd: String?): MutableList<String?>? {
        val result: MutableList<String?> = ArrayList()
        try {
            val process = newShizukuProcess(cmd!!)
            var line: String?
            BufferedReader(InputStreamReader(process.inputStream)).use { stdout ->
                while ((stdout.readLine().also { line = it }) != null) {
                    result.add(line)
                }
            }
            BufferedReader(InputStreamReader(process.errorStream)).use { stderr ->
                while ((stderr.readLine().also { line = it }) != null) {
                    result.add(line)
                }
            }
            process.waitFor()
        } catch (e: Exception) {
            Log.e(TAG, "Shizuku command error", e)
            return null
        }
        return result
    }

    /**
     * Результат выполнения команды через Shizuku с раздельными stdout/stderr
     * и кодом возврата процесса.
     */
    class ShizukuResult(
        @JvmField val exitCode: Int,
        @JvmField val out: MutableList<String>,
        @JvmField val err: MutableList<String>
    )

    /**
     * Выполняет команду через Shizuku и возвращает результат с раздельными
     * stdout/stderr и кодом возврата. Возвращает null, если Shizuku недоступен
     * или произошла ошибка (исключение при запуске/чтении).
     */
    @JvmStatic
    fun runShizukuCommandForFullResult(cmd: String?): ShizukuResult? {
        return try {
            val process = newShizukuProcess(cmd!!)
            val out: MutableList<String> = ArrayList()
            BufferedReader(InputStreamReader(process.inputStream)).use { stdout ->
                while (true) {
                    val l = stdout.readLine() ?: break
                    out.add(l)
                }
            }
            val err: MutableList<String> = ArrayList()
            BufferedReader(InputStreamReader(process.errorStream)).use { stderr ->
                while (true) {
                    val l = stderr.readLine() ?: break
                    err.add(l)
                }
            }
            val exitCode = process.waitFor()
            ShizukuResult(exitCode, out, err)
        } catch (e: Exception) {
            Log.e(TAG, "Shizuku command error", e)
            null
        }
    }

    /**
     * Проверяет, авторизован ли Shizuku.
     *
     * @return true, если Shizuku авторизован, иначе false
     */
    @JvmStatic
    suspend fun isAuthorised(): Boolean {
        return withContext(Dispatchers.IO) {
            var isAuthorized = false
            try {
                if (Shizuku.pingBinder()) {
                    isAuthorized =
                        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Shizuku check error", e)
            }
            isAuthorized
        }
    }

    /**
     * Проверяет, установлен ли Shizuku Manager (пакет `moe.shizuku.privileged.api`).
     *
     * Позволяет отличить сценарий «Shizuku не установлен» от сценария «установлен,
     * но сервис не запущен / binder не получен», чтобы показывать пользователю
     * корректную подсказку вместо единственного «Please install Shizuku Manager».
     *
     * @return true, если Shizuku Manager установлен, иначе false
     */
    @JvmStatic
    suspend fun isShizukuInstalled(pm: PackageManager): Boolean {
        return withContext(Dispatchers.IO) {
            var installed = false
            try {
                pm.getPackageInfo(ShizukuProvider.MANAGER_APPLICATION_ID, 0)
                installed = true
            } catch (_: PackageManager.NameNotFoundException) {
                // Shizuku Manager не установлен.
            } catch (e: Throwable) {
                Log.e(TAG, "Shizuku installed check error", e)
            }
            installed
        }
    }
}
