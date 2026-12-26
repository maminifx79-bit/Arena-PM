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
    val daysWithTasks = remember(tasks) {
        HashSet<String>().apply {
            for (t in tasks) if (!t.is_completed && t.due_date != null) add(t.due_date)
        }
    }
    fun target(delta: Long): LocalDate? {
        val day = when(mode) {
            0 -> selected.plusDays(delta)
            1 -> selected.plusWeeks(delta)
            else -> if (delta > 0) next else first.minusDays(1).takeIf { SolarDate.supports(it) }
                ?.let { SolarDate.from(it).copy(day=1).iso() }
        }
        return day?.takeIf { SolarDate.supports(it) }
    }
    Surface(shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(6.dp),horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(tr("Daily", "روزانه"),tr("Weekly", "هفتگی"),tr("Monthly", "ماهانه")).forEachIndexed { i, name -> FilterChip(i == mode,{ changeMode(i) },label = { Text(name) }) }
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.SpaceBetween) {
                val previous = target(-1)
                TextButton({ previous?.let(choose) }, enabled = previous != null) { Text(tr("Previous", "قبلی")) }
                Text(solar.display())
                val following = target(1)
                TextButton({ following?.let(choose) }, enabled = following != null) { Text(tr("Next", "بعدی")) }
            }
            if (mode != 0) {
                Row(Modifier.fillMaxWidth()) {
                    listOf(tr("Sa", "ش"),tr("Su", "ی"),tr("Mo", "د"),tr("Tu", "س"),tr("We", "چ"),tr("Th", "پ"),tr("Fr", "ج")).forEach { Box(Modifier.weight(1f),contentAlignment = Alignment.Center) { Text(it) } }
                }
                repeat(weeks) { week ->
                    Row(Modifier.fillMaxWidth()) {
                        repeat(7) { column ->
                            val day = start.plusDays((week*7+column).toLong())
                            val shown = if (mode == 1) SolarDate.supports(day) else day >= first && day < next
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
