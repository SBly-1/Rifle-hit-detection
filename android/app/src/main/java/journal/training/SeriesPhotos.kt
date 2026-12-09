package journal.training

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** All Room fileRef values created here are filenames relative to this private directory. */
internal class SeriesPhotos(filesDir: File) {
    private val directory = File(filesDir, "series-photos")

    fun file(row: AttachmentRow): File {
        require(row.fileRef == File(row.fileRef).name && row.fileRef !in setOf("", ".", ".."))
        return File(directory, row.fileRef)
    }

    suspend fun attach(dao: JournalDao, seriesId: String, source: () -> InputStream): Boolean =
        withContext(Dispatchers.IO) {
            fileChanges.withLock {
                if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Photo directory unavailable")
                val id = UUID.randomUUID().toString()
                val row = AttachmentRow(id, seriesId, "$id.photo")
                val copy = file(row)
                var retained = false
                try {
                    source().use { input ->
                        copy.outputStream().use { output ->
                            input.copyTo(output)
                            output.fd.sync()
                        }
                    }
                    val preview = sampledPhoto(copy, 160) ?: throw IOException("Unreadable image")
                    preview.recycle()
                    withContext(NonCancellable) {
                        retained = dao.attachToEmptySheet(row)
                    }
                    retained
                } finally {
                    if (!retained) copy.delete()
                }
            }
        }

    // Re-read the live references under the import lock: an earlier Flow snapshot can be stale.
    suspend fun prune(dao: JournalDao) = withContext(Dispatchers.IO) {
        fileChanges.withLock {
            val files = directory.listFiles() ?: return@withLock
            val retained = dao.photoRefs().toSet()
            files.filter { it.isFile && it.name !in retained }.forEach { it.delete() }
        }
    }

    private companion object {
        val fileChanges = Mutex()
    }
}

internal fun sampledPhoto(file: File, maxEdge: Int): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    if (options.outWidth < 1 || options.outHeight < 1) return null
    val dimension = maxOf(options.outWidth, options.outHeight)
    var sample = 1
    while (dimension / sample > maxEdge) sample *= 2
    options.inSampleSize = sample
    options.inJustDecodeBounds = false
    return BitmapFactory.decodeFile(file.path, options)
}
