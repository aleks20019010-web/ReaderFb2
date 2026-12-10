package com.nightread.app.data

import android.util.Log

/**
 * Единая точка обработки и логирования ошибок.
 */
object SyncErrorHandler {
    private const val TAG = "SYNC_ERROR"

    fun logError(contextName: String, e: Throwable, canContinue: Boolean) {
        Log.e(TAG, "Error in $contextName: ${e.message}", e)
        // Здесь можно добавить логику отправки в Crashlytics или хранения в БД
    }

    fun getUserFriendlyMessage(e: Throwable): String {
        return when (e) {
            is java.net.ConnectException -> "Не удалось подключиться к серверу. Проверьте адрес, порт и запущен ли KaraDAV на ПК"
            is javax.net.ssl.SSLException -> "Ошибка SSL-сертификата. Включите «Самоподписанный HTTPS» в настройках KaraDAV"
            is java.net.UnknownHostException -> "Сервер не найден. Проверьте сеть или адрес сервера"
            is java.net.SocketTimeoutException -> "Время ожидания сервера истекло"
            else -> e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Ошибка синхронизации"
        }
    }
}
