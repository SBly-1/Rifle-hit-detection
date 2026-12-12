package journal.training

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

internal fun JSONObject.string(key: String) = get(key) as String
internal fun JSONObject.optional(key: String) = if (isNull(key)) null else string(key)
internal fun JSONObject.optionalDouble(key: String): Double? =
    if (isNull(key)) null else (get(key) as Number).toDouble()
internal fun JSONObject.putTrainingSetup(row: TrainingRow): JSONObject =
    put("weaponName", row.weaponName).put("pelletName", row.pelletName).put("targetType", row.targetType)
        .put("plannedSeries", row.plannedSeries).put("shotsPerSeries", row.shotsPerSeries)

internal fun JSONObject.optionalCount(key: String): Int? =
    if (isNull(key)) null else (get(key) as Int).also { require(it > 0) }

internal fun TrainingRow.withSetupFrom(json: JSONObject) = copy(
    weaponName = json.optional("weaponName"), pelletName = json.optional("pelletName"),
    targetType = json.optional("targetType"), plannedSeries = json.optionalCount("plannedSeries"),
    shotsPerSeries = json.optionalCount("shotsPerSeries"),
)

internal fun JSONObject.integer(key: String): Int {
    val value = get(key)
    require(value is Int && value in 0 until Int.MAX_VALUE)
    return value
}
internal fun JSONObject.recordList(key: String): List<JSONObject> = getJSONArray(key).let { array ->
    List(array.length()) { array.get(it) as JSONObject }
}
private fun JSONObject.coordinate(key: String) = (get(key) as Number).toDouble().also { require(it in 0.0..1.0) }
private fun identifier(value: String): String = value.also { require(it.isNotBlank() && it.length <= 512 && it.none(Char::isISOControl)) }
private fun simpleId(value: String) = identifier(value).also { require('/' !in it) }
private fun score(value: String): String {
    // Keep an existing decimal scale while guaranteeing BigDecimal-compatible Room values.
    val decimal = value.trim().replace(',', '.')
    require(parseScore(decimal) != null)
    return decimal
}
private fun validateDate(date: String, time: String?) { LocalDate.parse(date); time?.let { LocalTime.parse(it) } }
private fun <T> unique(values: List<T>) = require(values.size == values.toSet().size)

