package myandroidtools.next.core.privileges

import android.content.ComponentName
import android.content.Context
import android.text.TextUtils
import android.util.Log
import android.util.Xml
import androidx.collection.ArrayMap
import com.topjohnwu.superuser.Shell
import myandroidtools.next.core.model.BackupEntry
import myandroidtools.next.core.model.ComponentEntry
import myandroidtools.next.core.ui.list.AbstractComponentAdapter
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.File
import java.io.FileInputStream
import java.io.FileWriter
import java.io.IOException
import java.io.StringReader
import myandroidtools.next.core.data.DataFileHelper
import myandroidtools.next.core.system.AppLog
import java.util.UUID

object IfwUtil {
    const val COMPONENT_FLAG_ACTIVITY: Int = 0x01
    const val COMPONENT_FLAG_RECEIVER: Int = 0x10
    const val COMPONENT_FLAG_SERVICE: Int = 0x100
    const val COMPONENT_FLAG_ALL: Int = 0x111
    const val BACKUP_LOCAL_FILE_EXT: String = ".ifw"
    const val BACKUP_SYSTEM_FILE_EXT_OF_STANDARD: String = ".xml" // стандартный суффикс IFW-правил

    const val BACKUP_SYSTEM_FILE_EXT_OF_MINE: String =
        "\$$BACKUP_SYSTEM_FILE_EXT_OF_STANDARD" // суффикс IFW-файлов этого приложения ($.xml)
    private const val TAG = "IfwUtil"
    private const val SYSTEM_PROPERTY_EFS_ENABLED = "persist.security.efs.enabled"

    fun saveComponentIfw(
        context: Context,
        packageName: String,
        ifwEntry: IfwEntry?,
        adapter: AbstractComponentAdapter<out ComponentEntry?>,
        cType: Int,
        vararg positions: Int
    ): Boolean {
        return saveComponentIfw(
            context,
            packageName,
            ifwEntry,
            adapter,
            cType,
            null,
            *positions
        )
    }

    fun saveComponentIfw(
        context: Context,
        packageName: String,
        ifwEntry: IfwEntry?,
        adapter: AbstractComponentAdapter<out ComponentEntry?>,
        cType: Int,
        localTempDir: File?,
        vararg positions: Int
    ): Boolean {
        if (positions.isEmpty()) {
            return true
        }
        // Не перезаписываем /data/system/ifw, если не удалось прочитать существующие правила.
        if (ifwEntry == null || ifwEntry === IfwEntry.ROOT_ERROR || ifwEntry === IfwEntry.EMPTY) {
            return false
        }
        val componentMap = getComponentMapInIfwOrNull(cType, ifwEntry) ?: return false

        // Готовим изменённый снимок для пакета до записи на диск, чтобы при ошибке
        // сохранения состояние в памяти и локальный кэш не расходились с /data/system/ifw.
        val existingSet = componentMap[packageName]
        val updatedSet: MutableSet<String?> =
            if (existingSet != null) HashSet(existingSet) else HashSet()
        var changed = false
        for (pos in positions) {
            if (pos < 0 || pos >= adapter.itemCount) {
                continue
            }
            val entry = adapter.getItem(pos) ?: continue
            val cls = normalizeClassName(entry.packageName ?: packageName, entry.className)
                ?: continue
            if (entry.isIfwed) {
                if (updatedSet.remove(cls)) changed = true
            } else {
                if (updatedSet.add(cls)) changed = true
            }
        }
        if (!changed) {
            return true
        }

        val stagedEntry = IfwEntry().apply {
            copyPackageSet(ifwEntry.activityMap, activityMap, packageName)
            copyPackageSet(ifwEntry.receiverMap, receiverMap, packageName)
            copyPackageSet(ifwEntry.serviceMap, serviceMap, packageName)
            val targetMap = getComponentMapInIfwOrNull(cType, this)!!
            if (updatedSet.isEmpty()) {
                targetMap.remove(packageName)
            } else {
                targetMap[packageName] = updatedSet
            }
        }

        if (!saveIfwEntryToSystemFile(context, packageName, stagedEntry, localTempDir)) {
            return false
        }

        if (updatedSet.isEmpty()) {
            componentMap.remove(packageName)
        } else {
            componentMap[packageName] = updatedSet
        }
        return true
    }

