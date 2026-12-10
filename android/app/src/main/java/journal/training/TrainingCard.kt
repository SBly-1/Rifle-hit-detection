package journal.training

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/** Одна тренировка. Несколько тренировок могут иметь одну и ту же местную дату. */
data class TrainingCard(
    val date: LocalDate,
    val title: String,
    val time: LocalTime? = null,
    val note: String? = null,
    val series: List<TrainingSeries> = emptyList(),
) {
    init {
        require(title.isNotBlank()) { "Введите название тренировки или упражнения" }
    }
}

data class TrainingSeries(
    val name: String? = null,
    val values: List<BigDecimal> = emptyList(),
    val photoRef: String? = null,
    val marks: List<SheetMark> = emptyList(),
)

/** Доли ширины и высоты фото или чистого листа, отсчитываемые от верхнего левого угла. */
data class SheetMark(val x: Double, val y: Double) {
    init {
        require(x in 0.0..1.0 && y in 0.0..1.0) { "Отметка должна находиться внутри листа" }
    }
}
