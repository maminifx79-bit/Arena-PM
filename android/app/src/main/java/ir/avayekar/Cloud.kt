package ir.avayekar

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.ResponseBody
import org.json.JSONObject
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.*

private val Context.settings by preferencesDataStore("avaye")
private val cloud = stringPreferencesKey("cloud")
private const val KEY = "avaye-api"

@Synchronized
private fun appKey(): SecretKey {
    val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (keys.getKey(KEY, null) as? SecretKey)?.let { return it }
    val spec = KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
    return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply { init(spec) }.generateKey()
}

class CloudConfig(val url: String = "", val token: String = "", val enabled: Boolean = false, val retain: Boolean = false) {
    fun valid(): Boolean {
        val address = url.toHttpUrlOrNull() ?: return false
        return address.isHttps && address.username.isEmpty() && address.password.isEmpty() && address.query == null &&
            address.fragment == null && token.length >= 32 && token.all { it.code in 33..126 }
    }
}

suspend fun Context.saveCloud(value: CloudConfig) {
    require(!value.enabled || value.valid())
    val bytes = JSONObject().put("url", value.url).put("token", value.token).put("enabled", value.enabled)
        .put("retain", value.retain).toString().toByteArray()
    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, appKey()) }
    val payload = cipher.iv + cipher.doFinal(bytes)
    settings.edit { it[cloud] = Base64.encodeToString(payload, Base64.NO_WRAP) }
}

suspend fun Context.cloudConfig(): CloudConfig {
    val raw = settings.data.first()[cloud] ?: return CloudConfig()
    val bytes = Base64.decode(raw, Base64.NO_WRAP)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(Cipher.DECRYPT_MODE, appKey(), GCMParameterSpec(128, bytes, 0, 12))
    }
    val value = JSONObject(String(cipher.doFinal(bytes, 12, bytes.size-12), Charsets.UTF_8))
    return CloudConfig(value.getString("url"), value.getString("token"), value.getBoolean("enabled"), value.getBoolean("retain"))
}

interface CloudApi {
    @Multipart @POST("v1/speech/transcribe")
    suspend fun transcribe(@Header("Idempotency-Key") key: String, @Part audio: MultipartBody.Part,
        @PartMap fields: Map<String, @JvmSuppressWildcards RequestBody>): Response<ResponseBody>
    @POST("v1/tasks/extract") suspend fun extract(@Body data: RequestBody): Response<ResponseBody>
    @GET("v1/usage") suspend fun usage(): Response<ResponseBody>
}

fun CloudConfig.api(): CloudApi {
    require(enabled && valid())
    val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .readTimeout(200, TimeUnit.SECONDS).writeTimeout(90, TimeUnit.SECONDS)
        .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer $token").build()) }
        .build()
    return Retrofit.Builder().baseUrl(url.trimEnd('/') + "/").client(client).build().create(CloudApi::class.java)
}