    private fun copyPackageSet(
        source: Map<String, MutableSet<String?>>,
        target: MutableMap<String, MutableSet<String?>>,
        packageName: String
    ) {
        val set = source[packageName]
        if (!set.isNullOrEmpty()) {
            target[packageName] = HashSet(set)
        }
    }

    @Throws(IOException::class)
    fun saveComponentIfwToLocal(
        packageName: String,
        list: MutableList<BackupEntry>?,
        tempDir: String
    ) {
        if (list == null) {
            return
        }
        val ifwEntry = IfwEntry()
        for (entry in list) {
            val componentMap = getComponentMapInIfwOrNull(entry.cType, ifwEntry) ?: continue
            val cls = normalizeClassName(packageName, entry.className) ?: continue
            val componentSet: MutableSet<String?> =
                componentMap.computeIfAbsent(packageName) { _: String? -> HashSet() }
            componentSet.add(cls)
        }
        if (!isPackageIfwEmpty(packageName, ifwEntry)) {
            saveIfwEntryToLocalFile(packageName, ifwEntry, tempDir)
        }
    }

    private fun buildIfwEntryToString(
        sBuilder: StringBuilder,
        packageName: String,
        ifwEntry: IfwEntry
    ) {
        buildIfwEntryToString(sBuilder, packageName, ifwEntry.serviceMap, "service")
        buildIfwEntryToString(sBuilder, packageName, ifwEntry.activityMap, "activity")
        buildIfwEntryToString(sBuilder, packageName, ifwEntry.receiverMap, "broadcast")
    }

    private fun buildIfwEntryToString(
        sBuilder: StringBuilder,
        packageName: String,
        componentMap: MutableMap<String, MutableSet<String?>>?,
        tagName: String?
    ) {
        if (!componentMap.isNullOrEmpty()) {
            val set = componentMap[packageName]
            if (!set.isNullOrEmpty()) {
                val escapedPkg = escapeXmlAttr(packageName)
                val pkgPrefix = "$packageName."
                sBuilder.append("  <").append(tagName).append(" block=\"true\" log=\"false\">\n")
                for (className in set) {
                    val rawCls = className ?: continue
                    val shortOrFull = if (rawCls.startsWith(pkgPrefix)) {
                        rawCls.substring(packageName.length)
                    } else {
                        rawCls
                    }
                    sBuilder.append("    <component-filter name=\"")
                        .append(escapedPkg)
                        .append("/")
                        .append(escapeXmlAttr(shortOrFull))
                        .append("\" />\n")
                }
                sBuilder.append("  </").append(tagName).append(">\n")
            }
        }
    }

