package ir.projectmanager

import java.io.File
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Real offline parser, no microphone, network, provider or project history. */
class GoldenCaptureTest {
    private class Metric {
        var total = 0
        val failures = mutableListOf<String>()
        fun check(id: String, correct: Boolean) { total++; if (!correct) failures += id }
        override fun toString() = "${total-failures.size}/$total" + if (failures.isEmpty()) "" else "(${failures.take(12).joinToString()})"
    }
    private fun JSONArray.strings() = List(length()) { getString(it) }
    @Test fun offlineCorpus() {
        val metrics = linkedMapOf<String,Metric>()
        val lines = File(System.getProperty("testData"),"extraction-golden/persian.jsonl").readLines().filter { it.isNotBlank() }
        require(lines.size >= 100)
        for (line in lines) {
            val input = JSONObject(line)
            val id = input.getString("id")
            fun score(name: String,ok: Boolean) = metrics.getOrPut(name) { Metric() }.check(id,ok)
            val expected = input.getJSONObject("expected")
            val date = LocalDate.parse(input.getString("now_local").take(10))
            val projects = input.getJSONArray("projects").let { array -> List(array.length()) { i ->
                val p = array.getJSONObject(i)
                Vocabulary(p.getString("id"),listOf(p.getString("name"))+p.getJSONArray("aliases").strings(),p.getJSONArray("keywords").strings())
            } }
            val text = SpeechText.clean(input.getString("transcript"),true)
            val command = LocalCommand.parse(text,date)
            score("intent",(command?.intent ?: "create_tasks") == expected.getString("intent"))
            if (expected.has("target_task_id")) {
                val open = input.getJSONArray("open_tasks_for_commands")
                val tasks = List(open.length()) { i -> open.getJSONObject(i).let { Task(id=it.getString("id"),title=it.getString("title")) } }
                score("target",command?.matches(tasks)?.singleOrNull()?.id == expected.getString("target_task_id"))
            }
            val rows = if (command == null) QuickParser.parse(text,date,projects) else emptyList()
            val wanted = expected.getJSONArray("tasks")
            if (expected.getString("intent") != "create_tasks") {
                score("noCreate",rows.isEmpty()); continue
            }
            var boundaries = rows.size == wanted.length()
            repeat(wanted.length()) { index ->
                val gold = wanted.getJSONObject(index)
                val row = rows.getOrNull(index)
                val matches = row != null && Persian.key(row.title).contains(Persian.key(gold.getString("key")))
                boundaries = boundaries && matches
                score("keyword",matches)
                if (!gold.isNull("project_id")) score("explicitProject",matches && row?.project == gold.getString("project_id"))
                if (!gold.isNull("due_date")) score("date",matches && row?.date?.toString() == gold.getString("due_date"))
                if (!gold.isNull("priority")) score("priority",matches && row?.priority == gold.getString("priority"))
                if (!gold.isNull("due_time")) score("time",matches && row?.time?.toString() == gold.getString("due_time"))
                if (gold.has("recurrence_rule")) score("repeat",matches && row?.repeat == gold.getString("recurrence_rule"))
                if (gold.has("reminder_offsets_minutes")) score("reminder",matches && row?.reminder == gold.getJSONArray("reminder_offsets_minutes").getInt(0))
                if (gold.optBoolean("ambiguity")) score("ambiguity",matches && row != null && (row.note.isNotBlank() || row.ambiguousHour != null || row.needsReview))
            }
            score("boundaries",boundaries)
        }
        val report = metrics.entries.joinToString("; ") { "${it.key}=${it.value}" }
        println("GOLDEN $report")
        assertTrue(metrics.values.all { it.total > 0 && it.failures.size * 20 <= it.total },report)
    }
}
