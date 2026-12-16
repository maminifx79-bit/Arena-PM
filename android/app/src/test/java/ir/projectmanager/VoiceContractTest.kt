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

    @Test fun validatesExtendedTaskProjectAndSectionContracts() {
        val context = JSONObject("""{
            "projects":[{"id":"p1","name":"کاری"},{"id":"p2","name":"مالی"}],
            "sections":[{"id":"s1","project_id":"p1","name":"پیگیری"}],
            "open_tasks_for_commands":[{"id":"t1","title":"گزارش"}],
            "trashed_tasks_for_commands":[{"id":"t9","title":"حذف‌شده"}]
        }""")
        val updateTask = JSONObject("""{
            "schema_version":"2.0","intent":"update_task","tasks":[],
            "command":{"action":"update","target_task_id":"t1","changes":{"status":"IN_PROGRESS","add_tags":["فوری"],"add_subtasks":["مرحله اول"],"snooze_minutes":15}}
        }""")
        VoiceContract.verify(updateTask, context)

        val restoreTask = JSONObject("""{
            "schema_version":"2.0","intent":"restore_task","tasks":[],
            "command":{"action":"restore","target_task_id":"t9"}
        }""")
        VoiceContract.verify(restoreTask, context)

        val renameSection = JSONObject("""{
            "schema_version":"2.0","intent":"rename_section","tasks":[],
            "command":{"action":"rename_section","target_section_id":"s1","new_section_name":"جدید"}
        }""")
        VoiceContract.verify(renameSection, context)

        val badSection = JSONObject("""{
            "schema_version":"2.0","intent":"rename_section","tasks":[],
            "command":{"action":"rename_section","target_section_id":"missing","new_section_name":"جدید"}
        }""")
        assertThrows(IllegalArgumentException::class.java) { VoiceContract.verify(badSection, context) }
    }
}
