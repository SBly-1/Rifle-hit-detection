package journal.training

import kotlin.math.cos
import kotlin.math.sin

internal data class VoiceShot(val score: Int, val hour: Int?) {
    fun point(): Pair<Double, Double>? {
        if (score == 10 && hour == null) return 0.5 to 0.5
        val angle = (hour ?: return null) * Math.PI / 6
        val radius = AirRifleTarget.scoreMarkerRadius(score)
        return 0.5 + radius * sin(angle) to 0.5 - radius * cos(angle)
    }
}

internal data class VoicePhrase(
    val series: Int? = null, val perSeries: Int? = null,
    val shots: List<VoiceShot> = emptyList(), val undo: Boolean = false, val previousHour: Int? = null,
    val title: String? = null,
)

private val numberWords = buildMap {
    val russian = "ноль один два три четыре пять шесть семь восемь девять десять одиннадцать двенадцать тринадцать четырнадцать пятнадцать шестнадцать семнадцать восемнадцать девятнадцать"
    val english = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen"
    for (words in listOf(russian, english)) words.split(' ').forEachIndexed { i, word -> put(word, i) }
    for (words in listOf("двадцать тридцать сорок пятьдесят шестьдесят семьдесят восемьдесят девяносто",
        "twenty thirty forty fifty sixty seventy eighty ninety")) {
        words.split(' ').forEachIndexed { i, word -> put(word, (i + 2) * 10) }
    }
    val variants = listOf(
        "нуль промах miss", "одна одну единица единицу единичка единичку", "две двух двойка двойку",
        "трех тройка тройку", "четырех четверка четверку", "пяти пятерка пятерку",
        "шести шестерка шестерку", "семи семерка семерку", "восьми восьмерка восьмерку",
        "девяти девятка девятку", "десяти десятка десятку", "одиннадцати", "двенадцати",
    )
    variants.forEachIndexed { i, words -> words.split(' ').forEach { put(it, i) } }
}

private val words = Regex("""\d+(?::\d\d)?|\p{L}+(?:['’]\p{L}+)?|[.,;!?]""")
private val separators = setOf(",", ".", ";", "!", "?")
private val clockWords = setOf("час", "часа", "часов", "часу", "часах", "ч", "oclock")
private val towards = setOf("на", "at")
private val scoreUnits = setOf("балл", "балла", "баллов", "очко", "очка", "очков", "point", "points")
private val shotCues = setOf("выстрел", "выстрелы", "попадание", "результат", "сначала", "еще", "дальше", "затем", "потом", "теперь",
    "запиши", "пиши", "это", "просто", "и", "серия", "серии", "есть", "меня", "пожалуйста",
    "shot", "score", "next", "then", "and", "record", "series")
private val sessionStart = Regex("""^\s*(?:(?:начни|начать|создай|запиши|новая|новую|new|start|record)\s+)*(?:тренировк[ау]|training|workout)\b[\s:,-]*""",
    RegexOption.IGNORE_CASE)
private val titleStart = Regex("""^(?:под названием|с названием|название(?: тренировки)?|named|called|title)\b[\s:«"]*""",
    RegexOption.IGNORE_CASE)
private val planWords = setOf("по", "серий", "серия", "выстрелы", "из", "на", "план", "сначала", "первый", "первая",
    "of", "with", "set", "first")
