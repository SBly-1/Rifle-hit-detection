package journal.training

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile

/** Owns temporary, verified files. Archive paths are never used as filesystem paths. */
internal class VerifiedArchive(val data: ArchiveData, val photos: Map<String, File>, val photoDigests: Map<String, String>, private val stage: File) : Closeable {
    override fun close() { stage.deleteRecursively() }
}

private fun InputStream.copyBounded(out: OutputStream, limit: Long, digest: MessageDigest? = null): Long {
    var count = 0L
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val n = read(buffer)
        if (n < 0) return count
        count += n
        require(count <= limit) { "Archive size limit" }
        out.write(buffer, 0, n)
        digest?.update(buffer, 0, n)
    }
}

private fun JsonReader.value(depth: Int): Any {
    require(depth < 24)
    return when (peek()) {
        JsonToken.BEGIN_OBJECT -> JSONObject().also { obj ->
            beginObject()
            while (hasNext()) {
                val key = nextName(); require(!obj.has(key)); obj.put(key, value(depth + 1))
            }
            endObject()
        }
        JsonToken.BEGIN_ARRAY -> JSONArray().also { array ->
            beginArray(); while (hasNext()) array.put(value(depth + 1)); endArray()
        }
        JsonToken.STRING -> nextString()
        JsonToken.BOOLEAN -> nextBoolean()
        JsonToken.NUMBER -> nextString().let { it.toIntOrNull() ?: it.toLongOrNull() ?: it.toDouble().also { n -> require(n.isFinite()) } }
        JsonToken.NULL -> { nextNull(); JSONObject.NULL }
        else -> error("Invalid JSON")
    }
}

private fun readObject(file: File): JSONObject = java.io.InputStreamReader(file.inputStream(), StandardCharsets.UTF_8.newDecoder()).use { input ->
    JsonReader(input).use { json -> (json.value(0) as JSONObject).also { require(json.peek() == JsonToken.END_DOCUMENT) } }
}

internal fun verifyArchive(cacheDir: File, input: InputStream): VerifiedArchive {
    val stage = File(cacheDir, "journal-import-${UUID.randomUUID()}")
    check(stage.mkdir())
    try {
        val copy = File(stage, "incoming.zip")
        copy.outputStream().use { input.copyBounded(it, BackupFormat.maxArchiveBytes) }
        ZipFile(copy).use { zip ->
            require(zip.size() in 2..BackupFormat.maxEntries)
            val entries = zip.entries().asSequence().associateBy { it.name }
            require(entries.size == zip.size())
            require(entries.values.all { !it.isDirectory && it.size >= 0 })
            val manifestEntry = entries.getValue("manifest.json")
            val manifestFile = File(stage, "manifest")
            zip.getInputStream(manifestEntry).use { source -> manifestFile.outputStream().use { source.copyBounded(it, BackupFormat.maxManifestBytes.toLong()) } }
            val manifest = readObject(manifestFile)
            require(manifest.integer("version") == BackupFormat.version) { "Unsupported version" }
            val files = manifest.recordList("files")
            val paths = files.map { it.string("path") }
            require(paths.toSet() == entries.keys - "manifest.json" && paths.toSet().size == paths.size && "data.json" in paths)
            val payload = mutableMapOf<String, File>()
            val hashes = mutableMapOf<String, String>()
            var remaining = BackupFormat.maxTotalBytes - manifestFile.length()
            for ((i, record) in files.withIndex()) {
                val path = paths[i]
                require(path == "data.json" || Regex("photos/[a-zA-Z0-9._-]{1,128}\\.bin").matches(path))
                val size = record.get("size")
                require(size is Int || size is Long)
                val length = (size as Number).toLong()
                require(length in 0..remaining && length == entries.getValue(path).size)
                if (path == "data.json") require(length <= BackupFormat.maxDataBytes)
                val expected = record.string("sha256")
                require(expected.matches(Regex("[0-9a-f]{64}")))
                val digest = MessageDigest.getInstance("SHA-256")
                val file = File(stage, "part-$i")
                val actual = zip.getInputStream(entries.getValue(path)).use { source ->
                    file.outputStream().use { source.copyBounded(it, length, digest) }
                }
                require(actual == length && BackupFormat.digestHex(digest.digest()) == expected)
                payload[path] = file
                hashes[path] = expected
                remaining -= length
            }
            val data = ArchiveData.read(readObject(payload.getValue("data.json")))
            val photos = data.photos.associate { row ->
                val file = payload.getValue(BackupFormat.photoPath(row.id))
                requireNotNull(sampledPhoto(file, 160)).recycle()
                row.id to file
            }
            require(payload.size == photos.size + 1)
            copy.delete()
            return VerifiedArchive(data, photos, photos.keys.associateWith { hashes.getValue(BackupFormat.photoPath(it)) }, stage)
        }
    } catch (failure: Throwable) {
        stage.deleteRecursively()
        throw failure
    }
}
