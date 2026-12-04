package cc.onsei.yogurt.ui.library

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract.Document
import java.io.File
import java.io.FileNotFoundException

/** Inspect one indexed local file or SAF document on an I/O thread, without reading its contents. */
internal fun attachmentRevision(context: Context, uri: Uri): String? {
    fun revision(modified: Long, size: Long): String? =
        if (modified > 0 && size >= 0) "$modified:$size" else null

    return when (uri.scheme) {
        "file" -> {
            val file = File(requireNotNull(uri.path))
            if (!file.isFile || !file.canRead()) throw FileNotFoundException()
            revision(file.lastModified(), file.length())
        }
        "content" -> {
            val columns = arrayOf(Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE)
            context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) throw FileNotFoundException()
                fun read(column: String): Long {
                    val index = cursor.getColumnIndex(column)
                    return if (index < 0 || cursor.isNull(index)) -1 else cursor.getLong(index)
                }
                return revision(read(columns[0]), read(columns[1]))
            }
            throw FileNotFoundException()
        }
        else -> throw IllegalArgumentException("Unsupported attachment URI")
    }
}
