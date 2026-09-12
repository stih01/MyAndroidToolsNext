package cn.wq.myandroidtoolspro.helper

import android.content.ComponentName
import android.content.Context
import android.os.Environment
import android.text.TextUtils
import android.util.Log
import android.util.Xml
import androidx.collection.ArrayMap
import cn.wq.myandroidtoolspro.model.BackupEntry
import cn.wq.myandroidtoolspro.model.ComponentEntry
import cn.wq.myandroidtoolspro.recyclerview.adapter.AbstractComponentAdapter
import cn.wq.myandroidtoolspro.recyclerview.fragment.AppInfoForManageFragment2
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileInputStream
import java.io.FileWriter
import java.io.IOException
import java.util.Objects

object IfwUtil {
    const val COMPONENT_FLAG_ACTIVITY: Int = 0x01
    const val COMPONENT_FLAG_RECEIVER: Int = 0x10
    const val COMPONENT_FLAG_SERVICE: Int = 0x100
    const val COMPONENT_FLAG_ALL: Int = 0x111
    const val BACKUP_LOCAL_FILE_EXT: String = ".ifw"
    const val BACKUP_SYSTEM_FILE_EXT_OF_STANDARD: String = ".xml" //标准ifw备份后缀

    const val BACKUP_SYSTEM_FILE_EXT_OF_MINE: String =
        "$$BACKUP_SYSTEM_FILE_EXT_OF_STANDARD" //本App备份ifw使用的后缀
    private const val TAG = "IfwUtil"
    private const val SYSTEM_PROPERTY_EFS_ENABLED = "persist.security.efs.enabled"

