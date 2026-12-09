package journal.training

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Accepted taps are replayed in order even when Android stops the process before Room commits. */
internal class PadQueue(
    private val drafts: TrainingDraftStore,
    private val trainingId: String,
    private val seriesId: String,
) {
    data class Tap(val id: String, val cell: String?, val score: String)

    private val key = "$seriesId/padQueue"
    var taps by mutableStateOf(read())
        private set

    fun enqueue(cell: String?, score: Int, nextCell: String?): Boolean {
        require(score in 0..10)
        val next = taps + Tap(UUID.randomUUID().toString(), cell, score.toString())
        if (!drafts.putPadTap(trainingId, seriesId, encode(next), nextCell)) return false
        taps = next
        return true
    }

    fun acknowledge(tap: Tap): Boolean {
        check(taps.first() == tap)
        val next = taps.drop(1)
        if (!drafts.putSeriesValue(trainingId, key, if (next.isEmpty()) null else encode(next))) return false
        taps = next
        return true
    }

    private fun read(): List<Tap> {
        val raw = drafts.seriesValue(trainingId, key) ?: return emptyList()
        val list = JSONArray(raw)
        return List(list.length()) { index ->
            val item = list.getJSONObject(index)
            Tap(item.getString("id"), item.optString("cell").ifEmpty { null }, item.getString("score"))
        }
    }

    private fun encode(next: List<Tap>): String = JSONArray().apply {
        for (tap in next) put(JSONObject().put("id", tap.id).put("cell", tap.cell).put("score", tap.score))
    }.toString()
}
