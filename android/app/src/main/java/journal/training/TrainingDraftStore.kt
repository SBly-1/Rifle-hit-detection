package journal.training

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import org.json.JSONObject

/** Small, private editing buffers. Saved cards and their completed status belong to Room. */
internal class TrainingDraftStore(context: Context) {
    private val app = context.applicationContext
    private val buffers = app.getSharedPreferences("journal-editing", Context.MODE_PRIVATE)

    // A force-stop may arrive between two keystrokes, before onStop or a queued write.
    private fun SharedPreferences.Editor.persist(): Boolean {
        val saved = commit()
        if (!saved) Toast.makeText(app, R.string.draft_write_failed, Toast.LENGTH_LONG).show()
        return saved
    }

    fun putCard(row: TrainingRow): Boolean {
        val fields = JSONObject().put("title", row.title).put("date", row.date)
            .put("time", row.time).put("note", row.note)
        return buffers.edit().putString("card/${row.id}", fields.toString()).persist()
    }

    fun cards(): List<TrainingRow> = buffers.all.keys.filter { it.startsWith("card/") }
        .mapNotNull { card(it.removePrefix("card/")) }

    fun card(id: String): TrainingRow? {
        val json = buffers.getString("card/$id", null)?.let(::JSONObject) ?: return null
        return TrainingRow(id = id, date = json.getString("date"), title = json.getString("title"),
            time = json.optString("time").ifEmpty { null }, note = json.optString("note").ifEmpty { null })
    }

    fun clearCard(id: String) = buffers.edit().remove("card/$id").persist()

    fun clearTraining(id: String): Boolean {
        val edit = buffers.edit().remove("card/$id")
        for (key in buffers.all.keys.filter { it.startsWith("series/$id/") }) edit.remove(key)
        return edit.persist()
    }

    fun seriesValue(trainingId: String, key: String): String? =
        buffers.getString("series/$trainingId/$key", null)

    fun putSeriesValue(trainingId: String, key: String, value: String?): Boolean {
        return buffers.edit().putString("series/$trainingId/$key", value).persist()
    }

    fun clearSeries(trainingId: String, seriesId: String): Boolean {
        val edit = buffers.edit()
        val prefix = "series/$trainingId/$seriesId/"
        for (key in buffers.all.keys.filter { it.startsWith(prefix) }) edit.remove(key)
        if (seriesValue(trainingId, "active") == seriesId) edit.remove("series/$trainingId/active")
        return edit.persist()
    }
}
