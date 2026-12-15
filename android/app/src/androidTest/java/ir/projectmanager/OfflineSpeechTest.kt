package ir.projectmanager

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OfflineSpeechTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val context = test.targetContext

    @Test fun repairInterruptedExtraction() {
        val root = context.cacheDir.resolve("model-repair")
        try {
            val files = PersianModel.files(context,root)
            files.resolve("conf/model.conf").writeText("")
            assertEquals(289L,PersianModel.files(context,root).resolve("conf/model.conf").length())
            assertFalse(files.resolve("test/test.wav").exists())
        } finally { root.deleteRecursively() }
    }

    @Test fun bundledPersianSpeechToTaskWithoutNetwork() = runBlocking {
        assertFalse(CloudVault.isEnabled(emptyMap()))
        assertFalse(CloudVault.activeForTasks(context, emptyMap()))
        assertFalse(CloudVault.activeForNotes(context, emptyMap()))
        // Synthetic espeak-ng fa, rate 140, mono PCM16LE 16 kHz. Only in the test APK.
        val bytes = test.context.assets.open("meeting.pcm").use { it.readBytes() }
        val audio = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val words = mutableListOf<String>()
        PersianModel.session(context) { decoder ->
            while (audio.hasRemaining()) {
                val frame = ShortArray(minOf(audio.remaining(),1600))
                audio.get(frame)
                decoder.feed(frame)?.let { words.add(it.words) }
            }
            words.add(decoder.finish().words)
        }
        val text = words.joinToString(" ").trim()
        assertEquals("فردا ساعت هشت صبح جلسه دارم",text)
        val today = LocalDate.of(2026,12,13)
        val rows = QuickParser.parse(SpeechText.clean(text,true),today,emptyList())
        assertEquals(LocalTime.of(8,0),rows.single().time)
        val zone = ZoneId.of("Asia/Tehran")
        val db = Room.inMemoryDatabaseBuilder(context,Store::class.java).build()
        try {
            val receipt = db.saveSuggestions(rows.map { it.copy(reminder = -15) },zone,true,newId())
            val id = receipt.tasks.single()
            assertEquals("جلسه دارم",db.records().task(id)?.title)
            assertEquals(today.plusDays(1).atTime(7,45).atZone(zone).toInstant().toEpochMilli(),
                db.records().reminders(id).single().reminder_at_utc)
        } finally { db.close() }
        PersianModel.session(context) { decoder ->
            repeat(15) { assertTrue(decoder.feed(ShortArray(1600))?.words.isNullOrEmpty()) }
            assertEquals("",decoder.finish().words)
        }
    }
}
