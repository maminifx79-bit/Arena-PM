package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime

/** User-editable wall times in the same zone as the task, never UTC offsets. */
internal object DayParts {
    val times = linkedMapOf("default" to "09:00", "early" to "07:00", "morning" to "09:00",
        "noon" to "12:00", "afternoon" to "15:00", "evening" to "18:00", "night" to "21:00")
    const val phrase = "(?:اول صبح|دم صبح|صبح زود|اول وقت|صبح|قبل از ظهر|نزدیک ظهر|ظهر|بعد ?از ?ظهر|عصر|دم غروب|غروب|آخر وقت|سر شب|آخر شب|نیمه[ ‌]?شب|شب)"
    val span = Regex("(?<!\\S)$phrase(?!\\S)")
    fun key(word: String) = when (word.replace(" ","").replace("\u200c","")) {
        "اولصبح","دمصبح","صبحزود","اولوقت" -> "early"
        "صبح","قبلازظهر" -> "morning"
        "نزدیکظهر","ظهر" -> "noon"
        "بعدازظهر" -> "afternoon"
        "عصر","دمغروب","غروب","آخروقت","اخروقت" -> "evening"
        "شب","سرشب","آخرشب","اخرشب","نیمهشب","امشب" -> "night"
        else -> "default"
    }
    fun clock(prefs: Map<String,String>, key: String): LocalTime {
        val value = prefs["clock.$key"]?.let(Persian::normalize)
        return runCatching { LocalTime.parse(requireNotNull(value)).withSecond(0).withNano(0) }
            .getOrElse { LocalTime.parse(times.getValue(key)) }
    }
    fun fallback(day: LocalDate, today: LocalDate, now: LocalTime, preferred: LocalTime): LocalTime {
        if (day != today || preferred > now) return preferred
        return minOf(now.toSecondOfDay()/60 + 15,1439).let { LocalTime.of(it/60,it%60) }
    }
    fun offsets(prefs: Map<String,String>, explicit: List<Int>): List<Int> {
        val automatic = (prefs["automatic"] ?: "0").toIntOrNull()
        val chosen = explicit.ifEmpty { listOfNotNull(automatic) }
        return if (automatic != null && prefs["alsoDue"] != "false") (chosen + 0).distinct() else chosen.toList()
    }
}
