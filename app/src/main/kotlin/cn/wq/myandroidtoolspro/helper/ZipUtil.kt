package cn.wq.myandroidtoolspro.helper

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
        if (!destDir.exists()) {
            destDir.mkdirs()
        }
        ZipInputStream(FileInputStream(zipFile)).use { zin ->
            var ze: ZipEntry?
            while ((zin.getNextEntry().also { ze = it }) != null) {
                val unzipFile = File(destDir, ze!!.name)
                if (ze.isDirectory) {
                    if (!unzipFile.isDirectory()) {
                        unzipFile.mkdirs()
                    }
                } else {
                    FileOutputStream(unzipFile.absolutePath, false).use { fout ->
                        var c = zin.read()
                        while (c != -1) {
                            fout.write(c)
                            c = zin.read()
                        }
                        zin.closeEntry()
                    }
                }
            }
        }
    }
}
