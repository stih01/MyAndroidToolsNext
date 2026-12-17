package myandroidtools.next.core.data

import android.content.Context
import android.util.Log
import myandroidtools.next.core.privileges.RootUtil
import java.io.File

/**
 * Работа с временными файлами БД/SharedPreferences в кэше приложения,
 * их копирование через root-shell и экранирование SQL-идентификаторов.
 */
object DataFileHelper {
    private const val TAG = "DataFileHelper"

    @Volatile
    private var mTempDBPath: String? = null

    @Volatile
    private var mTempDBWalPath: String? = null

    @Volatile
    private var mTempSPfrefsPath: String? = null

    @Volatile
    private var mExternalCachePath: String? = null

    // Кэшируем путь к externalCacheDir: на MIUI каждый вызов делает дисковую проверку до ~600 мс.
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

    fun getTempSPfrefsPath(context: Context): String {
        var path = mTempSPfrefsPath
        if (path == null) {
            path = context.externalCacheDir.toString() + "/temp2.xml"
            mTempSPfrefsPath = path
        }
        return path
    }

    fun getExternalCachePath(context: Context): String? {
        var path = mExternalCachePath
        if (path == null) {
            path = context.externalCacheDir?.absolutePath
            mExternalCachePath = path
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

        val cmd = RootUtil.wrapRootFsCommand("cat ${RootUtil.quoteSh(fullPath)} > ${RootUtil.quoteSh(tempPath)}")
        if (!hasWal) return RootUtil.runRootCommand(cmd)
        val cmdWal = RootUtil.wrapRootFsCommand("cat ${RootUtil.quoteSh("$fullPath-wal")} > ${RootUtil.quoteSh(tempWalPath)}")
        return RootUtil.runRootCommand(cmd, cmdWal)
    }

    /**
     * Копирует временный файл БД (и -wal при наличии) обратно в источник.
     * Для root-путей использует `RootUtil.wrapRootFsCommand` и экранирование через `RootUtil.quoteSh`.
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

        val cmd1 = RootUtil.wrapRootFsCommand("cat ${RootUtil.quoteSh(cachePath)} > ${RootUtil.quoteSh(fullPath)}")
        val result: Boolean = if (!hasWal) {
            RootUtil.runRootCommand(cmd1)
        } else {
            val cmd2 = RootUtil.wrapRootFsCommand("cat ${RootUtil.quoteSh(cacheWalPath)} > ${RootUtil.quoteSh("$fullPath-wal")}")
            RootUtil.runRootCommand(cmd1, cmd2)
        }
        if (!result) throw Exception("Save Failed")
    }

    /** Рекурсивно удаляет файл или каталог. */
    fun deleteFile(file: File?) {
        if (file == null || !file.exists()) return
        if (file.isDirectory) {
            val files = file.listFiles()
            if (files != null) {
                for (f in files) deleteFile(f)
            }
        }
        file.delete()
    }

    /** Безопасное экранирование SQL-идентификатора (таблицы/столбца) для SQLite. */
    @JvmStatic
    fun quoteSqlId(identifier: String): String = "`" + identifier.replace("`", "``") + "`"
}