    fun saveComponentIfw(
        context: Context,
        packageName: String,
        ifwEntry: IfwEntry?,
        adapter: AbstractComponentAdapter<out ComponentEntry?>,
        cType: Int,
        useParentIfw: Boolean,
        vararg positions: Int
    ): Boolean {
        return saveComponentIfw(
            context,
            packageName,
            ifwEntry,
            adapter,
            cType,
            useParentIfw,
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
        useParentIfw: Boolean,
        localTempDir: File?,
        vararg positions: Int
    ): Boolean {
        var ifwEntry = ifwEntry
        if (positions.isEmpty()) {
            return true
        }
        if (ifwEntry == null || ifwEntry === IfwEntry.EMPTY) {
            ifwEntry = IfwEntry()
            if (useParentIfw) {
                AppInfoForManageFragment2.mIfwEntry = ifwEntry
            }
        }
        val componentMap = getComponentMapInIfw(cType, ifwEntry)
        var entry: ComponentEntry?
        for (pos in positions) {
            entry = adapter.getItem(pos)
            if (entry == null) {
                continue
            }
            var cls = entry.className
            if (cls!!.startsWith(".")) {
                cls = entry.packageName + cls
            }
            val componentSet: MutableSet<String?> =
                componentMap.computeIfAbsent(packageName) { _: String? -> HashSet() }
            if (entry.isIfwed) {
                componentSet.remove(cls)
            } else {
                componentSet.add(cls)
            }
        }

        return saveIfwEntryToSystemFile(context, packageName, ifwEntry, localTempDir)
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
            val componentMap = getComponentMapInIfw(entry.cType, ifwEntry)
            val componentSet: MutableSet<String?> =
                componentMap.computeIfAbsent(packageName) { _: String? -> HashSet() }
            componentSet.add(entry.className)
        }
        saveIfwEntryToLocalFile(packageName, ifwEntry, tempDir)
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
                sBuilder.append("  <").append(tagName).append(" block=\"true\" log=\"false\">\n")
                for (className in set) {
                    var cls: String? = className
                    if (className != null && className.startsWith(packageName)) {
                        cls = "." + className.substring(packageName.length + 1)
                    }
                    sBuilder.append("    <component-filter name=\"")
                        .append(packageName)
                        .append("/")
                        .append(cls)
                        .append("\" />\n")
                }
                sBuilder.append("  </").append(tagName).append(">\n")
            }
        }
    }


    private fun saveIfwEntryToSystemFile(
        context: Context,
        packageName: String,
        ifwEntry: IfwEntry,
        localTempDir: File?
    ): Boolean {
        val sBuilder = StringBuilder("<rules>\n")
        buildIfwEntryToString(sBuilder, packageName, ifwEntry)
        sBuilder.append("</rules>\n")

        return saveIfwStringToSystemFile(context, sBuilder.toString(), packageName, localTempDir)
    }


    @JvmStatic
    fun saveIfwEntryToMySystemFile(context: Context, ifwEntry: IfwEntry): Boolean {
        val packageNameSet: MutableSet<String> = HashSet(ifwEntry.serviceMap.keys)
        packageNameSet.addAll(ifwEntry.receiverMap.keys)
        packageNameSet.addAll(ifwEntry.activityMap.keys)
        Utils.debug(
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
        content: String?,
        pkgName: String,
        localTempDir: File?
    ): Boolean {
        val tempRelativePath = getLocalRelativeTempIfwPath(context, pkgName, localTempDir)
        val tempFile = File(Environment.getExternalStorageDirectory(), tempRelativePath)
        val destPath: String =
            systemIfwDir + File.separator + pkgName + BACKUP_SYSTEM_FILE_EXT_OF_MINE
        try {
            FileWriter(tempFile, false).use { writer ->
                writer.write(content)
                writer.flush()
                writer.close()
                val result = copy(tempRelativePath, destPath)
                if (result) {
                    return true
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "saveIfwStringToSystemFile error", e)
            Utils.err(TAG, "saveIfwStringToSystemFile error", e)
        }

        if (tempFile.exists()) {
            tempFile.delete()
        }
        return false
    }

    @Throws(IOException::class)
    private fun saveIfwStringToLocalFile(content: String?, pkgName: String, destDir: String?) {
        val tempPath = destDir + File.separator + pkgName + BACKUP_SYSTEM_FILE_EXT_OF_MINE
        FileWriter(tempPath, false).use { writer ->
            writer.write(content)
            writer.flush()
        }
    }

    private fun copy(srcRelativePath: String?, destPath: String?): Boolean {
        val cpResult =
            Utils.runRootCommand($$"cp -f $EXTERNAL_STORAGE/$$srcRelativePath $$destPath \n")
                    || Utils.runRootCommand($$"cat $EXTERNAL_STORAGE/$$srcRelativePath > $$destPath \n")
        if (!cpResult) {
            return false
        }
        return Utils.runRootCommand("chmod 644 $destPath")
    }


    @JvmStatic
    fun copySysIfwToTempDir(destDir: File): Boolean {
        val srcDir: String = systemIfwDir
        val tempRelativePath = getLocalRelativeTempIfwPath(destDir)
        return !Utils.runRootCommand($$"cp -fR $$srcDir/. $EXTERNAL_STORAGE/$$tempRelativePath")
    }

    @JvmStatic
    fun copyToIfwDir(srcDir: File): Boolean {
        val destDir: String = systemIfwDir
        val tempRelativePath = getLocalRelativeTempIfwPath(srcDir)
        if (!Utils.runRootCommand($$"cp -fR $EXTERNAL_STORAGE/$$tempRelativePath/. $$destDir")) {
            return false
        }
        val chmodCmd = String.format(
            "find %s -name '*%s'|xargs chmod 644",
            destDir, BACKUP_SYSTEM_FILE_EXT_OF_MINE
        )
        return Utils.runRootCommand(chmodCmd)
    }

    private val isEncryptedFilesystemEnabled: Boolean
        get() {
            return try {
                val result = Utils.runCommandForResult("getprop $SYSTEM_PROPERTY_EFS_ENABLED")
                val value = result.firstOrNull()?.trim()
                value == "1" || value == "true"
            } catch (e: Exception) {
                Log.e(TAG, "isEncryptedFilesystemEnabled error", e)
                Utils.err(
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

    val systemIfwDir: String
        get() {
            val baseDir: String? = if (isEncryptedFilesystemEnabled) {
                getDirectoryPath("ANDROID_SECURE_DATA", "/data/secure")
            } else {
                getDirectoryPath("ANDROID_DATA", "/data")
            }
            return baseDir + File.separator + "system" + File.separator + "ifw"
        }

    @JvmStatic
    @Throws(Exception::class)
    fun loadIfwFileForPkg(
        context: Context,
        packageName: String,
        cType: Int,
        loadLocalFirst: Boolean
    ): IfwEntry {
        val tempRelativePath = getLocalRelativeTempIfwPath(context, packageName)
        if (!loadLocalFirst) {
            val command = String.format(
                $$"find %s -name '%s' | xargs cat > $EXTERNAL_STORAGE/%s",
                systemIfwDir,
                packageName + "\\" + BACKUP_SYSTEM_FILE_EXT_OF_MINE,
                tempRelativePath
            )
            if (!Utils.runRootCommand(command)) {
                return IfwEntry.ROOT_ERROR
            }
        }

        return parseIfwFile(
            cType,
            packageName,
            File(Environment.getExternalStorageDirectory(), tempRelativePath)
        )
    }

    @JvmStatic
    @Throws(Exception::class)
    fun loadAllIfwFile(cType: Int, ifwTempDir: File, loadLocalFirst: Boolean): IfwEntry {
        if (!ifwTempDir.exists()) {
            ifwTempDir.mkdirs()
        }

        if (!loadLocalFirst) {
            if (copySysIfwToTempDir(ifwTempDir)) {
                return IfwEntry.ROOT_ERROR
            }
        }

        val ifw = IfwEntry()
        for (f in Objects.requireNonNull(ifwTempDir.listFiles())) {
            if (f.isDirectory()) {
                f.delete()
                continue
            }

            if (!loadLocalFirst) {
                if (!f.getName().endsWith(BACKUP_SYSTEM_FILE_EXT_OF_MINE)) {
                    f.delete()
                } else {
                    val name = f.getName().substring(
                        0,
                        f.getName().length - BACKUP_SYSTEM_FILE_EXT_OF_MINE.length
                    ) + BACKUP_LOCAL_FILE_EXT
                    val newF = File(f.getParent(), name)
                    if (newF.exists()) {
                        newF.delete()
                    }
                    f.renameTo(newF)
                    parseIfwFile(ifw, cType, null, newF)
                }
            } else {
                if (!f.getName().endsWith(BACKUP_LOCAL_FILE_EXT)) {
                    f.delete()
                } else {
                    parseIfwFile(ifw, cType, null, f)
                }
            }
        }

        return ifw
    }

    private fun getComponentMapInIfw(
        cType: Int,
        ifwEntry: IfwEntry
    ): MutableMap<String, MutableSet<String?>> {
        var componentMap: MutableMap<String, MutableSet<String?>>? = null
        when (cType) {
            COMPONENT_FLAG_SERVICE -> {
                componentMap = ifwEntry.serviceMap
            }

            COMPONENT_FLAG_ACTIVITY -> {
                componentMap = ifwEntry.activityMap
            }

            COMPONENT_FLAG_RECEIVER -> {
                componentMap = ifwEntry.receiverMap
            }
        }
        return componentMap!!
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

        val componentMap = getComponentMapInIfw(cType, ifwEntry)

        return componentMap[packageName] != null && Objects.requireNonNull<MutableSet<String?>>(
            componentMap[packageName]
        ).contains(className)
    }

    private fun getLocalRelativeTempIfwPath(context: Context, packageName: String): String {
        return getLocalRelativeTempIfwPath(context, packageName, null)
    }

    private fun getLocalRelativeTempIfwPath(
        context: Context,
        packageName: String,
        localTempDir: File?
    ): String {
        var dir = localTempDir
        if (localTempDir == null) {
            dir = context.externalCacheDir
        }
        val full = File(dir, packageName + BACKUP_LOCAL_FILE_EXT)
        return getLocalRelativeTempIfwPath(full)
    }

    private fun getLocalRelativeTempIfwPath(file: File): String {
        return Environment.getExternalStorageDirectory().toURI().relativize(file.toURI()).getPath()
    }

    @Throws(Exception::class)
    fun parseIfwFile(cType: Int, packageName: String?, tempPath: File): IfwEntry {
        return parseIfwFile(null, cType, packageName, tempPath)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun parseIfwFile(ifw: IfwEntry?, cType: Int, packageName: String?, tempPath: File): IfwEntry {
        var ifw = ifw
        if (ifw == null) {
            ifw = IfwEntry()
        }
        val parser = Xml.newPullParser()
        val `in` = FileInputStream(tempPath)
        parser.setInput(`in`, "UTF-8")
        var type: Int
        while ((parser.next().also { type = it }) != XmlPullParser.END_DOCUMENT) {
            if (type == XmlPullParser.START_TAG && "rules" != parser.name) {
                if (((cType and COMPONENT_FLAG_ACTIVITY) > 0) && ("activity" == parser.name)) {
                    parseComponent(parser, packageName, ifw.activityMap)
                } else if (((cType and COMPONENT_FLAG_RECEIVER) > 0) && ("broadcast" == parser.name)) {
                    parseComponent(parser, packageName, ifw.receiverMap)
                } else if (((cType and COMPONENT_FLAG_SERVICE) > 0) && ("service" == parser.name)) {
                    parseComponent(parser, packageName, ifw.serviceMap)
                }
            }
        }
        `in`.close()
        return ifw
    }

    private fun parseComponent(
        parser: XmlPullParser,
        packageName: String?,
        map: MutableMap<String, MutableSet<String?>>
    ) {
        if ("true" != parser.getAttributeValue(null, "block")) {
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
                        val set: MutableSet<String?> =
                            map.computeIfAbsent(c.packageName) { _: String? -> HashSet() }
                        set.add(c.className)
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
