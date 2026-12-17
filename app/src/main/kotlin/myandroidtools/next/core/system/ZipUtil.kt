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
        if (sourceFiles.isEmpty()) {
            val file = File(zipFileName)
            if (file.exists()) {
                file.delete()
            }
            file.createNewFile()
            return
        }
        var origin: BufferedInputStream?
        val dest = FileOutputStream(zipFileName)
        val out = ZipOutputStream(BufferedOutputStream(dest))
        val buffer = 1024
        val data = ByteArray(buffer)

        for (sourceFile in sourceFiles) {
            val fi = FileInputStream(sourceFile)
            origin = BufferedInputStream(fi, buffer)

            val path = sourceFile.absolutePath
            val entry = ZipEntry(path.substring(path.lastIndexOf("/") + 1))
            out.putNextEntry(entry)
            var count: Int
            while ((origin.read(data, 0, buffer).also { count = it }) != -1) {
                out.write(data, 0, count)
            }
            origin.close()
        }

        out.close()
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