    private fun escapeXmlAttr(value: String): String {
        val sb = StringBuilder(value.length)
        for (ch in value) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun isPackageIfwEmpty(packageName: String, ifwEntry: IfwEntry): Boolean {
        return ifwEntry.serviceMap[packageName].isNullOrEmpty() &&
            ifwEntry.activityMap[packageName].isNullOrEmpty() &&
            ifwEntry.receiverMap[packageName].isNullOrEmpty()
    }

    private fun saveIfwEntryToSystemFile(
        context: Context,
        packageName: String,
        ifwEntry: IfwEntry,
        localTempDir: File?
    ): Boolean {
        if (isPackageIfwEmpty(packageName, ifwEntry)) {
            return removePackageIfwFromSystem(context, packageName, localTempDir)
        }
        val sBuilder = StringBuilder("<rules>\n")
        buildIfwEntryToString(sBuilder, packageName, ifwEntry)
        sBuilder.append("</rules>\n")

        return saveIfwStringToSystemFile(context, sBuilder.toString(), packageName, localTempDir)
    }

    private fun removePackageIfwFromSystem(
        context: Context,
        packageName: String,
        localTempDir: File?
    ): Boolean {
        val destPath = "$systemIfwDir${File.separator}$packageName$BACKUP_SYSTEM_FILE_EXT_OF_MINE"
        val cmd = RootUtil.wrapRootFsCommand("rm -f ${RootUtil.quoteSh(destPath)}")
        if (!RootUtil.runRootCommand(cmd)) {
            RootUtil.refreshRootAccess(force = true)
            return false
        }
        val tempFile = getLocalTempIfwFile(context, packageName, localTempDir)
        if (tempFile.exists()) {
            tempFile.delete()
        }
        return true
    }

    /**
     * Сохраняет правила одного пакета [packageName] из [ifwEntry] в `/data/system/ifw`.
     * Если у пакета не осталось заблокированных компонентов, удаляет системный файл `pkg.$.xml`.
     */
    fun savePackageIfwEntry(context: Context, packageName: String, ifwEntry: IfwEntry): Boolean {
        return saveIfwEntryToSystemFile(context, packageName, ifwEntry, null)
    }

    @JvmStatic
    fun saveIfwEntryToMySystemFile(context: Context, ifwEntry: IfwEntry): Boolean {
        val packageNameSet: MutableSet<String> = HashSet(ifwEntry.serviceMap.keys)
        packageNameSet.addAll(ifwEntry.receiverMap.keys)
        packageNameSet.addAll(ifwEntry.activityMap.keys)
        AppLog.debug(
            TAG,
            ("saveIfwEntryToMySystemFile:" + packageNameSet + "," + ifwEntry.serviceMap.keys + ","
                    + ifwEntry.receiverMap.keys + "," + ifwEntry.activityMap.keys)
        )
        for (pkg in packageNameSet) {
            val result = saveIfwEntryToSystemFile(context, pkg, ifwEntry, null)
            if (!result) {
                return false
            }
        }
        return true
    }

    @Throws(IOException::class)
    private fun saveIfwEntryToLocalFile(
        packageName: String,
        ifwEntry: IfwEntry,
        destDir: String?
    ) {
        val sBuilder = StringBuilder("<rules>\n")
        buildIfwEntryToString(sBuilder, packageName, ifwEntry)
        sBuilder.append("</rules>\n")

        saveIfwStringToLocalFile(sBuilder.toString(), packageName, destDir)
    }

    private fun saveIfwStringToSystemFile(
        context: Context,
        content: String,
        pkgName: String,
        localTempDir: File?
    ): Boolean {
        val tempFile = getLocalTempIfwFile(context, pkgName, localTempDir)
        val parentDir = tempFile.parentFile
        if (parentDir != null && !parentDir.exists() && !parentDir.mkdirs()) {
            Log.e(TAG, "Failed to create IFW cache dir: ${parentDir.absolutePath}")
            return false
        }
        val stagingFile = File(parentDir, "${tempFile.name}.tmp")
        val destPath = "$systemIfwDir${File.separator}$pkgName$BACKUP_SYSTEM_FILE_EXT_OF_MINE"
        try {
            stagingFile.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(content)
            }
            if (!copy(stagingFile, destPath)) {
                return false
            }
            if (tempFile.exists()) {
                tempFile.delete()
            }
            if (!stagingFile.renameTo(tempFile)) {
                stagingFile.copyTo(tempFile, overwrite = true)
            }
            return true
        } catch (e: Exception) {
            Log.e(TAG, "saveIfwStringToSystemFile error", e)
            AppLog.err(TAG, "saveIfwStringToSystemFile error", e)
            return false
        } finally {
            if (stagingFile.exists()) {
                stagingFile.delete()
            }
        }
    }

