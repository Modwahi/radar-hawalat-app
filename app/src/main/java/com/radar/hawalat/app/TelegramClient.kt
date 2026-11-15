package com.radar.hawalat.app

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** عميل بسيط لـ Telegram Bot API عبر HttpURLConnection (بلا مكتبات). */
object TelegramClient {

    data class Response(
        val ok: Boolean,
        val httpCode: Int,
        val description: String,
        val retryAfterSec: Int = 0,
        /** message_id من result إن وُجد (sendMessage). */
        val messageId: Long = 0,
        /** كائن result كاملاً (getMe / getChat / getChatMember). */
        val result: JSONObject? = null,
    ) {
        val isNetworkError get() = httpCode == -1

        /** خطأ خاص بنص هذه الرسالة بالذات — إعادة المحاولة بنفس النص لن تنجح. */
        val isMessageError: Boolean
            get() = httpCode == 400 && MESSAGE_ERRORS.any { description.contains(it, ignoreCase = true) }
    }

    private val MESSAGE_ERRORS = listOf("can't parse entities", "message is too long", "text must be non-empty", "message text is empty")

    fun sendMessage(token: String, chatId: String, text: String, html: Boolean, silent: Boolean = false): Response =
        call(token, "sendMessage", buildMap {
            put("chat_id", chatId)
            put("text", text)
            put("disable_web_page_preview", "true")
            if (html) put("parse_mode", "HTML")
            if (silent) put("disable_notification", "true")
        })

    fun editMessageText(token: String, chatId: String, messageId: Long, text: String): Response =
        call(token, "editMessageText", mapOf("chat_id" to chatId, "message_id" to messageId.toString(), "text" to text))

    fun pinChatMessage(token: String, chatId: String, messageId: Long): Response =
        call(token, "pinChatMessage", mapOf("chat_id" to chatId, "message_id" to messageId.toString(), "disable_notification" to "true"))

    fun getMe(token: String): Response = call(token, "getMe", emptyMap())

    fun getChat(token: String, chatId: String): Response = call(token, "getChat", mapOf("chat_id" to chatId))

    fun getChatMember(token: String, chatId: String, userId: Long): Response =
        call(token, "getChatMember", mapOf("chat_id" to chatId, "user_id" to userId.toString()))

    private fun call(token: String, method: String, params: Map<String, String>, timeoutMs: Int = 20_000): Response {
        val form = params.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("https://api.telegram.org/bot$token/$method").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            }
            conn.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            parse(code, body)
        } catch (e: IOException) {
            Response(false, -1, "لا يوجد اتصال: ${e.javaClass.simpleName}")
        } catch (e: IllegalArgumentException) {
            Response(false, 0, "توكن غير صالح")
        } finally {
            conn?.disconnect()
        }
    }

    private fun parse(code: Int, body: String): Response = try {
        val o = JSONObject(body)
        Response(
            ok = o.optBoolean("ok", false),
            httpCode = code,
            description = o.optString("description", ""),
            retryAfterSec = o.optJSONObject("parameters")?.optInt("retry_after", 0) ?: 0,
            messageId = o.optJSONObject("result")?.optLong("message_id", 0) ?: 0,
            result = o.optJSONObject("result"),
        )
    } catch (e: Exception) {
        Response(false, code, "HTTP $code")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
