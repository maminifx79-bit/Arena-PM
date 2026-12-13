package ir.avayekar

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.room.withTransaction
import androidx.work.*
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import retrofit2.Response

@EntryPoint @InstallIn(SingletonComponent::class)
interface DbAccess { fun database(): Store }
fun Context.db() = EntryPointAccessors.fromApplication(applicationContext, DbAccess::class.java).database()
fun Context.online(): Boolean {
    val cm = getSystemService(ConnectivityManager::class.java)
    return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
}

suspend fun Context.waitForConnection(id: String, dao: VoiceDao) {
    dao.status(id, "WAITING_NETWORK")
    enqueueVoice(id, true)
}

fun Context.enqueueVoice(id: String, notifyOnly: Boolean = false) {
    val job = OneTimeWorkRequestBuilder<VoiceWorker>().setInputData(workDataOf("id" to id, "notify" to notifyOnly))
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
    WorkManager.getInstance(this).enqueueUniqueWork("voice:$notifyOnly:$id", ExistingWorkPolicy.KEEP, job)
}

private class Rejected(val code: Int, val detail: String): Exception()
private fun Response<ResponseBody>.json(): JSONObject {
    if (isSuccessful) return JSONObject(requireNotNull(body()).string())
    errorBody()?.close()
    throw Rejected(code(), when (code()) {
        401 -> "توکن برنامه معتبر نیست."
        402 -> "سقف هزینه یا اعتبار سرویس تمام شده است."
        400 -> "فایل صوتی معتبر نیست."
        429 -> "تعداد درخواست‌ها زیاد است. بعداً تلاش کنید."
        422 -> "نتیجهٔ تشخیص معتبر نیست. دوباره تلاش کنید."
        else -> "سرویس موقتاً در دسترس نیست."
    })
}

class VoiceWorker(context: Context, params: WorkerParameters): CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString("id") ?: return Result.failure()
        val db = applicationContext.db()
        val dao = db.voice()
        val item = dao.get(id) ?: return Result.success()
        if (inputData.getBoolean("notify", false)) {
            if (item.processing_status == "WAITING_NETWORK") {
                dao.status(id,"RECORDED")
                notifyReady()
            }
            return Result.success()
        }
        if (item.processing_status !in setOf("RECORDED", "WAITING_NETWORK", "TRANSCRIBING", "EXTRACTING", "FAILED_RETRYABLE")) return Result.success()
        suspend fun failed(message: String, transient: Boolean): Result {
            val retry = transient && runAttemptCount < 2
            dao.status(id, "FAILED_RETRYABLE", message)
            return if (retry) Result.retry() else Result.failure()
        }
        try {
            val config = applicationContext.cloudConfig()
            if (!config.enabled || !config.valid()) return failed("نشانی و توکن سرویس را در تنظیمات وارد کنید.", false)
            val api = config.api()
            val segments = dao.segments(id)
            val text = item.transcript ?: run {
                if (segments.isEmpty()) return failed("فایل صوتی پیدا نشد.",false)
                if (dao.status(id,"TRANSCRIBING") != 1) return Result.success()
                val full = segments.map { segment ->
                    segment.transcript ?: run {
                        val file = File(segment.file_path)
                        if (!file.exists() || file.readBytes().sha256() != segment.sha256) {
                            dao.status(id, "FAILED_PERMANENT", "فایل صوتی خراب است.")
                            return Result.failure()
                        }
                        val fields = mapOf("request_id" to id, "language" to "fa", "segment_index" to segment.segment_index.toString(),
                            "segment_count" to segments.size.toString()).mapValues { it.value.toRequestBody("text/plain".toMediaType()) }
                        val audio = MultipartBody.Part.createFormData("audio", file.name, file.asRequestBody("audio/wav".toMediaType()))
                        val result = api.transcribe("$id:${segment.segment_index}", audio, fields).json()
                        require(result.getString("request_id") == id && result.getInt("segment_index") == segment.segment_index)
                        val part = result.getString("transcript")
                        require(part.isNotBlank())
                        dao.update(segment.copy(transcript = part, status = "TRANSCRIBED"))
                        part
                    }
                }.joinToString(" ")
                if (dao.transcribed(id,full) != 1) return Result.success()
                full
            }
            if (!item.retain_audio) segments.forEach { File(it.file_path).delete() }
            if (dao.status(id,"EXTRACTING") != 1) return Result.success()
            val projects = JSONArray()
            val aliases = dao.aliases().groupBy { it.project_id }
            for (p in db.records().projects().first().filterNot { it.is_archived }.take(200)) {
                val names = aliases[p.id].orEmpty()
                projects.put(JSONObject().put("id",p.id).put("name",p.name)
                    .put("aliases",JSONArray(names.filter { it.kind == "alias" }.map { it.alias }))
                    .put("keywords",JSONArray(names.filter { it.kind == "keyword" }.map { it.alias })))
                if (projects.toString().toByteArray().size > 20480) { projects.remove(projects.length()-1); break }
            }
            val zone = ZoneId.of(db.records().setting("timezone") ?: "Asia/Tehran")
            val recorded = Instant.ofEpochMilli(item.created_at).atZone(zone).toOffsetDateTime()
            val payload = JSONObject().put("transcript",text).put("now_local",recorded.toString()).put("timezone",zone.id).put("projects",projects)
            if (Regex("حذف کن|انجام شده|بنداز|علامت بزن|چه کار|فوری کن|تغییر بده").containsMatchIn(Persian.normalize(text))) {
                val open = db.records().tasksIncludingTrash().first().filter { !it.is_completed && it.deleted_at == null && it.status != "ARCHIVED" }.take(100)
                payload.put("open_tasks_for_commands",JSONArray(open.map { JSONObject().put("id",it.id).put("title",it.title).put("project_id",it.project_id).put("due_date",it.due_date) }))
            }
            val response = api.extract(payload.toString().toRequestBody("application/json".toMediaType())).json()
            require(response.getString("schema_version") == "2.0")
            response.getJSONArray("tasks")
            db.withTransaction {
                if (dao.status(id,"PENDING_REVIEW") == 1) {
                    dao.forget(id)
                    dao.result(Extraction(request_id = id, validated_json = response.toString(), status = "pending_review"))
                }
            }
            return Result.success()
        } catch (cancel: CancellationException) { throw cancel }
        catch (e: Rejected) { return failed(e.detail, e.code >= 500 || e.code == 429) }
        catch (_: IOException) { return failed("ارتباط برقرار نشد. دوباره تلاش کنید.", true) }
        catch (_: Exception) { return failed("نتیجهٔ پردازش معتبر نبود. تنظیمات را بررسی کنید.", false) }
    }
    private fun notifyReady() {
        val ctx = applicationContext
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = ctx.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("queue", "صف گفتار", NotificationManager.IMPORTANCE_DEFAULT))
        manager.notify(1002, NotificationCompat.Builder(ctx,"queue").setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("آوای کار").setContentText("درخواست صوتی آمادهٔ پردازش است. برای تأیید وارد صف شوید.").build())
    }
}