    @Throws(IOException::class)
    private fun saveIfwStringToLocalFile(content: String?, pkgName: String, destDir: String?) {
        val tempPath = destDir + File.separator + pkgName + BACKUP_SYSTEM_FILE_EXT_OF_MINE
        FileWriter(tempPath, false).use { writer ->
            writer.write(content)
            writer.flush()
        }
    }

    private fun copy(srcFile: File, destPath: String): Boolean {
        val qSrc = RootUtil.quoteSh(srcFile.absolutePath)
        val qDir = RootUtil.quoteSh(systemIfwDir)
        val qDest = RootUtil.quoteSh(destPath)
        val rawCmd =
            "if [ ! -d $qDir ]; then mkdir -p $qDir && chmod 700 $qDir || exit 1; fi; " +
                "(cp -f $qSrc $qDest || cat $qSrc > $qDest) && chmod 644 $qDest"
        val success = RootUtil.runRootCommand(RootUtil.wrapRootFsCommand(rawCmd))
        if (!success) {
            RootUtil.refreshRootAccess(force = true)
        }
        return success
    }

    /**
     * Копирует содержимое системного каталога IFW в [destDir].
     * Возвращает `true` при успехе (включая случай, когда системный каталог IFW ещё не создан),
     * и `false` при отсутствии root-прав или ошибке копирования.
     */
    @JvmStatic
    fun copySysIfwToTempDir(destDir: File): Boolean {
        if (!destDir.exists() && !destDir.mkdirs()) {
            return false
        }
        if (!RootUtil.isRootGrantedOrInit()) {
            return false
        }
        val qSysDir = RootUtil.quoteSh(systemIfwDir)
        val qDestDir = RootUtil.quoteSh(destDir.absolutePath)
        val rawCmd =
            "if [ -d $qSysDir ]; then " +
                "cp -fR $qSysDir/. $qDestDir || exit 1; " +
                "chmod 666 $qDestDir/* 2>/dev/null; " +
                "fi; exit 0"
        val success = RootUtil.runRootCommand(RootUtil.wrapRootFsCommand(rawCmd))
        if (!success) {
            RootUtil.refreshRootAccess(force = true)
        }
        return success
    }

    @JvmStatic
    fun copyToIfwDir(srcDir: File): Boolean {
        if (!RootUtil.isRootGrantedOrInit()) {
            return false
        }
        val files = srcDir.listFiles { file ->
            file.isFile && (
                file.name.endsWith(BACKUP_SYSTEM_FILE_EXT_OF_MINE) ||
                    file.name.endsWith(BACKUP_SYSTEM_FILE_EXT_OF_STANDARD)
                )
        } ?: return false
        if (files.isEmpty()) {
            return true
        }
        val qDestDir = RootUtil.quoteSh(systemIfwDir)
        val rawCmd = buildString {
            append("if [ ! -d ").append(qDestDir).append(" ]; then ")
            append("mkdir -p ").append(qDestDir).append(" && chmod 700 ").append(qDestDir)
            append(" || exit 1; fi; ")
            for (f in files) {
                val qSrcFile = RootUtil.quoteSh(f.absolutePath)
                val qTarget = RootUtil.quoteSh("$systemIfwDir${File.separator}${f.name}")
                append("(cp -f ").append(qSrcFile).append(' ').append(qTarget)
                append(" || cat ").append(qSrcFile).append(" > ").append(qTarget)
                append(") && chmod 644 ").append(qTarget).append(" || exit 1; ")
            }
        }
        val success = RootUtil.runRootCommand(RootUtil.wrapRootFsCommand(rawCmd))
        if (!success) {
            RootUtil.refreshRootAccess(force = true)
        }
        return success
    }

