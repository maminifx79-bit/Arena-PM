package ir.avayekar

import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import kotlinx.coroutines.*

@AndroidEntryPoint
class CaptureService : Service() {
    @Inject lateinit var store: Store
    @Volatile private var stop = false
    @Volatile private var discard = false
    private var active = false
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() {
        stop = true
        scope.cancel()
        super.onDestroy()
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop" || intent?.action == "cancel") {
            discard = intent.action == "cancel"
            stop = true
            if (!active) stopSelf()
            return START_NOT_STICKY
        }
        if (active) return START_NOT_STICKY
        active = true
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("mic", "ضبط گفتار", NotificationManager.IMPORTANCE_LOW))
        val finish = PendingIntent.getService(this, 1, Intent(this, CaptureService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        startForeground(1001, NotificationCompat.Builder(this,"mic").setContentTitle("آوای کار • در حال ضبط")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "پایان ضبط", finish).build())
        scope.launch {
            val id = newId()
            val path = File(noBackupFilesDir, "voice/$id")
            val dao = store.voice()
            try {
                val config = runCatching { applicationContext.cloudConfig() }.getOrDefault(CloudConfig())
                dao.insert(VoiceRequest(id, path.path, processing_status = "RECORDING", retain_audio = config.retain))
                require(path.mkdirs() && path.usableSpace >= 100_000_000)
                capture(id, path, dao)
                if (discard || dao.segments(id).isEmpty()) {
                    path.deleteRecursively()
                    dao.delete(id)
                } else {
                    if (online()) dao.status(id,"RECORDED") else waitForConnection(id, dao)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                dao.status(id, "FAILED_PERMANENT", "ضبط کامل نشد. مجوز و فضای حافظه را بررسی کنید.")
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }
    private suspend fun capture(id: String, path: File, dao: VoiceDao) {
        check(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        val mono = AudioFormat.CHANNEL_IN_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val min = AudioRecord.getMinBufferSize(16000, mono, pcm)
        require(min > 0)
        val mic = AudioRecord(MediaRecorder.AudioSource.MIC, 16000, mono, pcm, maxOf(min, 16384))
        try {
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val block = ByteArray(8192)
            for (index in 0..2) {
                if (stop) break
                val file = File(path, "segment_$index.wav")
                var count = 0
                FileOutputStream(file).use { out ->
                    out.write(Wav.header(0))
                    while (!stop && count < Wav.MAX_BYTES) {
                        val n = mic.read(block, 0, minOf(Wav.MAX_BYTES - count, block.size))
                        check(n > 0)
                        out.write(block, 0, n)
                        count += n
                    }
                }
                if (count == 0) { file.delete(); break }
                Wav.finish(file)
                dao.add(Segment(request_id = id, segment_index = index, file_path = file.path,
                    sha256 = file.readBytes().sha256(), duration_ms = count / 32L, status = "RECORDED"))
            }
        } finally {
            mic.release()
        }
    }
}
