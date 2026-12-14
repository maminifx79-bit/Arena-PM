package ir.projectmanager

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

class NotesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    @Test fun longProseSearchAndBackupAreIndependent() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context,Store::class.java).build()
        try {
            val book = Notebook(name = "جلسه‌ها")
            db.notes().saveBook(book)
            val text = "فردا با مشتری صحبت کنم. ".repeat(12000).take(249990) + "انتهای متن"
            assertEquals(250000,text.length)
            val row = Note(book = book.id,body = text,remind = System.currentTimeMillis()+600000)
            db.notes().save(row)
            assertTrue(db.records().tasksIncludingTrash().first().isEmpty())
            assertTrue(db.records().projects().first().isEmpty())
            assertTrue(db.records().alarms().first().isEmpty())
            assertEquals(row.id,db.notes().list("انتهای متن").first().single().id)
            assertEquals(row.id,db.notes().list("مشتري صحبت كنم").first().single().id)
            assertEquals(row.id,db.notes().list("انتهای‌متن").first().single().id)
            assertEquals(160,db.notes().list().first().single().body.length)
            val bytes = ByteArrayOutputStream().also { Backup.export(db,it) }.toByteArray()
            db.notes().removeBook(book.id)
            assertNull(db.notes().get(row.id)?.book)
            db.notes().remove(row.id)
            assertTrue(db.notes().alarms().first().isEmpty())
            Backup.restore(context,db,Backup.read(bytes.inputStream()),true)
            assertEquals(row,db.notes().get(row.id))
            assertEquals(book,db.notes().books().first().single())
        } finally { db.close() }
    }

    @Test fun notebookReminderCanSnoozeAndDismiss() = runBlocking {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        if (Build.VERSION.SDK_INT >= 33) ui.grantRuntimePermission(context.packageName,android.Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 31) ui.executeShellCommand("appops set ${context.packageName} SCHEDULE_EXACT_ALARM allow").use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        val dao = context.db().notes()
        val note = Note(title = "آزمایش یادداشت",remind = System.currentTimeMillis()+3500)
        suspend fun checkAlert() = withTimeout(25000) {
            while (manager.activeNotifications.none { it.tag == note.id }) delay(200)
            manager.activeNotifications.single { it.tag == note.id }.notification
        }
        try {
            dao.save(note)
            val shown = checkAlert()
            assertEquals("notes.bell.1",shown.channelId)
            assertNotNull(shown.contentIntent)
            shown.actions[0].actionIntent.send()
            withTimeout(8000) { while (dao.get(note.id)?.remind == note.remind || manager.activeNotifications.any { it.tag == note.id }) delay(100) }
            assertTrue(dao.get(note.id)!!.remind!! > note.remind!!)
            dao.save(note.copy(remind = System.currentTimeMillis()+3000))
            checkAlert().actions[1].actionIntent.send()
            withTimeout(8000) { while (dao.get(note.id)?.remind != null) delay(100) }
            assertEquals(note.title,dao.get(note.id)?.title)
        } finally { dao.remove(note.id) }
    }
}
