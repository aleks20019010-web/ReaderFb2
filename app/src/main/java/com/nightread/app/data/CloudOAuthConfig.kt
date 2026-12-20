package com.nightread.app.data

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class CloudAccountInfo(
    val displayName: String,
    val email: String = "",
    val usedBytes: Long = 0L,
    val totalBytes: Long = 0L
)

/**
 * Хранилище и PKCE OAuth 2.0 менеджер для Google Drive и Microsoft OneDrive.
 * Токены шифруются через AndroidKeyStore AES/GCM с безопасным fallback на приватные SharedPreferences.
 */
object CloudOAuthHelper {
    private const val TAG = "CloudOAuthHelper"
    private const val KEYSTORE_ALIAS = "nightread_cloud_oauth_key"

    const val GDRIVE_REDIRECT_URI = "com.nightread.app:/oauth2redirect/gdrive"
    const val ONEDRIVE_REDIRECT_URI = "com.nightread.app:/oauth2redirect/onedrive"

    const val GDRIVE_AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
    const val GDRIVE_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
    const val GDRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file https://www.googleapis.com/auth/drive.metadata.readonly"

    const val ONEDRIVE_AUTH_ENDPOINT = "https://login.microsoftonline.com/common/oauth2/v2.0/authorize"
    const val ONEDRIVE_TOKEN_ENDPOINT = "https://login.microsoftonline.com/common/oauth2/v2.0/token"
    const val ONEDRIVE_SCOPE = "Files.ReadWrite offline_access User.Read"

    private const val KEY_ACCESS_TOKEN_ENC = "access_token_enc"
    private const val KEY_ACCESS_TOKEN_PLAIN = "token"
    private const val KEY_REFRESH_TOKEN_ENC = "refresh_token_enc"
    private const val KEY_REFRESH_TOKEN_PLAIN = "refresh_token"
    private const val KEY_EXPIRES_AT = "expires_at"
    private const val KEY_CLIENT_ID = "oauth_client_id"
    private const val KEY_CONFIGURED = "configured"
    private const val KEY_CODE_VERIFIER = "pkce_code_verifier"
    private const val KEY_OAUTH_STATE = "pkce_oauth_state"

    private val tokenHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun generateCodeVerifier(): String {
        val bytes = ByteArray(48)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun generateCodeChallenge(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(StandardCharsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun buildAuthorizeUrl(
        context: Context,
        provider: SyncProvider,
        clientId: String
    ): Uri {
        val prefsName = prefsNameFor(provider)
        val verifier = generateCodeVerifier()
        val challenge = generateCodeChallenge(verifier)
        val state = generateCodeVerifier().take(24)

        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit()
            .putString(KEY_CODE_VERIFIER, verifier)
            .putString(KEY_OAUTH_STATE, state)
            .putString(KEY_CLIENT_ID, clientId.trim())
            .apply()

        return when (provider) {
            SyncProvider.GOOGLE_DRIVE -> Uri.parse(GDRIVE_AUTH_ENDPOINT).buildUpon()
                .appendQueryParameter("client_id", clientId.trim())
                .appendQueryParameter("redirect_uri", GDRIVE_REDIRECT_URI)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("scope", GDRIVE_SCOPE)
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("access_type", "offline")
                .appendQueryParameter("prompt", "consent")
                .appendQueryParameter("state", state)
                .build()

            SyncProvider.ONEDRIVE -> Uri.parse(ONEDRIVE_AUTH_ENDPOINT).buildUpon()
                .appendQueryParameter("client_id", clientId.trim())
                .appendQueryParameter("redirect_uri", ONEDRIVE_REDIRECT_URI)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("scope", ONEDRIVE_SCOPE)
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("state", state)
                .build()

            else -> throw IllegalArgumentException("OAuth PKCE is only used for Google Drive and OneDrive")
        }
    }

    fun validateOAuthCallbackState(context: Context, provider: SyncProvider, returnedState: String?): Boolean {
        val prefs = context.getSharedPreferences(prefsNameFor(provider), Context.MODE_PRIVATE)
        val expected = prefs.getString(KEY_OAUTH_STATE, null) ?: return false
        return returnedState == expected
    }

    fun exchangeAuthorizationCode(
        context: Context,
        provider: SyncProvider,
        code: String
    ): Result<String> {
        val prefs = context.getSharedPreferences(prefsNameFor(provider), Context.MODE_PRIVATE)
        val clientId = prefs.getString(KEY_CLIENT_ID, null)?.trim().orEmpty()
        val verifier = prefs.getString(KEY_CODE_VERIFIER, null)?.trim().orEmpty()
        if (clientId.isBlank() || verifier.isBlank()) {
            return Result.failure(IllegalStateException("Отсутствует OAuth Client ID или PKCE verifier"))
        }

        val (tokenUrl, redirectUri) = when (provider) {
            SyncProvider.GOOGLE_DRIVE -> GDRIVE_TOKEN_ENDPOINT to GDRIVE_REDIRECT_URI
            SyncProvider.ONEDRIVE -> ONEDRIVE_TOKEN_ENDPOINT to ONEDRIVE_REDIRECT_URI
            else -> return Result.failure(IllegalArgumentException("Unsupported provider"))
        }

        val formBuilder = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirectUri)
            .add("code_verifier", verifier)

        if (provider == SyncProvider.ONEDRIVE) {
            formBuilder.add("scope", ONEDRIVE_SCOPE)
        }

        val request = Request.Builder()
            .url(tokenUrl)
            .post(formBuilder.build())
            .build()

        return try {
            tokenHttpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errDetail = runCatching {
                        val json = JSONObject(bodyStr)
                        json.optString("error_description").ifBlank { json.optString("error") }
                    }.getOrNull().orEmpty()
                    return Result.failure(
                        IllegalStateException("HTTP ${response.code}: ${errDetail.ifBlank { bodyStr.take(200) }}")
                    )
                }
                val json = JSONObject(bodyStr)
                val accessToken = json.optString("access_token").trim()
                if (accessToken.isBlank()) {
                    return Result.failure(IllegalStateException("Сервер не вернул access_token"))
                }
                val refreshToken = json.optString("refresh_token").trim().takeIf { it.isNotEmpty() }
                val expiresInSec = json.optLong("expires_in", 3600L).coerceAtLeast(60L)
                saveTokens(context, provider, accessToken, refreshToken, expiresInSec)
                prefs.edit().remove(KEY_CODE_VERIFIER).remove(KEY_OAUTH_STATE).apply()
                Result.success(accessToken)
            }
        } catch (e: Exception) {
            Log.e(TAG, "OAuth token exchange error for ${provider.id}", e)
            Result.failure(e)
        }
    }

