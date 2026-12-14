package ir.projectmanager

import org.json.JSONObject

/** Only a well-scoped response may enter the pending-review table. Never returns a DB mutation. */
object VoiceContract {
    private val commands = mapOf("update_task" to "update", "complete_task" to "complete", "delete_task" to "delete", "query_tasks" to "query")

    fun verify(response: JSONObject, request: JSONObject) {
        require(response.getString("schema_version") == "2.0")
        val intent = response.getString("intent")
        val tasks = response.getJSONArray("tasks")
        val action = commands[intent]
        if (action == null) {
            require(intent in listOf("create_tasks", "needs_clarification", "unsupported"))
            require(response.isNull("command"))
        } else {
            val command = response.getJSONObject("command")
            require(command.getString("action") == action)
            if (action != "query") {
                val allowed = request.getJSONArray("open_tasks_for_commands")
                val id = command.getString("target_task_id")
                require((0 until allowed.length()).any { allowed.getJSONObject(it).getString("id") == id })
                if (action == "update") {
                    val fields = command.getJSONObject("changes")
                    val keys = fields.keys().asSequence().filterNot { fields.isNull(it) }.toSet()
                    require(keys.isNotEmpty() && setOf("title","priority","due_date").containsAll(keys))
                    if ("due_date" in keys) SolarDate.from(java.time.LocalDate.parse(fields.getString("due_date")))
                    if ("title" in keys) require(fields.getString("title").isNotBlank())
                    if ("priority" in keys) require(fields.getString("priority") in setOf("none","low","normal","high","urgent"))
                }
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
