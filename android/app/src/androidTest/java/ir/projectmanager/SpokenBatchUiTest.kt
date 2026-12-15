package ir.projectmanager

import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SpokenBatchUiTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun finalTranscriptFilesOnceAcrossProjectsWithoutConfirmation() {
        val activity = rule.activity
        val db = activity.store
        val dao = db.records()
        val existing = Project(name="کارگاه فیروزه")
        runBlocking { dao.saveProject(existing,emptyList()) }
        val projects = runBlocking { dao.projects().first() }
        val before = runBlocking { dao.tasksIncludingTrash().first().size }
        val saved = AtomicReference<Receipt>()
        val voice = Dictation().apply { start = { listening = true } }
        lateinit var send: (String) -> Unit
        rule.runOnUiThread {
            activity.setContent {
                QuickAdd(true, LocalDate.now(),ZoneId.of("Asia/Tehran"),null,null,projects,emptyList(),
                    emptyList(),emptyList(),null,emptyMap(),{},dictation = { _,receive ->
                        SideEffect { send = receive }
                        voice
                    }) { saved.set(it) }
            }
        }
        rule.waitUntil(8000) { voice.listening }
        rule.runOnIdle {
            send("پروژه کارگاه فیروزه گزارش بفرستم و با علی تماس بگیرم")
            send("ما")
            send("پروژه باران طلایی فردا پوستر بفرستم")
            send("پروژه باغ نیلی فردا فاکتور بفرستم")
            send("پروژه باران طلایی لوگو رو بررسی کنم")
            voice.partial = "ما"
        }
        rule.waitForIdle()
        assertNull(saved.get())
        assertEquals(before,runBlocking { dao.tasksIncludingTrash().first().size })
        rule.runOnIdle {
            voice.partial = ""
            voice.listening = false
            voice.completed = true
        }
        rule.waitUntil(10000) { saved.get() != null }
        val receipt = saved.get()
        assertEquals(listOf("باران طلایی","باغ نیلی"),receipt.created.map { it.name })
        val (rain,garden) = receipt.created
        val tasks = runBlocking { receipt.tasks.map { dao.task(it)!! } }
        assertEquals(listOf(existing.id,existing.id,rain.id,garden.id,rain.id),tasks.map { it.project_id })
        assertTrue(tasks.none { it.title == "ما" })
        assertEquals(before+5,runBlocking { dao.tasksIncludingTrash().first().size })
        runBlocking {
            db.undoCapture(receipt)
            assertTrue(receipt.tasks.all { dao.task(it)?.deleted_at != null })
            assertTrue(receipt.created.all { dao.project(it.id) == null })
            assertNotNull(dao.project(existing.id))
            dao.removeProject(existing.id,null)
        }
    }

    @Test fun alternativesCanCorrectEarlierSegmentsWithoutDroppingLaterTasks() {
        val activity = rule.activity
        val voice = Dictation().apply { start = { listening = true } }
        lateinit var send: (String) -> Unit
        rule.runOnUiThread {
            activity.setContent {
                QuickAdd(true,LocalDate.now(),ZoneId.of("Asia/Tehran"),null,null,emptyList(),emptyList(),
                    emptyList(),emptyList(),null,emptyMap(),{},dictation = { _,receive ->
                        SideEffect { send = receive }
                        voice
                    }) { error("Never auto-save uncertain choices") }
            }
        }
        rule.waitUntil(8000) { voice.listening }
        val phrase = SpeechPhrase("پروژه بارن گزارش بفرستم",listOf("پروژه باران گزارش بفرستم"))
        val tail = "پروژه سبز نان بخرم"
        rule.runOnIdle {
            voice.uncertain = true
            voice.phrases.add(phrase)
            send(phrase.text)
            voice.phrases.add(SpeechPhrase(tail,emptyList()))
            send(tail)
            voice.listening = false
        }
        rule.onNodeWithText(phrase.others.single()).performScrollTo().performClick()
        rule.onNodeWithTag("quickInput").assertTextContains(phrase.others.single()+"\n"+tail)
        rule.onNodeWithText(phrase.text).performScrollTo().performClick()
        rule.onNodeWithTag("quickInput").assertTextContains(phrase.text+"\n"+tail)
        rule.onNodeWithTag("editSpeech").performScrollTo().performClick()
        val custom = "پروژه باران آبی گزارش بفرستم"
        rule.onNodeWithTag("speechCorrection").performTextReplacement(custom)
        rule.onNodeWithTag("applySpeech").performClick()
        rule.onNodeWithTag("quickInput").assertTextContains(custom+"\n"+tail)
        rule.onNodeWithText(phrase.text).performScrollTo().performClick()
        rule.onNodeWithTag("quickInput").assertTextContains(phrase.text+"\n"+tail)
    }

    @Test fun pausedNaturalPersianSentenceAutoFilesAsSingleTask() {
        val activity = rule.activity
        val db = activity.store
        val dao = db.records()
        val existing = Project(name = "پروژه منابع")
        runBlocking { dao.saveProject(existing, emptyList()) }
        val projects = runBlocking { dao.projects().first() }
        val before = runBlocking { dao.tasksIncludingTrash().first().size }
        val saved = AtomicReference<Receipt>()
        val voice = Dictation().apply { start = { listening = true } }
        lateinit var send: (String) -> Unit
        val today = LocalDate.of(2026, 12, 13)
        rule.runOnUiThread {
            activity.setContent {
                QuickAdd(true, today, ZoneId.of("Asia/Tehran"), null, null, projects, emptyList(),
                    emptyList(), emptyList(), null, emptyMap(), {}, dictation = { _, receive ->
                        SideEffect { send = receive }
                        voice
                    }) { saved.set(it) }
            }
        }
        rule.waitUntil(8000) { voice.listening }
        rule.runOnIdle {
            send("پروژه منابع")
            send("قرارداد پرسنل")
            send("رو تا اخر هفته")
            send("باید ارسال کنم")
            voice.listening = false
            voice.completed = true
        }
        rule.waitUntil(10000) { saved.get() != null }
        val receipt = saved.get()
        assertTrue(receipt.created.isEmpty())
        assertEquals(1, receipt.tasks.size)
        val task = runBlocking { dao.task(receipt.tasks.single())!! }
        assertEquals(existing.id, task.project_id)
        assertEquals("ارسال قرارداد پرسنل", task.title)
        assertEquals(today.plusDays(5).toString(), task.due_date)
        assertEquals(before + 1, runBlocking { dao.tasksIncludingTrash().first().size })
        runBlocking {
            db.undoCapture(receipt)
            dao.removeProject(existing.id, null)
        }
    }
}
