package ir.projectmanager

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.time.temporal.ChronoUnit

@Composable
fun CalendarScreen(selected: LocalDate, tasks: List<Task>, mode: Int, changeMode: (Int) -> Unit,
                   choose: (LocalDate) -> Unit) {
    val solar = SolarDate.from(selected)
    val first = solar.copy(day = 1).iso()
    val next = solar.nextMonth()
    val saturday = TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY)
    val start = if (mode == 1) selected.with(saturday) else first.with(saturday)
    val weeks = if (mode == 1) 1 else (ChronoUnit.DAYS.between(start,next).toInt()+6)/7
    val daysWithTasks = tasks.filterNot { it.is_completed }.mapNotNull { it.due_date }.toSet()
    fun move(delta: Long) {
        val day = when(mode) {
            0 -> selected.plusDays(delta)
            1 -> selected.plusWeeks(delta)
            else -> if (delta > 0) next else SolarDate.from(first.minusDays(1)).copy(day=1).iso()
        }
        if (day.year in 1922..2119) choose(day)
    }
    Surface(shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(6.dp),horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(tr("Daily", "روزانه"),tr("Weekly", "هفتگی"),tr("Monthly", "ماهانه")).forEachIndexed { i, name -> FilterChip(i == mode,{ changeMode(i) },label = { Text(name) }) }
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton({ move(-1) }) { Text(tr("Previous", "قبلی")) }
                Text(solar.display())
                TextButton({ move(1) }) { Text(tr("Next", "بعدی")) }
            }
            if (mode != 0) {
                Row(Modifier.fillMaxWidth()) {
                    listOf(tr("Sa", "ش"),tr("Su", "ی"),tr("Mo", "د"),tr("Tu", "س"),tr("We", "چ"),tr("Th", "پ"),tr("Fr", "ج")).forEach { Box(Modifier.weight(1f),contentAlignment = Alignment.Center) { Text(it) } }
                }
                repeat(weeks) { week ->
                    Row(Modifier.fillMaxWidth()) {
                        repeat(7) { column ->
                            val day = start.plusDays((week*7+column).toLong())
                            val shown = mode == 1 || (day >= first && day < next)
                            val colors = MaterialTheme.colorScheme
                            Surface(enabled = shown, onClick = { choose(day) }, modifier = Modifier.weight(1f).height(48.dp),
                                shape = MaterialTheme.shapes.medium, color = if (day == selected) colors.primary else colors.surface) {
                                if (shown) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Text(SolarDate.from(day).day.toString().faDigits())
                                    if (day.toString() in daysWithTasks) Box(Modifier.size(5.dp).background(LocalContentColor.current,CircleShape))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
