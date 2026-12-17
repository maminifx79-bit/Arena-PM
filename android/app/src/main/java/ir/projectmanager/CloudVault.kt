package ir.projectmanager

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class OnlineMode(val id: String) {
    OPENAI("openai"),
    BACKEND("backend");

    companion object {
        fun from(value: String?): OnlineMode =
            entries.firstOrNull { it.id == value } ?: OPENAI
    }
}

data class OnlineConfig(
    val mode: OnlineMode = OnlineMode.OPENAI,
    val baseUrl: String = "https://api.openai.com/v1",
    val secret: String = "",
    val sttModel: String = "gpt-4o-transcribe",
    val llmModel: String = "gpt-4.1",
    val sendAudio: Boolean = true,
    val useForTasks: Boolean = true,
    val useForNotes: Boolean = true,
) {
    val cleanBaseUrl: String get() = baseUrl.trim().trimEnd('/')

    fun isValid(): Boolean {
        if (!CloudVault.isValidHttpsUrl(cleanBaseUrl)) return false
        if (secret.isBlank()) return false
        return when (mode) {
            OnlineMode.OPENAI -> llmModel.isNotBlank()
            OnlineMode.BACKEND -> secret.trim().length >= 32
        }
    }
}

/** Encrypts online API keys/tokens with Android Keystore AES-256-GCM.
 * Never persists secrets in Room or plaintext preferences. */
object CloudVault {
    private const val PREFS = "pm_cloud_vault"
    private const val KEY_ALIAS = "pm_cloud_vault_v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun isValidHttpsUrl(raw: String): Boolean {
        val url = raw.trim()
        if (!url.startsWith("https://", ignoreCase = true)) return false
        return runCatching {
            val uri = URI(url)
            uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    fun isEnabled(prefs: Map<String, String>): Boolean = prefs["online.assist"] == "true"

    fun hasCustomProvider(context: Context): Boolean = load(context).isValid()

    fun isConfigured(context: Context): Boolean = hasCustomProvider(context)

    fun activeForTasks(context: Context, prefs: Map<String, String>): Boolean {
        if (!isEnabled(prefs)) return false
        val cfg = load(context)
        return if (cfg.isValid()) cfg.useForTasks else true
    }

    fun activeForNotes(context: Context, prefs: Map<String, String>): Boolean {
        if (!isEnabled(prefs)) return false
        val cfg = load(context)
        return if (cfg.isValid()) cfg.useForNotes else true
    }

    fun hasNetwork(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    fun load(context: Context): OnlineConfig {
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val encrypted = sp.getString("secret_enc", null)
        val secret = if (encrypted.isNullOrBlank()) "" else decrypt(encrypted).orEmpty()
        return OnlineConfig(
            mode = OnlineMode.from(sp.getString("mode", OnlineMode.OPENAI.id)),
            baseUrl = sp.getString("base_url", "https://api.openai.com/v1").orEmpty(),
            secret = secret,
            sttModel = sp.getString("stt_model", "gpt-4o-transcribe").orEmpty(),
            llmModel = sp.getString("llm_model", "gpt-4.1").orEmpty(),
            sendAudio = sp.getBoolean("send_audio", true),
            useForTasks = sp.getBoolean("use_tasks", true),
            useForNotes = sp.getBoolean("use_notes", true),
        )
    }

    fun save(context: Context, config: OnlineConfig) {
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val trimmedSecret = config.secret.trim()
        val encrypted = if (trimmedSecret.isEmpty()) "" else encrypt(trimmedSecret)
        sp.edit()
            .putString("mode", config.mode.id)
            .putString("base_url", config.cleanBaseUrl)
            .putString("secret_enc", encrypted)
            .putString("stt_model", config.sttModel.trim())
            .putString("llm_model", config.llmModel.trim())
            .putBoolean("send_audio", config.sendAudio)
            .putBoolean("use_tasks", config.useForTasks)
            .putBoolean("use_notes", config.useForNotes)
            .apply()
    }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String? = runCatching {
        val parts = stored.split(':', limit = 2)
        if (parts.size != 2) return null
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    }.getOrNull()
}
