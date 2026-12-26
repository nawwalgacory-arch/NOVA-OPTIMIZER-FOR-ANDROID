package com.nova.fpsbooster

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Server-authoritative USER/SUPPORT license client.
 * No access is granted from local expiry timestamps; server response is authoritative.
 */
class LicenseClient(private val context: Context) {
    data class Result(
        val ok: Boolean,
        val reason: String = "",
        val tier: String = "",
        val expiresAt: String = ""
    )

    companion object {
        private const val PREFS = "nova_license_session"
        private const val KEY_ALIAS = "nova_license_keystore_v1"
        private const val KEY_CIPHER = "license_key_cipher"
        private const val KEY_IV = "license_key_iv"
        private const val INSTALL_ID = "install_id"
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    @Volatile private var adminAccessToken: String? = null
    data class AdminResult(val ok: Boolean, val reason: String = "", val data: JSONObject? = null)

    private fun installId(): String {
        val existing = prefs.getString(INSTALL_ID, null)
        if (!existing.isNullOrBlank()) return existing
        return UUID.randomUUID().toString().also {
            prefs.edit().putString(INSTALL_ID, it).apply()
        }
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun saveKey(key: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(key.trim().toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString(KEY_CIPHER, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    private fun readKey(): String? {
        return try {
            val encrypted = prefs.getString(KEY_CIPHER, null) ?: return null
            val iv = prefs.getString(KEY_IV, null) ?: return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))
            )
            String(cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (_: Exception) {
            clear()
            null
        }
    }

    fun clear() {
        prefs.edit().remove(KEY_CIPHER).remove(KEY_IV)
            .remove("tier").remove("expires_at").apply()
    }

    fun activeTier(): String = prefs.getString("tier", "") ?: ""

    /** True when an encrypted license key is still saved for an online recheck. */
    fun hasSavedLicense(): Boolean = !readKey().isNullOrBlank()

    fun activate(licenseKey: String, callback: (Result) -> Unit) {
        request("activate-license", licenseKey, callback, saveOnSuccess = true)
    }

    fun revalidate(callback: (Result) -> Unit) {
        val key = readKey()
        if (key.isNullOrBlank()) {
            callback(Result(false, "not_activated"))
            return
        }
        request("check-license", key, callback, saveOnSuccess = false)
    }

    fun retryActivation(callback: (Result) -> Unit) {
        val key = readKey()
        if (key.isNullOrBlank()) {
            callback(Result(false, "not_activated"))
            return
        }
        request("activate-license", key, callback, saveOnSuccess = true)
    }

    private fun request(
        endpoint: String,
        licenseKey: String,
        callback: (Result) -> Unit,
        saveOnSuccess: Boolean
    ) {
        // Preserve an activation attempt encrypted so a temporary network/server
        // failure can be retried without asking the user to retype the key.
        if (saveOnSuccess) saveKey(licenseKey)
        Thread {
            val result = try {
                val baseUrl = BuildConfig.SUPABASE_URL.trim().trimEnd('/')
                val anonKey = BuildConfig.SUPABASE_ANON_KEY.trim()
                require(baseUrl.startsWith("https://") && anonKey.isNotBlank()) {
                    "server_not_configured"
                }
                val connection = (URL("$baseUrl/functions/v1/$endpoint").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 12000
                    readTimeout = 12000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("apikey", anonKey)
                    setRequestProperty("Authorization", "Bearer $anonKey")
                }
                val body = JSONObject()
                    .put("licenseKey", licenseKey.trim())
                    .put("installId", installId())
                    .toString()
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                connection.disconnect()
                val json = JSONObject(response)
                val ok = code in 200..299 && json.optBoolean("ok", false)
                if (ok) {
                    val tier = json.optString("tier", "USER")
                    val expiry = json.optString("expires_at", "")
                    if (saveOnSuccess) saveKey(licenseKey)
                    prefs.edit().putString("tier", tier).putString("expires_at", expiry).apply()
                    Result(true, tier = tier, expiresAt = expiry)
                } else {
                    val reason = json.optString("reason", "server_rejected")
                    if (reason in setOf("expired", "revoked", "not_activated_on_device", "invalid_key")) clear()
                    Result(false, reason)
                }
            } catch (e: Exception) {
                Result(false, if (e.message == "server_not_configured") "server_not_configured" else "network_error")
            }
            android.os.Handler(context.mainLooper).post { callback(result) }
        }.start()
    }
    fun verifyDeveloper(accessKey: String, callback: (Boolean, String) -> Unit) {
        Thread {
            val result = try {
                val baseUrl = BuildConfig.SUPABASE_URL.trim().trimEnd('/')
                val anonKey = BuildConfig.SUPABASE_ANON_KEY.trim()
                require(baseUrl.startsWith("https://") && anonKey.isNotBlank()) {
                    "server_not_configured"
                }
                val connection = (URL("$baseUrl/functions/v1/verify-developer").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 12000
                    readTimeout = 12000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("apikey", anonKey)
                    setRequestProperty("Authorization", "Bearer $anonKey")
                }
                val body = JSONObject().put("accessKey", accessKey.trim()).toString()
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                connection.disconnect()
                val json = JSONObject(response)
                Pair(code in 200..299 && json.optBoolean("ok", false),
                    if (code in 200..299 && json.optBoolean("ok", false)) "ok" else json.optString("reason", "invalid_key"))
            } catch (e: Exception) {
                Pair(false, if (e.message == "server_not_configured") "server_not_configured" else "network_error")
            }
            android.os.Handler(context.mainLooper).post { callback(result.first, result.second) }
        }.start()
    }

    private fun adminRequest(endpoint: String, method: String, body: JSONObject?, callback: (AdminResult) -> Unit) {
        Thread {
            val result = try {
                val baseUrl = BuildConfig.SUPABASE_URL.trim().trimEnd('/')
                val anonKey = BuildConfig.SUPABASE_ANON_KEY.trim()
                val token = adminAccessToken
                require(baseUrl.startsWith("https://") && anonKey.isNotBlank()) { "server_not_configured" }
                require(!token.isNullOrBlank()) { "admin_login_required" }
                val connection = (URL(baseUrl + "/functions/v1/" + endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = 15000
                    readTimeout = 15000
                    setRequestProperty("apikey", anonKey)
                    setRequestProperty("Authorization", "Bearer " + token)
                    if (body != null) {
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                    }
                }
                if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                connection.disconnect()
                val json = JSONObject(response.ifBlank { "{}" })
                val ok = code in 200..299 && json.optBoolean("ok", code in 200..299)
                if (code == 401) adminAccessToken = null
                AdminResult(ok, if (ok) "ok" else json.optString("error", json.optString("reason", "request_failed")), json)
            } catch (e: Exception) {
                AdminResult(false, if (e.message == "server_not_configured") "server_not_configured"
                    else if (e.message == "admin_login_required") "admin_login_required" else "network_error")
            }
            android.os.Handler(context.mainLooper).post { callback(result) }
        }.start()
    }

    fun adminSignIn(email: String, password: String, callback: (AdminResult) -> Unit) {
        Thread {
            val result = try {
                val baseUrl = BuildConfig.SUPABASE_URL.trim().trimEnd('/')
                val anonKey = BuildConfig.SUPABASE_ANON_KEY.trim()
                require(baseUrl.startsWith("https://") && anonKey.isNotBlank()) { "server_not_configured" }
                val connection = (URL(baseUrl + "/auth/v1/token?grant_type=password").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15000
                    readTimeout = 15000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("apikey", anonKey)
                }
                val body = JSONObject().put("email", email.trim()).put("password", password).toString()
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                connection.disconnect()
                val json = JSONObject(response.ifBlank { "{}" })
                val token = json.optString("access_token", "")
                if (code in 200..299 && token.isNotBlank()) {
                    adminAccessToken = token
                    AdminResult(true, "ok", json)
                } else {
                    AdminResult(false, if (code == 400 || code == 401) "invalid_login" else "auth_failed", json)
                }
            } catch (e: Exception) {
                AdminResult(false, if (e.message == "server_not_configured") "server_not_configured" else "network_error")
            }
            android.os.Handler(context.mainLooper).post { callback(result) }
        }.start()
    }

    fun adminCreateLicense(tier: String, durationDays: Int, deviceLimit: Int, callback: (AdminResult) -> Unit) {
        val body = JSONObject().put("tier", tier).put("deviceLimit", deviceLimit)
        if (tier == "SUPPORT") body.put("durationMonths", 3) else body.put("durationDays", durationDays)
        adminRequest("admin-create-license", "POST", body, callback)
    }

    fun adminListLicenses(callback: (AdminResult) -> Unit) {
        adminRequest("admin-list-licenses", "GET", null, callback)
    }

    fun adminRevokeLicense(key: String, callback: (AdminResult) -> Unit) {
        adminRequest("admin-revoke-license", "POST", JSONObject().put("licenseKey", key), callback)
    }

    fun adminSignOut() {
        adminAccessToken = null
    }

}