internal data class ArchiveData(
    val trainings: List<TrainingRow>, val series: List<SeriesRow>, val results: List<ResultRow>,
    val photos: List<AttachmentRow>, val marks: List<MarkRow>, val scoresUndo: List<ScoreUndo>,
    val marksUndo: List<MarkUndo>, val drafts: Map<String, Any>,
) {
    val owners = series.associate { it.id to it.trainingId }
    val trainingIds = (trainings.map { it.id } + drafts.keys.map { it.split('/')[1] }).toSet()

    companion object {
        fun read(root: JSONObject): ArchiveData {
            val drafts = root.recordList("drafts").associate { it.string("key") to it.get("value") }
            require(drafts.size == root.getJSONArray("drafts").length())
            // Validate the key structure before extracting its owner.
            require(drafts.keys.all { it.split('/').size >= 2 && it.split('/')[1].isNotBlank() })
            return ArchiveData(
                root.recordList("trainings").map { TrainingRow(simpleId(it.string("id")), it.string("date"), it.string("title"), it.optional("time"), it.optional("note"), it.get("completed") as Boolean).withSetupFrom(it) },
                root.recordList("series").map { SeriesRow(simpleId(it.string("id")), it.string("trainingId"), it.integer("position"), it.optional("name"), it.optionalDouble("centerX"), it.optionalDouble("centerY")) },
                root.recordList("results").map { ResultRow(identifier(it.string("id")), it.string("seriesId"), it.integer("position"), score(it.string("value"))) },
                root.recordList("attachments").map { AttachmentRow(simpleId(it.string("id")), it.string("seriesId"), "") },
                root.recordList("marks").map { MarkRow(identifier(it.string("id")), it.string("seriesId"), it.integer("position"), it.coordinate("x"), it.coordinate("y"), it.optional("value")?.let(::score), it.optional("resultId"), MarkPage.valueOf(it.string("page"))) },
                root.recordList("scoreUndo").map { ScoreUndo(it.string("seriesId"), identifier(it.string("operationId")), ScoreChange.valueOf(it.string("change")), it.integer("appendedCount"), it.optional("resultId"), it.optional("previousValue")?.let(::score), if (it.isNull("position")) null else it.integer("position"), it.optional("linkedMarks")) },
                root.recordList("markUndo").map { MarkUndo(it.string("seriesId"), MarkPage.valueOf(it.string("page")), identifier(it.string("operationId")), MarkChange.valueOf(it.string("change")), identifier(it.string("markId")), it.integer("position"), it.coordinate("x"), it.coordinate("y"), it.optional("value")?.let(::score), it.optional("resultId")) },
                drafts,
            ).also { it.validate() }
        }
    }

    private fun validate() {
        unique(trainings.map { it.id }); unique(series.map { it.id }); unique(results.map { it.id })
        unique(photos.map { it.id }); unique(photos.map { it.seriesId }); unique(marks.map { it.id })
        unique(series.map { it.trainingId to it.position }); unique(results.map { it.seriesId to it.position })
        unique(marks.map { Triple(it.seriesId, it.page, it.position) })
        unique(scoresUndo.map { it.seriesId }); unique(marksUndo.map { it.seriesId to it.page })
        val stored = trainings.mapTo(hashSetOf()) { it.id }
        val resultById = results.associateBy { it.id }; val markById = marks.associateBy { it.id }
        val photoSeries = photos.mapTo(hashSetOf()) { it.seriesId }
        trainings.forEach { validateDate(it.date, it.time) }
        require(series.all { it.trainingId in stored } && results.all { it.seriesId in owners } && photos.all { it.seriesId in owners })
        for (m in marks) {
            require(m.seriesId in owners && (m.page != MarkPage.Photo || m.seriesId in photoSeries))
            require(m.resultId == null || resultById[m.resultId]?.seriesId == m.seriesId)
        }
        for (a in scoresUndo) {
            require(a.seriesId in owners)
            when (a.change) {
                ScoreChange.Append -> {
                    require(a.appendedCount in 1..results.size)
                    for (n in 0 until a.appendedCount) require(resultById["${a.operationId}/$n"]?.seriesId == a.seriesId)
                }
                ScoreChange.Replace -> require(resultById[a.resultId]?.seriesId == a.seriesId && a.previousValue != null)
                ScoreChange.Delete -> {
                    require(!a.resultId.isNullOrBlank() && a.resultId !in resultById && a.previousValue != null && a.position != null)
                    val links = JSONArray(requireNotNull(a.linkedMarks))
                    for (n in 0 until links.length()) require(markById[links.get(n) as String]?.seriesId.let { it == null || it == a.seriesId })
                }
            }
        }
        for (a in marksUndo) {
            require(a.seriesId in owners && (a.page != MarkPage.Photo || a.seriesId in photoSeries))
            val old = markById[a.markId]
            require(if (a.change == MarkChange.Delete) old == null else old?.seriesId == a.seriesId && old.page == a.page)
            require(resultById[a.resultId]?.seriesId.let { it == null || it == a.seriesId })
        }
        validateDrafts(stored)
    }

    private fun validateDrafts(stored: Set<String>) {
        for ((key, value) in drafts) {
            val p = key.split('/'); val owner = simpleId(p[1]); val field = p.drop(3).joinToString("/")
            when (p[0]) {
                "card" -> {
                    require(p.size == 2)
                    val card = JSONObject(value as String)
                    card.string("title"); card.optional("note"); validateDate(card.string("date"), card.optional("time"))
                    card.optional("weaponName"); card.optional("pelletName"); card.optional("targetType")
                    card.optionalCount("plannedSeries"); card.optionalCount("shotsPerSeries")
                }
                "deleting" -> require(p.size == 2 && value == true && (owner in stored || "card/$owner" in drafts))
                "series" -> {
                    require(owner in stored && p.size >= 3)
                    if (p.size == 3 && p[2] == "active") { require(owners[value as String] == owner); continue }
                    require(owners[p[2]] == owner)
                    when (field) {
                        "caretStart", "caretEnd" -> require(value is Int && value >= 0)
                        "separateInputs" -> require(value is Boolean)
                        "method" -> require(value in setOf("Keyboard", "Cells", "Photo", "Sheet"))
                        "submission" -> {
                            val op = JSONObject(value as String); simpleId(op.string("id")); op.optional("cell")
                            val values = op.getJSONArray("values"); require(values.length() > 0)
                            for (i in 0 until values.length()) score(values.get(i) as String)
                        }
                        "padQueue" -> {
                            val taps = JSONArray(value as String)
                            for (i in 0 until taps.length()) {
                                val tap = taps.getJSONObject(i); simpleId(tap.string("id")); tap.optional("cell"); score(tap.string("score"))
                            }
                        }
                        "input", "rename", "selection", "Photo/input", "Sheet/input" -> require(value is String)
                        else -> error("Unknown draft field")
                    }
                }
                else -> error("Unknown draft key")
            }
        }
    }
}
