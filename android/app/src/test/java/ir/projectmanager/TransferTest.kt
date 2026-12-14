package ir.projectmanager

import java.time.LocalDate
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

/** Separate from the original golden set; never derive expectations using parser helpers. */
class TransferTest {
    @Test fun newScenarios() {
        val today = LocalDate.of(2026,12,13)
        val projects = listOf(Vocabulary("a",listOf("ماه آبی","بلو")),Vocabulary("b",listOf("سپیدار")))
        val sections = listOf(Section("pa","a","پیش تولید"),Section("pb","b","پیش تولید"))
        val tasks = listOf("پرونده رو بفرستم","با مریم تماس بگیرم","عکس رو بررسی کنم","شماره رو بنویسم","برای ندا پیغام بگذارم")
        val headers = listOf("برای پروژه ماه آبی","#بلو","توی پروژه ماه آبی","پروژه سپیدار","داخل پروژه سپیدار","برای سپیدار")
        val failed = mutableListOf<String>()
        for ((i,header) in headers.withIndex()) for ((j,task) in tasks.withIndex()) {
            val first = if (i<3) "a" else "b"
            val other = if (i<3) "b" else "a"
            val text = "اممم $header، سکشن پیش تولید، امروز نه فردا ساعت هشت صبح $task و با سحر تماس بگیرم. بعدش پروژه ${if (i<3) "سپیدار" else "ماه آبی"} شنبه دارو بخرم"
            val picked = SpeechText.pick(listOf(text),floatArrayOf(.88f),true)
            val rows = QuickParser.parse(picked.text,today,projects,sections=sections)
            if (rows.map { it.project } != listOf(first,first,other) || rows.map { it.section } != listOf("p$first","p$first",null) ||
                rows.first().date.toString() != "2026-12-14" || rows.first().time.toString() != "08:00" || rows.last().date.toString() != "2026-12-19" ||
                !rows.first().title.contains(listOf("پرونده","مریم","عکس","شماره","ندا")[j]) || !rows[1].title.contains("سحر") || !rows.last().title.contains("دارو")) failed += "$i/$j"
        }
        println("GOLDEN separate synthetic batches=${30-failed.size}/30 $failed")
        assertTrue(failed.isEmpty(),failed.toString())
    }
}
