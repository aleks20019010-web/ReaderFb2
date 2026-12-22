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
        val root = unwrapCause(e)
        return when {
            root is java.net.ConnectException ->
                "Не удалось подключиться к серверу. Проверьте адрес, порт и не блокирует ли VPN соединение"
            root is javax.net.ssl.SSLException ->
                "Ошибка SSL-сертификата. Включите «Самоподписанный HTTPS» в настройках KaraDAV или проверьте дату/VPN"
            root is java.net.UnknownHostException ->
                "Сервер не найден. Проверьте сеть, DNS/VPN или адрес сервера"
            root is java.net.SocketTimeoutException ->
                "Время ожидания сервера истекло"
            root is java.io.EOFException ||
                root is java.net.ProtocolException ||
                root.message?.contains("unexpected end of stream", ignoreCase = true) == true ->
                "Соединение с сервером разорвано (unexpected end of stream). Если на телефоне включён VPN — отключите его или разрешите локальную сеть."
            root is retrofit2.HttpException -> when (root.code()) {
                401 -> "Ошибка авторизации (401). Войдите в аккаунт заново"
                403 -> "Доступ запрещён (403)"
                404 -> "Папка или ресурс не найдены (404)"
                else -> "Ошибка сервера HTTP ${root.code()}"
            }
            else -> e.localizedMessage?.takeIf { it.isNotBlank() }
                ?: root.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "Ошибка синхронизации"
        }
    }

    fun isTransientNetworkError(e: Throwable): Boolean {
        val root = unwrapCause(e)
        return root is java.net.UnknownHostException ||
            root is java.net.SocketTimeoutException ||
            root is java.net.ConnectException ||
            root is java.io.EOFException ||
            root is java.net.ProtocolException ||
            (root is retrofit2.HttpException && root.code() in listOf(408, 429, 500, 502, 503, 504)) ||
            root.message?.contains("unexpected end of stream", ignoreCase = true) == true ||
            root.message?.contains("unable to resolve host", ignoreCase = true) == true
    }

    private fun unwrapCause(e: Throwable): Throwable {
        var cur: Throwable = e
        var depth = 0
        while (depth < 12) {
            if (cur is java.net.ConnectException ||
                cur is javax.net.ssl.SSLException ||
                cur is java.net.UnknownHostException ||
                cur is java.net.SocketTimeoutException ||
                cur is java.io.EOFException ||
                cur is java.net.ProtocolException ||
                cur is retrofit2.HttpException
            ) {
                return cur
            }
            val next = cur.cause ?: break
            if (next === cur) break
            cur = next
            depth++
        }
        return cur
    }
}
