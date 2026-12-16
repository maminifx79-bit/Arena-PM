package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
import org.json.JSONArray
import org.json.JSONObject

/** Only a well-scoped response may enter the pending-review table. Never returns a DB mutation. */
object VoiceContract {
    private val taskCommands = mapOf(
        "update_task" to "update",
        "complete_task" to "complete",
        "reopen_task" to "reopen",
        "delete_task" to "delete",
        "copy_task" to "copy",
        "query_tasks" to "query",
    )
    private val projectCommands = setOf(
        "create_project",
        "rename_project",
        "archive_project",
        "unarchive_project",
        "delete_project",
    )
    private val allowedChangeKeys = setOf(
        "title",
        "priority",
        "due_date",
        "due_time",
        "description",
        "project_id",
        "section_name",
        "clear_date",
        "clear_time",
        "clear_project",
    )

    private fun hasId(arr: JSONArray?, id: String): Boolean {
        if (arr == null) return false
        return (0 until arr.length()).any { arr.getJSONObject(it).getString("id") == id }
    }

    fun verify(response: JSONObject, request: JSONObject) {
        require(response.getString("schema_version") == "2.0")
        val intent = response.getString("intent")
        val tasks = response.getJSONArray("tasks")
        val taskAction = taskCommands[intent]
        if (taskAction == null && intent !in projectCommands) {
            require(intent in listOf("create_tasks", "needs_clarification", "unsupported"))
            require(response.isNull("command"))
        } else if (taskAction != null) {
            val command = response.getJSONObject("command")
            require(command.getString("action") == taskAction)
            if (taskAction != "query") {
                val id = command.getString("target_task_id")
                val allowed = if (taskAction == "reopen") {
                    request.optJSONArray("completed_tasks_for_commands") ?: request.getJSONArray("open_tasks_for_commands")
                } else {
                    request.getJSONArray("open_tasks_for_commands")
                }
                require(hasId(allowed, id))
                if (taskAction == "update" || (taskAction == "copy" && command.has("changes") && !command.isNull("changes"))) {
                    val fields = command.getJSONObject("changes")
                    val keys = fields.keys().asSequence().filterNot { fields.isNull(it) }.toSet()
                    if (taskAction == "update") require(keys.isNotEmpty())
                    require(allowedChangeKeys.containsAll(keys))
                    if ("due_date" in keys) SolarDate.from(LocalDate.parse(fields.getString("due_date")))
                    if ("due_time" in keys) LocalTime.parse(fields.getString("due_time"))
                    if ("title" in keys) require(fields.getString("title").isNotBlank())
                    if ("priority" in keys) require(fields.getString("priority") in setOf("none", "low", "normal", "high", "urgent"))
                    if ("project_id" in keys) require(hasId(request.optJSONArray("projects"), fields.getString("project_id")))
                }
            }
        } else {
            val command = response.getJSONObject("command")
            require(command.getString("action") == intent)
            if (intent == "create_project" || intent == "rename_project") {
                require(command.getString("new_project_name").isNotBlank())
            }
            if (intent != "create_project") {
                val pid = command.getString("target_project_id")
                val pool = if (intent == "unarchive_project") {
                    request.optJSONArray("archived_projects") ?: request.optJSONArray("projects")
                } else {
                    request.optJSONArray("projects")
                }
                require(hasId(pool, pid))
            }
        }
        if (intent != "create_tasks") require(tasks.length() == 0)
        val seen = mutableSetOf<String>()
        for (i in 0 until tasks.length()) {
            val row = tasks.getJSONObject(i)
            val id = row.getString("client_temp_id")
            require(id.isNotBlank() && seen.add(id))
            require(row.getString("title").isNotBlank())
            row.getDouble("confidence")
            row.getString("source_span")
        }
    }
}