    private val isEncryptedFilesystemEnabled: Boolean
        get() {
            return try {
                val result = RootUtil.runCommandForResult("getprop $SYSTEM_PROPERTY_EFS_ENABLED")
                val value = result.firstOrNull()?.trim()
                value == "1" || value == "true"
            } catch (e: Exception) {
                Log.e(TAG, "isEncryptedFilesystemEnabled error", e)
                AppLog.err(
                    TAG,
                    "isEncryptedFilesystemEnabled error",
                    e
                )
                false
            }
        }

    private fun getDirectoryPath(variableName: String, defaultPath: String?): String? {
        val path = System.getenv(variableName)
        return path ?: defaultPath
    }

    @Volatile
    private var cachedSystemIfwDir: String? = null

    val systemIfwDir: String
        get() {
            cachedSystemIfwDir?.let { return it }
            val baseDir: String? = if (isEncryptedFilesystemEnabled) {
                getDirectoryPath("ANDROID_SECURE_DATA", "/data/secure")
            } else {
                getDirectoryPath("ANDROID_DATA", "/data")
            }
            return (baseDir + File.separator + "system" + File.separator + "ifw").also {
                cachedSystemIfwDir = it
            }
        }

    @JvmStatic
    @JvmOverloads
    @Throws(Exception::class)
    fun loadIfwFileForPkg(
        context: Context,
        packageName: String,
        cType: Int,
        loadLocalFirst: Boolean,
        persistLocalCache: Boolean = true
    ): IfwEntry {
        val tempFile = if (loadLocalFirst || persistLocalCache) {
            getLocalTempIfwFile(context, packageName, null)
        } else {
            null
        }
        if (!loadLocalFirst) {
            if (!RootUtil.isRootGrantedOrInit()) {
                return IfwEntry.ROOT_ERROR
            }
            val sysPath = "$systemIfwDir${File.separator}$packageName$BACKUP_SYSTEM_FILE_EXT_OF_MINE"
            val qSys = RootUtil.quoteSh(sysPath)
            val readCmd = RootUtil.wrapRootFsCommand("if [ -f $qSys ]; then cat $qSys; fi")
            val shellResult = Shell.cmd(readCmd).exec()
            if (!shellResult.isSuccess) {
                RootUtil.refreshRootAccess(force = true)
                return IfwEntry.ROOT_ERROR
            }
            val lines = shellResult.out
            if (lines.isEmpty()) {
                if (tempFile != null && tempFile.exists()) {
                    tempFile.delete()
                }
                return IfwEntry()
            }
            val xml = buildString(lines.size * 64) {
                for (line in lines) {
                    if (line != null) {
                        append(line).append('\n')
                    }
                }
            }
            if (persistLocalCache && tempFile != null) {
                tempFile.parentFile?.mkdirs()
                tempFile.writeText(xml, Charsets.UTF_8)
            }
            return parseIfwXml(null, cType, packageName, xml)
        }

        return parseIfwFile(cType, packageName, tempFile!!)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun loadAllIfwFile(cType: Int, ifwTempDir: File, loadLocalFirst: Boolean): IfwEntry {
        if (!ifwTempDir.exists() && !ifwTempDir.mkdirs()) {
            throw IOException("Failed to create temp dir: ${ifwTempDir.absolutePath}")
        }

        if (!loadLocalFirst) {
            if (!copySysIfwToTempDir(ifwTempDir)) {
                return IfwEntry.ROOT_ERROR
            }
        }

        val ifw = IfwEntry()
        val files = ifwTempDir.listFiles() ?: return ifw
        for (f in files) {
            if (f.isDirectory) {
                DataFileHelper.deleteFile(f)
                continue
            }

            if (!loadLocalFirst) {
                if (!f.name.endsWith(BACKUP_SYSTEM_FILE_EXT_OF_MINE)) {
                    f.delete()
                } else {
                    val name = f.name.substring(
                        0,
                        f.name.length - BACKUP_SYSTEM_FILE_EXT_OF_MINE.length
                    ) + BACKUP_LOCAL_FILE_EXT
                    val newF = File(f.parentFile, name)
                    if (newF.exists()) {
                        newF.delete()
                    }
                    if (!f.renameTo(newF)) {
                        f.copyTo(newF, overwrite = true)
                        f.delete()
                    }
                    parseIfwFile(ifw, cType, null, newF)
                }
            } else {
                if (!f.name.endsWith(BACKUP_LOCAL_FILE_EXT)) {
                    f.delete()
                } else {
                    parseIfwFile(ifw, cType, null, f)
                }
            }
        }

        return ifw
    }

    private fun getComponentMapInIfwOrNull(
        cType: Int,
        ifwEntry: IfwEntry
    ): MutableMap<String, MutableSet<String?>>? {
        return when (cType) {
            COMPONENT_FLAG_SERVICE -> ifwEntry.serviceMap
            COMPONENT_FLAG_ACTIVITY -> ifwEntry.activityMap
            COMPONENT_FLAG_RECEIVER -> ifwEntry.receiverMap
            else -> null
        }
    }

    private fun normalizeClassName(packageName: String, className: String?): String? {
        if (className.isNullOrEmpty()) return null
        return when {
            className.startsWith(".") -> packageName + className
            !className.contains('.') -> "$packageName.$className"
            else -> className
        }
    }

    fun ifwFlagForComponentType(componentType: Int): Int? = when (componentType) {
        0 -> COMPONENT_FLAG_SERVICE
        1 -> COMPONENT_FLAG_RECEIVER
        2 -> COMPONENT_FLAG_ACTIVITY
        else -> null
    }

    /**
     * Загружает снимок всех IFW-правил из `/data/system/ifw` во временную папку и сразу очищает её.
     */
    fun loadAllIfwSnapshot(context: Context, cType: Int): IfwEntry? {
        val appCtx = context.applicationContext
        val cacheBase = DataFileHelper.getExternalCachePath(appCtx) ?: appCtx.cacheDir.absolutePath
        val tempDir = File(cacheBase, "ifw_snapshot_${UUID.randomUUID()}")
        return try {
            loadAllIfwFile(cType, tempDir, false)
        } catch (e: Exception) {
            Log.e(TAG, "loadAllIfwSnapshot failed", e)
            null
        } finally {
            try {
                DataFileHelper.deleteFile(tempDir)
            } catch (_: Throwable) {
            }
        }
    }

    fun isComponentInIfw(
        packageName: String,
        className: String?,
        cType: Int,
        ifwEntry: IfwEntry?
    ): Boolean {
        if (ifwEntry == null || ifwEntry.status < 0) {
            return false
        }

        val componentMap = getComponentMapInIfwOrNull(cType, ifwEntry) ?: return false
        val normalized = normalizeClassName(packageName, className) ?: return false
        val set = componentMap[packageName] ?: return false
        return set.contains(normalized) || set.contains(className)
    }

    private fun getLocalTempIfwFile(
        context: Context,
        packageName: String,
        localTempDir: File?
    ): File {
        val dir = localTempDir
            ?: (DataFileHelper.getExternalCachePath(context)?.let(::File) ?: context.cacheDir)
        return File(dir, packageName + BACKUP_LOCAL_FILE_EXT)
    }

    @Throws(Exception::class)
    fun parseIfwFile(cType: Int, packageName: String?, tempPath: File): IfwEntry {
        return parseIfwFile(null, cType, packageName, tempPath)
    }

    @Throws(Exception::class)
    fun parseIfwXml(ifw: IfwEntry?, cType: Int, packageName: String?, xmlContent: String): IfwEntry {
        val result = ifw ?: IfwEntry()
        if (xmlContent.isEmpty()) {
            return result
        }
        val parser = Xml.newPullParser()
        StringReader(xmlContent).use { reader ->
            parser.setInput(reader)
            parseIfwParser(parser, result, cType, packageName)
        }
        return result
    }

    @JvmStatic
    @Throws(Exception::class)
    fun parseIfwFile(ifw: IfwEntry?, cType: Int, packageName: String?, tempPath: File): IfwEntry {
        val result = ifw ?: IfwEntry()
        if (!tempPath.exists() || tempPath.length() == 0L) {
            return result
        }
        val parser = Xml.newPullParser()
        FileInputStream(tempPath).use { input ->
            parser.setInput(input, "UTF-8")
            parseIfwParser(parser, result, cType, packageName)
        }
        return result
    }

    @Throws(XmlPullParserException::class, IOException::class)
    private fun parseIfwParser(
        parser: XmlPullParser,
        result: IfwEntry,
        cType: Int,
        packageName: String?
    ) {
        var type: Int
        while ((parser.next().also { type = it }) != XmlPullParser.END_DOCUMENT) {
            if (type == XmlPullParser.START_TAG && "rules" != parser.name) {
                if (((cType and COMPONENT_FLAG_ACTIVITY) > 0) && ("activity" == parser.name)) {
                    parseComponent(parser, packageName, result.activityMap)
                } else if (((cType and COMPONENT_FLAG_RECEIVER) > 0) && ("broadcast" == parser.name)) {
                    parseComponent(parser, packageName, result.receiverMap)
                } else if (((cType and COMPONENT_FLAG_SERVICE) > 0) && ("service" == parser.name)) {
                    parseComponent(parser, packageName, result.serviceMap)
                }
            }
        }
    }

    @Throws(XmlPullParserException::class, IOException::class)
    private fun skipCurrentTag(parser: XmlPullParser) {
        val depth = parser.depth
        var type: Int
        while ((parser.next().also { type = it }) != XmlPullParser.END_DOCUMENT) {
            if (type == XmlPullParser.END_TAG && parser.depth <= depth) {
                return
            }
        }
    }

    private fun parseComponent(
        parser: XmlPullParser,
        packageName: String?,
        map: MutableMap<String, MutableSet<String?>>
    ) {
        if ("true" != parser.getAttributeValue(null, "block")) {
            try {
                skipCurrentTag(parser)
            } catch (e: Exception) {
                Log.e(TAG, "skipCurrentTag error", e)
            }
            return
        }
        val depth = parser.depth
        var type: Int
        try {
            while ((parser.next().also { type = it }) != XmlPullParser.END_DOCUMENT &&
                (type != XmlPullParser.END_TAG || parser.depth > depth)
            ) {
                if (type == XmlPullParser.END_TAG || type == XmlPullParser.TEXT) {
                    continue
                }
                if ("component-filter" == parser.name) {
                    val cName = parser.getAttributeValue(null, "name")
                    val c = ComponentName.unflattenFromString(cName)
                    if (c != null && (TextUtils.isEmpty(packageName)
                                || (TextUtils.equals(c.packageName, packageName)))
                    ) {
                        val normalized = normalizeClassName(c.packageName, c.className) ?: continue
                        val set: MutableSet<String?> =
                            map.computeIfAbsent(c.packageName) { _: String? -> HashSet() }
                        set.add(normalized)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "parseComponent error", e)
        }
    }

    class IfwEntry {
        val activityMap: MutableMap<String, MutableSet<String?>> =
            ArrayMap()
        val receiverMap: MutableMap<String, MutableSet<String?>> =
            ArrayMap()
        val serviceMap: MutableMap<String, MutableSet<String?>> =
            ArrayMap()

        @JvmField
        var status: Int = 0

        fun clear() {
            activityMap.clear()
            receiverMap.clear()
            serviceMap.clear()
        }

        companion object {
            @JvmField
            val ROOT_ERROR: IfwEntry = IfwEntry()
            val EMPTY: IfwEntry

            init {
                ROOT_ERROR.status = -1

                EMPTY = IfwEntry()
                EMPTY.status = 0
            }
        }
    }
}
