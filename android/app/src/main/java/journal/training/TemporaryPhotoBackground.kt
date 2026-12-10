package journal.training

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A rendering aid for one open editor. Neither its ID nor its files are journal records. */
internal class TemporaryPhotoBackground(cacheDir: File, sessionId: String) {
    class CaptureEvicted : IOException()
    private val directory = File(root(cacheDir), "$processId-${UUID.fromString(sessionId)}")
    private val capture = File(directory, "camera.jpg")
    val image = File(directory, "background")
    private var disposed = false

    @Synchronized
    private fun ensureDirectory() {
        check(!disposed)
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Background cache unavailable")
    }

    @Synchronized
    fun cameraDestination(): File {
        ensureDirectory()
        capture.outputStream().close()
        return capture
    }

    suspend fun fromCamera() = withContext(Dispatchers.IO) {
        // A rotation can interrupt delivery after the move but before Compose observes completion.
        if (image.isFile) return@withContext
        if (!capture.isFile) throw CaptureEvicted()
        requireImage(capture)
        currentCoroutineContext().ensureActive()
        publish(capture)
    }

    suspend fun fromGallery(openSource: () -> InputStream) = withContext(Dispatchers.IO) {
        if (image.isFile) return@withContext
        val part = synchronized(this@TemporaryPhotoBackground) {
            ensureDirectory()
            File.createTempFile("loading-", ".part", directory)
        }
        try {
            openSource().use { input -> part.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            } }
            requireImage(part)
            currentCoroutineContext().ensureActive()
            publish(part)
        } finally {
            part.delete()
        }
    }

    private fun requireImage(file: File) {
        val preview = sampledPhoto(file, 160) ?: throw IOException("Unreadable background image")
        preview.recycle()
    }

    @Synchronized
    private fun publish(source: File) {
        check(!disposed)
        if (!source.renameTo(image)) throw IOException("Cannot publish background image")
    }

    @Synchronized
    fun clear() { directory.deleteRecursively() }

    @Synchronized
    fun dispose() {
        disposed = true
        clear()
    }

    companion object {
        private val processId = UUID.randomUUID().toString()
        private fun root(cacheDir: File) = File(cacheDir, "series-camera/manual-backgrounds")

        /** Also clears a camera capture left behind by a killed process, even if the editor never reopens. */
        fun cleanPriorProcesses(cacheDir: File) {
            root(cacheDir).listFiles()?.filter { !it.name.startsWith("$processId-") }?.forEach { it.deleteRecursively() }
        }
    }
}
