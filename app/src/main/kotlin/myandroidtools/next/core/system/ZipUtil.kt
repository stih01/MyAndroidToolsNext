package myandroidtools.next.core.system

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object ZipUtil {
    @JvmStatic
    @Throws(Exception::class)
    fun zip(sourceFiles: Array<File>, zipFileName: String) {
        require(sourceFiles.isNotEmpty()) { "No files to archive" }
        val buffer = ByteArray(8192)
        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFileName))).use { out ->
            for (sourceFile in sourceFiles) {
                BufferedInputStream(FileInputStream(sourceFile), buffer.size).use { origin ->
                    val entry = ZipEntry(sourceFile.name)
                    out.putNextEntry(entry)
                    var count: Int
                    while (origin.read(buffer).also { count = it } != -1) {
                        out.write(buffer, 0, count)
                    }
                    out.closeEntry()
                }
            }
        }
    }


    @JvmStatic
    @Throws(Exception::class)
    fun unzip(zipFile: String?, destDir: File) {
        if (zipFile.isNullOrEmpty()) {
            throw IllegalArgumentException("Empty zip file path")
        }
        if (!destDir.exists() && !destDir.mkdirs()) {
            throw java.io.IOException("Failed to create dest dir: ${destDir.absolutePath}")
        }
        val destCanonical = destDir.canonicalPath + File.separator
        val buffer = ByteArray(8192)
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zin ->
            var ze: ZipEntry?
            while ((zin.nextEntry.also { ze = it }) != null) {
                val entry = ze!!
                val unzipFile = File(destDir, entry.name)
                // Защита от Zip Slip: путь распаковки не должен выходить за пределы destDir.
                val unzipCanonical = unzipFile.canonicalPath
                if (unzipCanonical != destDir.canonicalPath && !unzipCanonical.startsWith(destCanonical)) {
                    throw SecurityException("Unsafe zip entry: ${entry.name}")
                }
                if (entry.isDirectory) {
                    if (!unzipFile.isDirectory && !unzipFile.mkdirs()) {
                        throw java.io.IOException("Failed to create directory: ${unzipFile.absolutePath}")
                    }
                } else {
                    unzipFile.parentFile?.let { parent ->
                        if (!parent.exists() && !parent.mkdirs()) {
                            throw java.io.IOException("Failed to create parent dir: ${parent.absolutePath}")
                        }
                    }
                    FileOutputStream(unzipFile, false).use { fout ->
                        BufferedOutputStream(fout).use { bout ->
                            var count: Int
                            while ((zin.read(buffer).also { count = it }) != -1) {
                                bout.write(buffer, 0, count)
                            }
                        }
                    }
                }
                zin.closeEntry()
            }
        }
    }
}
