package journal.training

internal enum class AssistantQuestion(val label: Int, val prompt: String) {
    Period(R.string.assistant_question_period, "Summarize the completed sessions during the selected period."),
    Compare(R.string.assistant_question_compare, "Compare the logged series counts for these two completed sessions."),
}

internal data class AssistantFacts(val payload: String, val sourceIds: List<String>)

internal fun assistantFacts(history: List<HistoryEntry>, range: ProgressRange, question: AssistantQuestion): AssistantFacts? {
    val first = range.first.toString()
    val endExclusive = range.endExclusive.toString()
    val completed = history.filter { entry ->
        entry.training.completed && entry.training.date >= first && entry.training.date < endExclusive
    }.sortedWith(newestTrainingFirst)
    val period = "Period: $first through ${range.endExclusive.minusDays(1)} (inclusive)."
    return when (question) {
        AssistantQuestion.Period -> {
            if (completed.isEmpty()) return null
            val days = completed.map { it.training.date }.distinct().size
            val series = completed.sumOf { it.seriesCount }
            AssistantFacts("$period Completed sessions: ${completed.size}. Active days: $days. Logged series: $series.",
                completed.map { it.training.id })
        }
        AssistantQuestion.Compare -> {
            if (completed.size < 2) return null
            val sources = completed.take(2)
            val facts = sources.mapIndexed { index, entry ->
                val time = entry.training.time ?: "not recorded"
                "Record ${index + 1}: ${entry.training.date}, time $time, logged series ${entry.seriesCount}."
            }.joinToString("\n")
            AssistantFacts("$period\n$facts", sources.map { it.training.id })
        }
    }
}
