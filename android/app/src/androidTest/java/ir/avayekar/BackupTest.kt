package ir.avayekar

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BackupTest {
    @Test fun roundTripMergeAndCorruption() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val db = Room.inMemoryDatabaseBuilder(context,Store::class.java).build()
        val dest = Room.inMemoryDatabaseBuilder(context,Store::class.java).build()
        try {
            val t = Task(title = "خرید")
            db.records().save(t,emptyList(),listOf("شخصی"))
            val bytes = ByteArrayOutputStream().also { Backup.export(db,it) }.toByteArray()
            assertTrue(runCatching { Backup.read(bytes.copyOf(20).inputStream()) }.isFailure)
            val data = Backup.read(bytes.inputStream())
            Backup.restore(context,dest,data,true)
            Backup.restore(context,dest,data,false)
            assertEquals(db.records().task(t.id),dest.records().task(t.id))
            assertEquals(listOf("شخصی"),dest.records().labels(t.id))
        } finally { db.close(); dest.close() }
    }
}
