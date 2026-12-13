package ir.avayekar

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.first

/** Reclaim only recordings from a previous process, never this process's live microphone. */
suspend fun Context.recoverVoice(store: Store, startedAt: Long) {
    val dao = store.voice()
    val interrupted = dao.queue().first().filter { it.processing_status == "RECORDING" && it.created_at < startedAt }
    for (item in interrupted) {
        val done = dao.segments(item.id).map { it.segment_index }.toSet()
        val recovered = runCatching {
            val dir = File(noBackupFilesDir,"voice/${item.id}")
            for (index in 0..2) {
                if (index in done) continue
                val file = File(dir,"segment_$index.wav")
                if (!file.isFile || file.length() <= 44) break
                Wav.finish(file)
                dao.add(Segment(request_id = item.id, segment_index = index, file_path = file.path,
                    sha256 = file.readBytes().sha256(),duration_ms = (file.length() - 44) / 32, status = "RECORDED"))
            }
            dao.segments(item.id).isNotEmpty()
        }.getOrDefault(false)
        if (recovered) dao.status(item.id,"RECORDED","ضبط قطع شده بود. پیش از ارسال آن را پخش کنید.")
        else dao.status(item.id,"FAILED_PERMANENT","ضبط کامل نشده است. دوباره ضبط کنید.")
    }
}
