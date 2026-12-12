package journal.training

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Small, private editing buffers. Saved training records belong to Room. */
internal class TrainingDraftStore(context: Context) {
    private val app = context.applicationContext
    private val buffers = app.getSharedPreferences("journal-editing", Context.MODE_PRIVATE)

    // A force-stop may arrive between two keystrokes, before onStop or a queued write.
    private fun SharedPreferences.Editor.persist(): Boolean {
        val saved = commit()
        if (!saved) Toast.makeText(app.withJournalLanguage(), R.string.draft_write_failed, Toast.LENGTH_LONG).show()
        return saved
    }

    fun backupValues(): Map<String, *> = buffers.all

    fun putCard(row: TrainingRow, startFirstSeries: Boolean = false): Boolean {
        val fields = JSONObject().put("title", row.title).put("date", row.date)
            .put("time", row.time).put("note", row.note).putTrainingSetup(row)
        if (startFirstSeries) fields.put("startFirstSeries", true)
        return buffers.edit().putString("card/${row.id}", fields.toString()).persist()
    }

    fun firstSeriesRequested(id: String): Boolean =
        buffers.getString("card/$id", null)?.let { JSONObject(it).optBoolean("startFirstSeries") } == true

    fun cards(): List<TrainingRow> = buffers.all.keys.filter { it.startsWith("card/") }
        .mapNotNull { card(it.removePrefix("card/")) }

    fun card(id: String): TrainingRow? {
        val json = buffers.getString("card/$id", null)?.let(::JSONObject) ?: return null
        return TrainingRow(id = id, date = json.getString("date"), title = json.getString("title"),
            time = json.optString("time").ifEmpty { null }, note = json.optString("note").ifEmpty { null }).withSetupFrom(json)
    }

    fun clearCard(id: String) = buffers.edit().remove("card/$id").persist()

    fun pendingDeletions(): List<String> = buffers.all.keys
        .filter { it.startsWith("deleting/") }.map { it.removePrefix("deleting/") }

    fun requestDeletion(id: String): Boolean = buffers.edit().putBoolean("deleting/$id", true).persist()

    // Removing the request and its editing buffers in one disk commit prevents orphan drafts.
    fun finishDeletion(id: String): Boolean {
        val edit = buffers.edit().remove("card/$id").remove("deleting/$id")
        for (key in buffers.all.keys.filter { it.startsWith("series/$id/") }) edit.remove(key)
        return edit.persist()
    }

    fun seriesValue(trainingId: String, key: String): String? =
        buffers.getString("series/$trainingId/$key", null)

    fun putSeriesValue(trainingId: String, key: String, value: String?): Boolean {
        return buffers.edit().putString("series/$trainingId/$key", value).persist()
    }

    fun setActiveSeries(trainingId: String, seriesId: String) {
        buffers.edit().putString("series/$trainingId/active", seriesId).apply()
    }

    fun putKeyboardDraft(trainingId: String, seriesId: String, text: String, start: Int, end: Int): Boolean {
        val prefix = "series/$trainingId/$seriesId"
        return buffers.edit().putString("$prefix/input", text)
            .putInt("$prefix/caretStart", start).putInt("$prefix/caretEnd", end).persist()
    }

    fun caret(trainingId: String, seriesId: String, length: Int): Pair<Int, Int> {
        val prefix = "series/$trainingId/$seriesId"
        return buffers.getInt("$prefix/caretStart", length).coerceIn(0, length) to
            buffers.getInt("$prefix/caretEnd", length).coerceIn(0, length)
    }

    fun prepareModeDrafts(trainingId: String, seriesId: String, savedMethod: String) {
        val prefix = "series/$trainingId/$seriesId"
        if (buffers.getBoolean("$prefix/separateInputs", false)) return
        val edit = buffers.edit()
        if (savedMethod == "Photo" || savedMethod == "Sheet") {
            // Previous releases shared one input buffer; preserve its contents in both relevant modes.
            edit.putString("$prefix/$savedMethod/input", buffers.getString("$prefix/input", null))
        }
        edit.putBoolean("$prefix/separateInputs", true).persist()
    }

    fun putPadTap(trainingId: String, seriesId: String, queue: String, nextCell: String?): Boolean {
        val prefix = "series/$trainingId/$seriesId"
        return buffers.edit().putString("$prefix/padQueue", queue)
            .putString("$prefix/selection", nextCell).persist()
    }

    data class ScoreSubmission(val id: String, val values: List<String>, val cell: String?)

    fun pendingScores(trainingId: String, seriesId: String): ScoreSubmission? {
        val raw = seriesValue(trainingId, "$seriesId/submission") ?: return null
        val json = JSONObject(raw)
        val values = json.getJSONArray("values")
        return ScoreSubmission(json.getString("id"), List(values.length()) { values.getString(it) },
            json.optString("cell").ifEmpty { null })
    }

    /** Finish a submission accepted by an earlier release before recording new points. */
    suspend fun finishPendingScoreWrites(dao: JournalDao, trainingId: String, seriesId: String) {
        pendingScores(trainingId, seriesId)?.let { request ->
            if (request.cell == null) dao.appendSubmission(seriesId, request.values, request.id)
            else check(dao.replaceResult(seriesId, request.cell, request.values.single()) == 1)
            check(finishScores(trainingId, seriesId, null))
        }
        val queue = PadQueue(this, trainingId, seriesId)
        for (tap in queue.taps) {
            if (tap.cell == null) dao.appendSubmission(seriesId, listOf(tap.score), tap.id)
            else check(dao.replaceResult(seriesId, tap.cell, tap.score) == 1)
            check(queue.acknowledge(tap))
        }
    }

    fun beginScores(trainingId: String, seriesId: String, values: List<String>, cell: String?): ScoreSubmission? {
        val submission = ScoreSubmission(UUID.randomUUID().toString(), values, cell)
        val json = JSONObject().put("id", submission.id).put("values", JSONArray(values)).put("cell", cell)
        return submission.takeIf { putSeriesValue(trainingId, "$seriesId/submission", json.toString()) }
    }

    fun finishScores(trainingId: String, seriesId: String, nextCell: String?): Boolean {
        val prefix = "series/$trainingId/$seriesId"
        return buffers.edit().remove("$prefix/submission").remove("$prefix/input").remove("$prefix/caretStart").remove("$prefix/caretEnd")
            .putString("$prefix/selection", nextCell).persist()
    }

    fun clearSeries(trainingId: String, seriesId: String): Boolean {
        val edit = buffers.edit()
        val prefix = "series/$trainingId/$seriesId/"
        for (key in buffers.all.keys.filter { it.startsWith(prefix) }) edit.remove(key)
        if (seriesValue(trainingId, "active") == seriesId) edit.remove("series/$trainingId/active")
        return edit.persist()
    }
}
