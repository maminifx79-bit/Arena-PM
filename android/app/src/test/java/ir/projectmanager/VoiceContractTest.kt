package ir.projectmanager

import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class VoiceContractTest {
    @Test fun targetMustHaveBeenSentInThisRequest() {
        val context = JSONObject("""{"open_tasks_for_commands":[{"id":"one"}]}""")
        val response = JSONObject("""{"schema_version":"2.0","intent":"delete_task","tasks":[],"command":{"action":"delete","target_task_id":"one"}}""")
        VoiceContract.verify(response,context)
        response.getJSONObject("command").put("target_task_id","two")
        assertThrows(IllegalArgumentException::class.java) { VoiceContract.verify(response,context) }
    }
    @Test fun noDuplicateIdentifiers() {
        val response = JSONObject("""{"schema_version":"2.0","intent":"create_tasks","tasks":[{"client_temp_id":"a","title":"خرید","confidence":1,"source_span":"خرید"}]}""")
        VoiceContract.verify(response,JSONObject())
        val tasks = response.getJSONArray("tasks")
        tasks.put(tasks.getJSONObject(0))
        assertThrows(IllegalArgumentException::class.java) { VoiceContract.verify(response,JSONObject()) }
    }
}
