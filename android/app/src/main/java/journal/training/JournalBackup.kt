package journal.training

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Build and verify the source archive before opening a potentially slow document provider. */
internal suspend fun exportJournal(
    dao: JournalDao, photos: SeriesPhotos, cacheDir: File,
    readDrafts: () -> Map<String, *>, openDestination: () -> OutputStream,
) = withContext(Dispatchers.IO) {
    val archive = File.createTempFile("journal-backup-", ".zip", cacheDir)
    try {
        photos.withPhotoFiles {
            check(dao.importedDrafts() == null) { "Draft recovery is pending" }
            val snapshot = dao.readBackupSnapshot(readDrafts)
            require(snapshot.attachments.size <= BackupFormat.maxEntries - 2)
            val data = snapshot.dataJson().toString().toByteArray(Charsets.UTF_8)
            require(data.size <= BackupFormat.maxDataBytes)
            ZipOutputStream(archive.outputStream().buffered()).use { zip ->
                val manifestFiles = JSONArray()
                var remaining = BackupFormat.maxTotalBytes
                suspend fun append(path: String, input: InputStream) {
                    input.use {
                        val digest = MessageDigest.getInstance("SHA-256")
                        zip.putNextEntry(ZipEntry(path))
                        val size = copyBytes(input, zip, remaining, digest)
                        zip.closeEntry()
                        remaining -= size
                        manifestFiles.put(JSONObject().put("path", path).put("size", size)
                            .put("sha256", BackupFormat.digestHex(digest.digest())))
                    }
                }
                append("data.json", data.inputStream())
                for (attachment in snapshot.attachments) {
                    append(BackupFormat.photoPath(attachment.id), photos.file(attachment).inputStream())
                }
                val manifest = JSONObject().put("version", BackupFormat.version).put("files", manifestFiles)
                    .toString().toByteArray(Charsets.UTF_8)
                require(manifest.size <= BackupFormat.maxManifestBytes && manifest.size <= remaining)
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifest)
                zip.closeEntry()
            }
        }
        check(archive.length() <= BackupFormat.maxArchiveBytes)
        currentCoroutineContext().ensureActive()
        openDestination().use { output ->
            archive.inputStream().use { input -> copyBytes(input, output, BackupFormat.maxArchiveBytes) }
        }
        Unit
    } finally {
        archive.delete()
    }
}

private suspend fun copyBytes(input: InputStream, output: OutputStream, limit: Long, digest: MessageDigest? = null): Long {
    val context = currentCoroutineContext()
    val buffer = ByteArray(64 * 1024)
    var size = 0L
    while (true) {
        context.ensureActive()
        val count = input.read(buffer)
        if (count < 0) break
        size += count
        if (size > limit) throw IOException("Backup exceeds format size limit")
        output.write(buffer, 0, count)
        digest?.update(buffer, 0, count)
    }
    return size
}
