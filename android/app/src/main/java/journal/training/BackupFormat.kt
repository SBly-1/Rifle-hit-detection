package journal.training

import org.json.JSONArray
import org.json.JSONObject

internal object BackupFormat {
    const val version = 1
    const val maxTotalBytes = 1_073_741_824L
    const val maxDataBytes = 16 * 1024 * 1024
    const val maxManifestBytes = 4 * 1024 * 1024
    const val maxEntries = 10_000
    const val maxArchiveBytes = maxTotalBytes + 8L * 1024 * 1024
    private val safePhotoId = Regex("[A-Za-z0-9._-]{1,128}")
    private val digits = "0123456789abcdef"

    fun photoPath(id: String): String {
        require(safePhotoId.matches(id) && id != "." && id != "..")
        return "photos/$id.bin"
    }

    fun digestHex(digest: ByteArray): String = buildString(digest.size * 2) {
        for (byte in digest) {
            val value = byte.toInt() and 255
            append(digits[value ushr 4])
            append(digits[value and 15])
        }
    }
}

private fun fields(vararg values: Pair<String, Any?>): JSONObject = JSONObject().apply {
    for ((key, value) in values) put(key, value ?: JSONObject.NULL)
}

private inline fun <T> Iterable<T>.array(item: (T) -> JSONObject): JSONArray = JSONArray().also { json ->
    for (row in this) json.put(item(row))
}

internal fun BackupSnapshot.dataJson(): JSONObject = fields(
    "trainings" to trainings.array { fields("id" to it.id, "date" to it.date, "title" to it.title,
        "time" to it.time, "note" to it.note, "completed" to it.completed).putTrainingSetup(it) },
    "series" to series.array { fields("id" to it.id, "trainingId" to it.trainingId,
        "position" to it.position, "name" to it.name, "centerX" to it.centerX, "centerY" to it.centerY) },
    "results" to results.array { fields("id" to it.id, "seriesId" to it.seriesId,
        "position" to it.position, "value" to it.value) },
    "attachments" to attachments.array { fields("id" to it.id, "seriesId" to it.seriesId) },
    "marks" to marks.array { fields("id" to it.id, "seriesId" to it.seriesId, "page" to it.page.name,
        "position" to it.position, "x" to it.x, "y" to it.y, "value" to it.value, "resultId" to it.resultId) },
    "scoreUndo" to scoreUndo.array { fields("seriesId" to it.seriesId, "operationId" to it.operationId,
        "change" to it.change.name, "appendedCount" to it.appendedCount, "resultId" to it.resultId,
        "previousValue" to it.previousValue, "position" to it.position, "linkedMarks" to it.linkedMarks) },
    "markUndo" to markUndo.array { fields("seriesId" to it.seriesId, "page" to it.page.name,
        "operationId" to it.operationId, "change" to it.change.name, "markId" to it.markId,
        "position" to it.position, "x" to it.x, "y" to it.y, "value" to it.value, "resultId" to it.resultId) },
    "drafts" to drafts.entries.sortedBy { it.key }.array { (key, value) ->
        require(value is String || value is Boolean || value is Int)
        fields("key" to key, "value" to value)
    },
)
