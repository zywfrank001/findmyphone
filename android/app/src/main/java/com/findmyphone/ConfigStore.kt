package com.findmyphone

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Local-only device identity. Nothing here is ever sent to a public repository or log.
 * deviceId is an identifier; securityCode is encrypted with a hardware-backed key when available.
 */
data class DeviceConfig(
    val deviceId: String,
    val securityCode: String,
    val apiBaseUrl: String,
    val pollIntervalMinutes: Int,
    val callTriggerEnabled: Boolean = true
)

object ConfigStore {
    private const val PREFS = "findmyphone_config"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_CODE_CIPHER = "security_code_cipher"
    private const val KEY_CODE_IV = "security_code_iv"
    private const val KEY_API_BASE = "api_base_url"
    private const val KEY_POLL_MINUTES = "poll_interval_minutes"
    private const val KEY_CALL_TRIGGER = "call_trigger_enabled"
    private const val KEYSTORE_ALIAS = "findmyphone_security_code_key"
    private const val GCM_TAG_BITS = 128
    private const val IV_BYTES = 12

    // Placeholder: must be replaced with your own backend base URL in the app UI.
    const val DEFAULT_API_BASE = "https://example.invalid"
    const val DEFAULT_POLL_MINUTES = 10
    const val DEFAULT_CALL_TRIGGER = true

    fun hasDevice(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_DEVICE_ID, null)?.isNotBlank() == true

    fun load(context: Context): DeviceConfig {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return DeviceConfig(
            deviceId = prefs.getString(KEY_DEVICE_ID, "") ?: "",
            securityCode = readCode(context, prefs),
            apiBaseUrl = prefs.getString(KEY_API_BASE, DEFAULT_API_BASE) ?: DEFAULT_API_BASE,
            pollIntervalMinutes = prefs.getInt(KEY_POLL_MINUTES, DEFAULT_POLL_MINUTES),
            callTriggerEnabled = prefs.getBoolean(KEY_CALL_TRIGGER, DEFAULT_CALL_TRIGGER)
        )
    }

    fun save(context: Context, config: DeviceConfig) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val encrypted = encryptCode(context, config.securityCode)
        prefs.edit()
            .putString(KEY_DEVICE_ID, config.deviceId.trim())
            .putString(KEY_CODE_CIPHER, encrypted?.first)
            .putString(KEY_CODE_IV, encrypted?.second)
            .putString(KEY_API_BASE, config.apiBaseUrl.trim())
            .putInt(KEY_POLL_MINUTES, config.pollIntervalMinutes.coerceIn(5, 60))
            .putBoolean(KEY_CALL_TRIGGER, config.callTriggerEnabled)
            .apply()
    }

    fun newDeviceId(): String = UUID.randomUUID().toString()

    fun newSecurityCode(): String = buildString {
        val random = SecureRandom()
        repeat(6) { append(random.nextInt(10)) }
    }

    private fun readCode(context: Context, prefs: android.content.SharedPreferences): String {
        val cipherText = prefs.getString(KEY_CODE_CIPHER, null) ?: return ""
        val iv = prefs.getString(KEY_CODE_IV, null) ?: return ""
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(context), GCMParameterSpec(GCM_TAG_BITS, Base64.decode(iv, Base64.DEFAULT)))
            String(cipher.doFinal(Base64.decode(cipherText, Base64.DEFAULT)), Charsets.UTF_8)
        } catch (_: Exception) {
            // Keystore key lost or data tampered with: treat as not configured.
            ""
        }
    }

    private fun encryptCode(context: Context, code: String): Pair<String, String>? {
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey(context))
            val cipherText = cipher.doFinal(code.toByteArray(Charsets.UTF_8))
            val iv = cipher.iv ?: ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
            Base64.encodeToString(cipherText, Base64.DEFAULT) to Base64.encodeToString(iv, Base64.DEFAULT)
        } catch (_: Exception) {
            null
        }
    }

    private fun secretKey(context: Context): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEYSTORE_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { return it }

        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }
            .generateKey()
    }
}
