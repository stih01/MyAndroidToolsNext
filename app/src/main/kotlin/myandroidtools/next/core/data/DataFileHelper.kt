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

        val qSrc = RootUtil.quoteSh(fullPath)
        val qTemp = RootUtil.quoteSh(tempPath)
        val rawCmd = if (!hasWal) {
            "cat $qSrc > $qTemp"
        } else {
            val qSrcWal = RootUtil.quoteSh("$fullPath-wal")
            val qTempWal = RootUtil.quoteSh(tempWalPath)
            "cat $qSrc > $qTemp && if [ -f $qSrcWal ]; then cat $qSrcWal > $qTempWal; fi"
        }
        return RootUtil.runRootCommand(RootUtil.wrapRootFsCommand(rawCmd))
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
            val walFile = File(cacheWalPath)
            val targetWalFile = File("$fullPath-wal")
            val targetShmFile = File("$fullPath-shm")
            if (walFile.exists()) {
                walFile.copyTo(targetWalFile, overwrite = true)
                if (targetShmFile.exists()) targetShmFile.delete()
            } else if (hasWal) {
                if (targetWalFile.exists()) targetWalFile.delete()
                if (targetShmFile.exists()) targetShmFile.delete()
            }
            return
        }

        val qCache = RootUtil.quoteSh(cachePath)
        val qTarget = RootUtil.quoteSh(fullPath)
        val qCacheWal = RootUtil.quoteSh(cacheWalPath)
        val qTargetWal = RootUtil.quoteSh("$fullPath-wal")
        val qTargetShm = RootUtil.quoteSh("$fullPath-shm")

        // SQLite при закрытии соединения часто делает checkpoint и удаляет temp2.db-wal.
        // Поэтому проверяем наличие temp2.db-wal по факту: если он есть — копируем его,
        // иначе (при исходном hasWal) удаляем устаревшие -wal/-shm на стороне источника,
        // чтобы не оставить пустой/старый WAL.
        val rawCmd = buildString {
            append("cat ").append(qCache).append(" > ").append(qTarget)
            append(" && if [ -f ").append(qCacheWal).append(" ]; then ")
            append("cat ").append(qCacheWal).append(" > ").append(qTargetWal)
            append(" && rm -f ").append(qTargetShm)
            if (hasWal) {
                append("; else rm -f ").append(qTargetWal).append(' ').append(qTargetShm)
            }
            append("; fi")
        }
        val result = RootUtil.runRootCommand(RootUtil.wrapRootFsCommand(rawCmd))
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