private val seriesCount = Regex("""\b(\d+) (?:серий|серии|серия|series|sets?)\b""")
private val perSeries = Regex("""\b(?:по|of|with) (\d+)(?: (?:выстрел(?:а|ов|у)?|shots?))?\b|\b(\d+) (?:выстрел(?:а|ов)?|shots?) (?:в сери[ию]|per (?:set|series))\b|\b(\d+) (?:выстрела|выстрелов|shots)\b""")
private val itemLabel = Regex("""\b(?:серия|series|set|выстрел|shot) (?:номер|number) \d+\b|(?:^|[.,;!] )(?:серия|series|set) \d+(?= [.,;!]| \d|$)|\b\d+ (?:й|я|ый|ая|ой|st|nd|rd|th) (?:выстрел|серия|shot|series|set)\b""")
private val undoCommand = Regex("""(?:отмени(?:ть)?|убери) последн(?:ий|ее)(?: (?:выстрел|действие))?|undo(?: (?:the )?last(?: shot)?)?""")
private val tens = Regex("""\b(20|30|40|50|60|70|80|90) ([1-9])\b""")
private val multiplication = Regex("""(?<=\d)\s*[xх×*]\s*(?=\d)""", RegexOption.IGNORE_CASE)

private fun normalizedWord(word: String): String {
    val lower = word.lowercase().replace('ё', 'е').replace('’', '\'')
    return numberWords[lower]?.toString() ?: when {
        lower == "o'clock" -> "oclock"
        lower.endsWith(":00") -> "${lower.substringBefore(':')} часов"
        ':' in lower && lower.substringBefore(':').toIntOrNull() in 0..10 && lower.substringAfter(':').toIntOrNull() in 1..12 ->
            "${lower.substringBefore(':')} на ${lower.substringAfter(':')}"
        else -> lower
    }
}

/** Read the recognized clauses independently: a filler word between two results cannot invalidate both. */
internal fun parseVoicePhrase(transcript: String): VoicePhrase? {
    val header = sessionStart.find(transcript)
    var body = transcript.drop(header?.value?.length ?: 0).trimStart()
    val named = titleStart.find(body)
    var title: String? = null
    if (header != null || named != null) {
        body = body.drop(named?.value?.length ?: 0).trimStart(' ', '«', '"')
        val name = words.findAll(body).takeWhile {
            val key = normalizedWord(it.value)
            key.first().isLetter() && key !in shotCues && key !in planWords && key !in clockWords &&
                key !in setOf("отмени", "убери", "undo")
        }.lastOrNull()
        if (name != null) {
            title = body.take(name.range.last + 1).trim()
            body = body.drop(name.range.last + 1)
        }
    }

    // A recognizer may format "8 на 12" as a multiplication instead of returning the preposition.
    val spoken = body.replace(multiplication, " на ")
    val normalized = words.findAll(spoken).joinToString(" ") { normalizedWord(it.value) }
    val line = tens.replace(normalized) { (it.groupValues[1].toInt() + it.groupValues[2].toInt()).toString() }
    if (undoCommand.matches(line.trim(' ', '.', ',', '!'))) return VoicePhrase(undo = true)

    val seriesMatch = seriesCount.find(line)
    val limitMatch = perSeries.find(line)
    val count = seriesMatch?.groupValues?.get(1)?.toIntOrNull()
    val limit = limitMatch?.groupValues?.drop(1)?.first { it.isNotEmpty() }?.toIntOrNull()
    if ((seriesMatch != null && count !in 1..999) || (limitMatch != null && limit !in 1..999)) return null
    val tail = itemLabel.replace(perSeries.replace(seriesCount.replace(line, ","), ","), ",")
    val tokens = tail.split(' ').filter { it.isNotEmpty() }
    val shots = mutableListOf<VoiceShot>()
    var previousHour: Int? = null
    var i = 0
    while (i < tokens.size) {
        val start = i
        val token = tokens[i++]
        // The provider may send the direction separately after finalizing the score.
        if (token in towards || token == "в") {
            val hour = tokens.getOrNull(i)?.toIntOrNull()
            if (hour != null) {
                val hasUnit = tokens.getOrNull(i + 1) in clockWords
                // In "попал в восьмёрку на три часа", the eight is the score.
                val afterNumber = tokens.getOrNull(i + 1)
                if (!hasUnit && (afterNumber in scoreUnits ||
                    (afterNumber in towards && tokens.getOrNull(i + 2)?.toIntOrNull() in 1..12) ||
                    (token == "в" && tokens.getOrNull(start - 1) in setOf("попал", "попала", "попадание", "выстрел")))) continue
                if (hour in 1..12 && (hasUnit || (token in towards && (start == 0 || shots.isNotEmpty())))) {
                    if (shots.isNotEmpty()) shots[shots.lastIndex] = shots.last().copy(hour = hour)
                    else previousHour = hour
                }
                i += if (hasUnit) 2 else 1
            }
            continue
        }

        val score = token.toIntOrNull() ?: continue
        if (tokens.getOrNull(i) in clockWords) {
            i++
            if (tokens.getOrNull(i) !in towards) {
                if (score in 1..12 && start == 0) previousHour = score
                continue
            }
        }
        if (score !in 0..10) continue
        val hasUnit = tokens.getOrNull(i) in scoreUnits
        if (hasUnit) i++
        val before = tokens.getOrNull(start - 1)
        val after = tokens.getOrNull(i)
        val explicitDirection = after in towards || after == "в"
        val implicitDirection = after?.toIntOrNull() in 1..12 && tokens.getOrNull(i + 1) in clockWords
        val startsClause = before == null || before in separators || before in shotCues || before in clockWords
        val endsClause = after == null || after in separators
        val inList = before?.toIntOrNull() in 0..12 || after?.toIntOrNull() in 0..10
        if (!(hasUnit || explicitDirection || implicitDirection || startsClause || endsClause || inList)) continue

        val hour = when {
            explicitDirection -> {
                i++
                tokens.getOrNull(i)?.toIntOrNull()?.also { i++ }
            }
            implicitDirection -> tokens[i++].toInt()
            else -> null
        }
        if (hour != null && tokens.getOrNull(i) in clockWords) i++
        shots += VoiceShot(score, hour?.takeIf { it in 1..12 })
    }
    if (shots.isEmpty() && count == null && limit == null && previousHour == null && header == null && title == null) return null
    return VoicePhrase(count, limit, shots, previousHour = previousHour, title = title)
}

