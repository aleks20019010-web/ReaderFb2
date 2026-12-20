package com.nightread.app.ui

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.nightread.app.R
import com.nightread.app.data.CloudOAuthHelper
import com.nightread.app.data.GoogleDriveManager
import com.nightread.app.data.OneDriveManager
import com.nightread.app.data.SyncProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * OAuth 2.0 PKCE авторизация для Google Drive и Microsoft OneDrive.
 * Поддерживает как системный браузерный PKCE вход с сохранением refresh_token,
 * так и прямой ввод OAuth-токена для быстрого подключения.
 */
class CloudAuthActivity : BaseActivity() {

    companion object {
        const val EXTRA_PROVIDER_ID = "extra_provider_id"
        private const val PREF_ACTIVE_AUTH_PROVIDER = "active_cloud_oauth_provider"
        private const val TAG = "CloudAuthActivity"
    }

    private var activeProvider: SyncProvider = SyncProvider.GOOGLE_DRIVE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (handleOAuthRedirectIntent(intent)) {
            return
        }

        val providerId = intent.getStringExtra(EXTRA_PROVIDER_ID)
        activeProvider = when (SyncProvider.fromId(providerId)) {
            SyncProvider.ONEDRIVE -> SyncProvider.ONEDRIVE
            else -> SyncProvider.GOOGLE_DRIVE
        }
        getSharedPreferences("cloud_oauth_session", MODE_PRIVATE)
            .edit()
            .putString(PREF_ACTIVE_AUTH_PROVIDER, activeProvider.id)
            .apply()

