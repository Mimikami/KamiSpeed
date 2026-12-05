package com.kamispeed.container

import android.content.Context
import android.net.Uri
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Manages per-game isolated sandbox directories (<dataDir>/virtual/<pkg>/):
 * disk size calculation, ZIP backup/restore via Storage Access Framework, and cleanup.
 */
object SandboxDataManager {

    fun guestRoot(context: Context, packageName: String): File =
        File(context.dataDir, "virtual/$packageName")

    fun calculateSizeBytes(context: Context, packageName: String): Long {
        val root = guestRoot(context, packageName)
        if (!root.exists()) return 0L
        return dirSize(root)
    }

    fun clearCache(context: Context, packageName: String): Boolean {
        val root = guestRoot(context, packageName)
        if (!root.exists()) return true
        val c1 = File(root, "cache").deleteRecursively()
        val c2 = File(root, "code_cache").deleteRecursively()
        File(root, "cache").mkdirs()
        File(root, "code_cache").mkdirs()
        return c1 && c2
    }

    fun clearAllData(context: Context, packageName: String): Boolean {
        val root = guestRoot(context, packageName)
        if (!root.exists()) return true
        return root.deleteRecursively()
    }

    fun exportToZip(context: Context, packageName: String, destUri: Uri): Result<Long> = runCatching {
        val root = guestRoot(context, packageName)
        if (!root.exists()) {
            root.mkdirs()
        }
        var totalBytes = 0L
        val outStream = context.contentResolver.openOutputStream(destUri)
            ?: error("Unable to open destination URI")
        outStream.use { raw ->
            ZipOutputStream(BufferedOutputStream(raw)).use { zos ->
                totalBytes = zipDirectory(root, root, zos)
            }
        }
        totalBytes
    }

    fun importFromZip(context: Context, packageName: String, srcUri: Uri): Result<Int> = runCatching {
        val root = guestRoot(context, packageName)
        if (root.exists()) {
            root.deleteRecursively()
        }
        root.mkdirs()
        val rootCanonical = root.canonicalPath + File.separator
        var fileCount = 0

        val inStream = context.contentResolver.openInputStream(srcUri)
            ?: error("Unable to open source URI")
        inStream.use { raw ->
            ZipInputStream(BufferedInputStream(raw)).use { zis ->
                val buf = ByteArray(8192)
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null) {
                    val outFile = File(root, entry.name)
                    val outCanonical = outFile.canonicalPath
                    if (!outCanonical.startsWith(rootCanonical) && outCanonical != root.canonicalPath) {
                        throw SecurityException("Blocked zip-slip entry: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            var len: Int
                            while (zis.read(buf).also { len = it } > 0) {
                                fos.write(buf, 0, len)
                            }
                        }
                        fileCount++
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        fileCount
    }

    private fun dirSize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        var sum = 0L
        file.listFiles()?.forEach { sum += dirSize(it) }
        return sum
    }

    private fun zipDirectory(root: File, current: File, zos: ZipOutputStream): Long {
        var bytes = 0L
        val children = current.listFiles() ?: return 0L
        val buf = ByteArray(8192)
        for (child in children) {
            val relPath = root.toURI().relativize(child.toURI()).path
            if (child.isDirectory) {
                val dirName = if (relPath.endsWith("/")) relPath else "$relPath/"
                zos.putNextEntry(ZipEntry(dirName))
                zos.closeEntry()
                bytes += zipDirectory(root, child, zos)
            } else {
                zos.putNextEntry(ZipEntry(relPath))
                FileInputStream(child).use { fis ->
                    var len: Int
                    while (fis.read(buf).also { len = it } > 0) {
                        zos.write(buf, 0, len)
                        bytes += len
                    }
                }
                zos.closeEntry()
            }
        }
        return bytes
    }
}
