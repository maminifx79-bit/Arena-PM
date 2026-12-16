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
        "restore_task" to "restore",
        "purge_task" to "purge",
        "empty_trash" to "empty_trash",
        "copy_task" to "copy",
        "query_tasks" to "query",
    )
    private val projectCommands = setOf(
        "create_project",
        "rename_project",
        "update_project",
        "archive_project",
        "unarchive_project",
        "delete_project",
    )
    private val sectionCommands = setOf(
        "create_section",
        "rename_section",
        "move_section",
        "duplicate_section",
        "archive_section",
        "unarchive_section",
        "reorder_section",
        "delete_section",
    )
    private val allowedChangeKeys = setOf(
        "title",
        "priority",
        "due_date",
        "due_time",
        "description",
        "append_description",
        "clear_description",
        "project_id",
        "section_name",
        "clear_date",
        "clear_time",
        "clear_project",
        "clear_section",
        "status",
        "recurrence_rule",
        "clear_repeat",
        "reminder_offsets_minutes",
        "clear_reminders",
        "snooze_minutes",
        "add_tags",
        "remove_tags",
        "clear_tags",
        "add_subtasks",
        "complete_subtask",
        "reopen_subtask",
        "remove_subtask",
        "rename_subtask_from",
        "rename_subtask_to",
        "shift_days",
        "shift_minutes",
    )
    private val allowedStatuses = setOf("INBOX", "NEXT", "IN_PROGRESS", "WAITING", "COMPLETED", "ARCHIVED")
    private val allowedPriorities = setOf("none", "low", "normal", "high", "urgent")

    private fun hasId(arr: JSONArray?, id: String): Boolean {
        if (arr == null) return false
        return (0 until arr.length()).any { arr.getJSONObject(it).getString("id") == id }
    }

    private fun requireStringArray(obj: JSONObject, key: String) {
        val arr = obj.getJSONArray(key)
        require(arr.length() > 0)
        for (i in 0 until arr.length()) {
            require(arr.getString(i).isNotBlank())
        }
    }

    fun verify(response: JSONObject, request: JSONObject) {
        require(response.getString("schema_version") == "2.0")
        val intent = response.getString("intent")
        val tasks = response.getJSONArray("tasks")
        val taskAction = taskCommands[intent]
        when {
            taskAction != null -> {
                val command = response.getJSONObject("command")
                require(command.getString("action") == taskAction)
                if (taskAction != "query" && taskAction != "empty_trash") {
                    val id = command.getString("target_task_id")
                    val allowed = when (taskAction) {
                        "reopen" -> request.optJSONArray("completed_tasks_for_commands")
                            ?: request.getJSONArray("open_tasks_for_commands")
                        "restore", "purge" -> request.optJSONArray("trashed_tasks_for_commands")
                            ?: request.getJSONArray("open_tasks_for_commands")
                        else -> request.getJSONArray("open_tasks_for_commands")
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
                        if ("append_description" in keys) require(fields.getString("append_description").isNotBlank())
                        if ("priority" in keys) require(fields.getString("priority") in allowedPriorities)
                        if ("status" in keys) require(fields.getString("status") in allowedStatuses)
                        if ("recurrence_rule" in keys) require(fields.getString("recurrence_rule").startsWith("FREQ="))
                        if ("project_id" in keys) require(hasId(request.optJSONArray("projects"), fields.getString("project_id")))
                        if ("snooze_minutes" in keys) require(fields.getInt("snooze_minutes") in 1..525600)
                        if ("shift_days" in keys) require(fields.getInt("shift_days") in -3650..3650)
                        if ("shift_minutes" in keys) require(fields.getInt("shift_minutes") in -10080..10080)
                        if ("reminder_offsets_minutes" in keys) {
                            val arr = fields.getJSONArray("reminder_offsets_minutes")
                            require(arr.length() > 0)
                            for (i in 0 until arr.length()) require(arr.getInt(i) in -525600..525600)
                        }
                        if ("add_tags" in keys) requireStringArray(fields, "add_tags")
                        if ("remove_tags" in keys) requireStringArray(fields, "remove_tags")
                        if ("add_subtasks" in keys) requireStringArray(fields, "add_subtasks")
                        if ("complete_subtask" in keys) require(fields.getString("complete_subtask").isNotBlank())
                        if ("reopen_subtask" in keys) require(fields.getString("reopen_subtask").isNotBlank())
                        if ("remove_subtask" in keys) require(fields.getString("remove_subtask").isNotBlank())
                        if ("rename_subtask_from" in keys || "rename_subtask_to" in keys) {
                            require(fields.getString("rename_subtask_from").isNotBlank())
                            require(fields.getString("rename_subtask_to").isNotBlank())
                        }
                    }
                }
            }
            intent in projectCommands -> {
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
                    if (intent == "delete_project" && command.has("move_to_project_id") && !command.isNull("move_to_project_id")) {
                        val destId = command.getString("move_to_project_id")
                        require(destId != pid && hasId(request.optJSONArray("projects"), destId))
                    }
                    if (intent == "update_project") {
                        val hasAny = listOf(
                            "new_project_name", "description", "clear_description", "color_index",
                            "is_default", "add_aliases", "remove_aliases", "add_keywords", "remove_keywords",
                        ).any { command.has(it) && !command.isNull(it) }
                        require(hasAny)
                        if (command.has("color_index") && !command.isNull("color_index")) {
                            require(command.getInt("color_index") in 0..4)
                        }
                    }
                }
            }
            intent in sectionCommands -> {
                val command = response.getJSONObject("command")
                require(command.getString("action") == intent)
                if (intent == "create_section") {
                    require(command.getString("new_section_name").isNotBlank())
                    if (command.has("project_id") && !command.isNull("project_id")) {
                        require(hasId(request.optJSONArray("projects"), command.getString("project_id")))
                    }
                } else {
                    val sid = command.optString("target_section_id").takeIf { it.isNotBlank() && !command.isNull("target_section_id") }
                    if (sid != null) {
                        val pool = request.optJSONArray("sections")
                        require(hasId(pool, sid))
                    } else {
                        require(command.getString("target_section_name").isNotBlank())
                    }
                    if (intent == "rename_section") {
                        require(command.getString("new_section_name").isNotBlank())
                    }
                    if (intent == "move_section") {
                        require(hasId(request.optJSONArray("projects"), command.getString("destination_project_id")))
                    }
                    if (intent == "duplicate_section" && command.has("destination_project_id") && !command.isNull("destination_project_id")) {
                        require(hasId(request.optJSONArray("projects"), command.getString("destination_project_id")))
                    }
                    if (intent == "reorder_section" && command.has("reorder_delta") && !command.isNull("reorder_delta")) {
                        require(command.getInt("reorder_delta") in -100..100)
                    }
                }
            }
            else -> {
                require(intent in listOf("create_tasks", "needs_clarification", "unsupported"))
                require(response.isNull("command"))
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
            if (row.has("subtasks") && !row.isNull("subtasks")) {
                val subs = row.getJSONArray("subtasks")
                for (j in 0 until subs.length()) subs.getString(j)
            }
        }
    }
}