        showConnectDialog()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthRedirectIntent(intent)
    }

    private fun handleOAuthRedirectIntent(incoming: Intent?): Boolean {
        val data: Uri = incoming?.data ?: return false
        if (data.scheme != "com.nightread.app") return false

        val provider = when {
            data.path?.contains("onedrive") == true -> SyncProvider.ONEDRIVE
            data.path?.contains("gdrive") == true -> SyncProvider.GOOGLE_DRIVE
            else -> {
                val saved = getSharedPreferences("cloud_oauth_session", MODE_PRIVATE)
                    .getString(PREF_ACTIVE_AUTH_PROVIDER, SyncProvider.GOOGLE_DRIVE.id)
                SyncProvider.fromId(saved)
            }
        }
        activeProvider = provider

        val err = data.getQueryParameter("error")
        if (!err.isNullOrBlank()) {
            val desc = data.getQueryParameter("error_description") ?: err
            CustomToast.show(this, "Ошибка авторизации: $desc")
            setResult(RESULT_CANCELED)
            finish()
            return true
        }

        val code = data.getQueryParameter("code")
        val state = data.getQueryParameter("state")
        if (code.isNullOrBlank()) {
            CustomToast.show(this, "Не получен код авторизации")
            setResult(RESULT_CANCELED)
            finish()
            return true
        }

        if (!CloudOAuthHelper.validateOAuthCallbackState(this, provider, state)) {
            CustomToast.show(this, "Ошибка проверки состояния OAuth")
            setResult(RESULT_CANCELED)
            finish()
            return true
        }

        CustomToast.show(this, "Завершение входа в ${providerDisplayName(provider)}...")
        lifecycleScope.launch {
            val exchangeResult = withContext(Dispatchers.IO) {
                CloudOAuthHelper.exchangeAuthorizationCode(this@CloudAuthActivity, provider, code)
            }
            if (exchangeResult.isSuccess) {
                val verified = verifyConnection(provider)
                if (verified.isSuccess) {
                    CustomToast.show(this@CloudAuthActivity, "${providerDisplayName(provider)} подключён")
                    setResult(RESULT_OK)
                } else {
                    CustomToast.show(
                        this@CloudAuthActivity,
                        "Токен получен, но проверка не прошла: ${verified.exceptionOrNull()?.message}"
                    )
                    setResult(RESULT_OK)
                }
            } else {
                val msg = exchangeResult.exceptionOrNull()?.message ?: "ошибка обмена кода"
                Log.e(TAG, "Token exchange failed: $msg")
                CustomToast.show(this@CloudAuthActivity, "Ошибка авторизации: $msg")
                setResult(RESULT_CANCELED)
            }
            finish()
        }
        return true
    }

    private suspend fun verifyConnection(provider: SyncProvider): Result<Unit> = withContext(Dispatchers.IO) {
        return@withContext runCatching {
            when (provider) {
                SyncProvider.GOOGLE_DRIVE -> {
                    GoogleDriveManager.getAccountInfo(this@CloudAuthActivity)
                }
                SyncProvider.ONEDRIVE -> {
                    OneDriveManager.getAccountInfo(this@CloudAuthActivity)
                }
                else -> Unit
            }
            Unit
        }
    }

    private fun showConnectDialog() {
        val provider = activeProvider
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val smallGap = (8 * density).toInt()
        val textPrimary = ContextCompat.getColor(this, R.color.text_primary)
        val textSecondary = ContextCompat.getColor(this, R.color.text_secondary)
        val goldColor = Color.parseColor("#E5C07B")

        val redirectUri = if (provider == SyncProvider.GOOGLE_DRIVE) {
            CloudOAuthHelper.GDRIVE_REDIRECT_URI
        } else {
            CloudOAuthHelper.ONEDRIVE_REDIRECT_URI
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }

        TextView(this).apply {
            text = "Для входа через браузер (OAuth 2.0 PKCE) укажите ваш Client ID с redirect URI:\n$redirectUri\n\nЛибо вставьте готовый OAuth Access Token ниже."
            textSize = 12f
            setTextColor(textSecondary)
            setPadding(0, 0, 0, smallGap)
        }.also { container.addView(it) }

        TextView(this).apply {
            text = "OAuth Client ID"
            textSize = 12f
            setTextColor(goldColor)
        }.also { container.addView(it) }

        val editTextBg = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = 10f * density
            setColor(Color.parseColor("#1C2029"))
            setStroke((1 * density).toInt(), Color.parseColor("#282D38"))
        }
        val innerPad = (12 * density).toInt()

        val etClientId = EditText(this).apply {
            setText(CloudOAuthHelper.getClientId(this@CloudAuthActivity, provider))
            hint = if (provider == SyncProvider.GOOGLE_DRIVE) {
                "xxxx.apps.googleusercontent.com"
            } else {
                "00000000-0000-0000-0000-000000000000"
            }
            setTextColor(textPrimary)
            setHintTextColor(textSecondary)
            setSingleLine(true)
            textSize = 14f
            background = editTextBg
            setPadding(innerPad, innerPad, innerPad, innerPad)
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = smallGap
                bottomMargin = smallGap
            }
            layoutParams = params
        }.also { container.addView(it) }

        TextView(this).apply {
            text = "Или Access Token напрямую (необязательно)"
            textSize = 12f
            setTextColor(goldColor)
            setPadding(0, smallGap, 0, 0)
        }.also { container.addView(it) }

        val etManualToken = EditText(this).apply {
            hint = "ya29... / EwB..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 3
            setTextColor(textPrimary)
            setHintTextColor(textSecondary)
            textSize = 13f
            background = editTextBg
            setPadding(innerPad, innerPad, innerPad, innerPad)
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = smallGap
            }
            layoutParams = params
        }.also { container.addView(it) }

        val dialog = MaterialAlertDialogBuilder(this, R.style.SettingsDialogStyle)
            .setTitle("Вход в ${providerDisplayName(provider)}")
            .setView(container)
            .setPositiveButton("Войти через браузер", null)
            .setNeutralButton("Сохранить токен", null)
            .setNegativeButton("Отмена") { _, _ ->
                setResult(RESULT_CANCELED)
                finish()
            }
            .setOnCancelListener {
                setResult(RESULT_CANCELED)
                finish()
            }
            .create()

        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.parseColor("#12141A")))
            dialog.applyStarryBackground()
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.setTextColor(goldColor)
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL)?.setTextColor(goldColor)
            dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)?.setTextColor(textSecondary)

            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val clientId = etClientId.text.toString().trim()
                if (clientId.isBlank()) {
                    CustomToast.show(this, "Укажите OAuth Client ID или вставьте токен")
                    return@setOnClickListener
                }
                CloudOAuthHelper.setClientId(this, provider, clientId)
                val authUri = CloudOAuthHelper.buildAuthorizeUrl(this, provider, clientId)
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, authUri))
                    dialog.dismiss()
                } catch (e: Exception) {
                    CustomToast.show(this, "Не удалось открыть браузер: ${e.message}")
                }
            }

            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val manualToken = etManualToken.text.toString().trim()
                if (manualToken.isBlank()) {
                    CustomToast.show(this, "Вставьте Access Token")
                    return@setOnClickListener
                }
                CloudOAuthHelper.saveTokens(this, provider, accessToken = manualToken)
                dialog.dismiss()
                CustomToast.show(this, "Проверка подключения к ${providerDisplayName(provider)}...")
                lifecycleScope.launch {
                    val res = verifyConnection(provider)
                    if (res.isSuccess) {
                        CustomToast.show(this@CloudAuthActivity, "${providerDisplayName(provider)} подключён")
                        setResult(RESULT_OK)
                    } else {
                        CloudOAuthHelper.clearAuth(this@CloudAuthActivity, provider)
                        CustomToast.show(
                            this@CloudAuthActivity,
                            "Недействительный токен: ${res.exceptionOrNull()?.message ?: "ошибка"}"
                        )
                        setResult(RESULT_CANCELED)
                    }
                    finish()
                }
            }
        }

        dialog.show()
    }

    private fun providerDisplayName(provider: SyncProvider): String = when (provider) {
        SyncProvider.GOOGLE_DRIVE -> "Google Drive"
        SyncProvider.ONEDRIVE -> "OneDrive"
        SyncProvider.YANDEX_DISK -> "Яндекс Диск"
        SyncProvider.KARADAV -> "KaraDAV"
    }
}
