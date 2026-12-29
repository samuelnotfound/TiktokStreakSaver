package com.samuelnotfound.tiktokstreaksaver

import java.io.File
import java.io.IOException

// Accessed on one file queue. Only permanent numeric IDs can own a thumbnail.
internal class PhotoFiles(root: File) {
    private val folder = File(root, "profile-photos")
    private fun file(id: String) =
        id.takeIf { (it.toLongOrNull() ?: 0) > 0 && it.all { c -> c in '0'..'9' } }
            ?.let { File(folder, "$it.jpg") }

    fun read(id: String): ByteArray? {
        val source = file(id) ?: return null
        if (source.length() !in 1L..262144L) return null
        return try { source.readBytes() } catch (_: IOException) { null }
    }

    fun write(id: String, data: ByteArray) {
        val target = file(id) ?: return
        if (data.size !in 1..262144 || (!folder.isDirectory && !folder.mkdirs())) return
        // Rename within the same directory so a failed refresh preserves the last photo.
        val temp = File(folder, "pending.tmp")
        try {
            temp.writeBytes(data)
            if (!temp.renameTo(target) && target.isFile) {
                // Some filesystems refuse to rename over an existing file.
                val backup = File(folder, "$id.bak")
                if (target.renameTo(backup)) {
                    if (temp.renameTo(target)) backup.delete() else backup.renameTo(target)
                }
            }
        } catch (_: IOException) {
            // Keep the last successfully stored photo.
        } finally {
            temp.delete()
        }
    }

    fun remove(id: String) { file(id)?.delete() }

    fun clear() {
        folder.listFiles()?.forEach { it.delete() }
        folder.delete()
    }
}