private fun VoicePhrase.evidence(): Int = shots.size + 2 * shots.count { it.hour != null } +
    listOfNotNull(series, perSeries, previousHour).size * 2 + (if (undo || title != null) 2 else 0)

/** Android orders alternatives by confidence. Keep that order when they contain equally specific entries. */
internal fun bestVoiceTranscript(alternatives: List<String>): String? =
    alternatives.filter { it.isNotBlank() }.maxByOrNull { parseVoicePhrase(it)?.evidence() ?: -1 }

/** A single recognition turn may emit many revisions. Commit only once, at its boundary. */
internal class VoiceDictation {
    private var pendingWord = ""

    fun accept(final: String?, preview: String): VoicePhrase? {
        fun read(text: String): VoicePhrase? {
            if (text.isBlank()) return null
            val standalone = parseVoicePhrase(text)
            if (pendingWord.isEmpty() || standalone?.shots?.firstOrNull()?.hour != null) return standalone
            return parseVoicePhrase("$pendingWord $text") ?: standalone
        }
        val recognized = final?.let(::read)
        val provisional = read(preview)
        // A few providers return just the header as the final result of a longer utterance.
        val usePreview = recognized == null || (recognized.shots.isEmpty() && !recognized.undo &&
            provisional != null && provisional.shots.isNotEmpty() &&
            recognized.series == provisional.series && recognized.perSeries == provisional.perSeries &&
            recognized.title == provisional.title && recognized.previousHour == provisional.previousHour)
        val text = if (usePreview && provisional != null) preview else final.orEmpty().ifBlank { preview }
        if (text.isNotBlank()) {
            val last = words.findAll(text).lastOrNull { it.value !in separators }?.value?.lowercase()
            pendingWord = if (last in towards || last == "по" || last == "of") last.orEmpty() else ""
        }
        return if (usePreview) provisional else recognized
    }
}