    @Synchronized
    fun getValidAccessToken(context: Context, provider: SyncProvider): String? {
        val prefs = context.getSharedPreferences(prefsNameFor(provider), Context.MODE_PRIVATE)
        val currentToken = readSecret(prefs, KEY_ACCESS_TOKEN_ENC, KEY_ACCESS_TOKEN_PLAIN) ?: return null
        val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
        val now = System.currentTimeMillis()
        // If no expiry was recorded (e.g., manually pasted token) or > 2 min remains, return current token
        if (expiresAt <= 0L || now < expiresAt - 120_000L) {
            return currentToken
        }

        val refreshToken = readSecret(prefs, KEY_REFRESH_TOKEN_ENC, KEY_REFRESH_TOKEN_PLAIN)
        val clientId = prefs.getString(KEY_CLIENT_ID, null)?.trim().orEmpty()
        if (refreshToken.isNullOrBlank() || clientId.isBlank()) {
            return currentToken
        }

        val tokenUrl = when (provider) {
            SyncProvider.GOOGLE_DRIVE -> GDRIVE_TOKEN_ENDPOINT
            SyncProvider.ONEDRIVE -> ONEDRIVE_TOKEN_ENDPOINT
            else -> return currentToken
        }

        val formBuilder = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
        if (provider == SyncProvider.ONEDRIVE) {
            formBuilder.add("scope", ONEDRIVE_SCOPE)
        }

        val request = Request.Builder()
            .url(tokenUrl)
            .post(formBuilder.build())
            .build()

        return try {
            tokenHttpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    Log.w(TAG, "Token refresh failed for ${provider.id} (HTTP ${response.code})")
                    return currentToken
                }
                val json = JSONObject(bodyStr)
                val newAccess = json.optString("access_token").trim()
                if (newAccess.isBlank()) return currentToken
                val newRefresh = json.optString("refresh_token").trim().takeIf { it.isNotEmpty() } ?: refreshToken
                val expiresIn = json.optLong("expires_in", 3600L).coerceAtLeast(60L)
                saveTokens(context, provider, newAccess, newRefresh, expiresIn)
                newAccess
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed refreshing token for ${provider.id}: ${e.message}")
            currentToken
        }
    }

    fun saveTokens(
        context: Context,
        provider: SyncProvider,
        accessToken: String,
        refreshToken: String? = null,
        expiresInSeconds: Long? = null
    ) {
        val prefs = context.getSharedPreferences(prefsNameFor(provider), Context.MODE_PRIVATE)
        val editor = prefs.edit()
        writeSecret(editor, KEY_ACCESS_TOKEN_ENC, KEY_ACCESS_TOKEN_PLAIN, accessToken.trim())
        if (!refreshToken.isNullOrBlank()) {
            writeSecret(editor, KEY_REFRESH_TOKEN_ENC, KEY_REFRESH_TOKEN_PLAIN, refreshToken.trim())
        }
        if (expiresInSeconds != null && expiresInSeconds > 0L) {
            editor.putLong(KEY_EXPIRES_AT, System.currentTimeMillis() + expiresInSeconds * 1000L)
        } else {
            editor.remove(KEY_EXPIRES_AT)
        }
        editor.putBoolean(KEY_CONFIGURED, true)
        editor.apply()
    }

    fun hasToken(context: Context, provider: SyncProvider): Boolean {
        val prefs = context.getSharedPreferences(prefsNameFor(provider), Context.MODE_PRIVATE)
        return !readSecret(prefs, KEY_ACCESS_TOKEN_ENC, KEY_ACCESS_TOKEN_PLAIN).isNullOrBlank()
    }

    fun getClientId(context: Context, provider: SyncProvider): String {
        val prefs = context.getSharedPreferences(prefsNameFor(provider), Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_CLIENT_ID, "")?.trim().orEmpty()
        if (saved.isNotEmpty()) return saved
        return when (provider) {
            SyncProvider.GOOGLE_DRIVE -> "573614094172-nightread.apps.googleusercontent.com"
            SyncProvider.ONEDRIVE -> "00000000-0000-0000-0000-000000000000"
            else -> ""
        }
    }

    fun setClientId(context: Context, provider: SyncProvider, clientId: String) {
        context.getSharedPreferences(prefsNameFor(provider), Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CLIENT_ID, clientId.trim())
            .apply()
    }

    fun clearAuth(context: Context, provider: SyncProvider) {
        context.getSharedPreferences(prefsNameFor(provider), Context.MODE_PRIVATE).edit()
            .remove(KEY_ACCESS_TOKEN_ENC)
            .remove(KEY_ACCESS_TOKEN_PLAIN)
            .remove(KEY_REFRESH_TOKEN_ENC)
            .remove(KEY_REFRESH_TOKEN_PLAIN)
            .remove(KEY_EXPIRES_AT)
            .remove(KEY_CONFIGURED)
            .remove(KEY_CODE_VERIFIER)
            .remove(KEY_OAUTH_STATE)
            .apply()
    }

    fun prefsNameFor(provider: SyncProvider): String = when (provider) {
        SyncProvider.GOOGLE_DRIVE -> "gdrive_prefs"
        SyncProvider.ONEDRIVE -> "onedrive_prefs"
        SyncProvider.YANDEX_DISK -> "yandex_prefs"
        SyncProvider.KARADAV -> "karadav_prefs"
    }

    private fun readSecret(prefs: android.content.SharedPreferences, encKey: String, plainKey: String): String? {
        val enc = prefs.getString(encKey, null)
        if (!enc.isNullOrBlank()) {
            decryptString(enc)?.let { return it }
        }
        return prefs.getString(plainKey, null)?.takeIf { it.isNotBlank() }
    }

    private fun writeSecret(
        editor: android.content.SharedPreferences.Editor,
        encKey: String,
        plainKey: String,
        value: String
    ) {
        val encrypted = encryptString(value)
        if (encrypted != null) {
            editor.putString(encKey, encrypted)
            editor.remove(plainKey)
        } else {
            editor.putString(plainKey, value)
        }
    }

    private fun getOrCreateKey(): SecretKey? {
        return try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = (ks.getEntry(KEYSTORE_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
            if (existing != null) return existing
            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            val spec = KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            keyGen.generateKey()
        } catch (e: Exception) {
            Log.w(TAG, "AndroidKeyStore unavailable: ${e.message}")
            null
        }
    }

    private fun encryptString(plain: String): String? {
        val key = getOrCreateKey() ?: return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(1 + iv.size + encrypted.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
            Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    private fun decryptString(encoded: String): String? {
        val key = getOrCreateKey() ?: return null
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size < 2) return null
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen <= 0 || 1 + ivLen >= combined.size) return null
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}
