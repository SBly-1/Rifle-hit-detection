package journal.training

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

private const val OAUTH_URL = "https://ngw.devices.sberbank.ru:9443/api/v2/oauth"
private const val CHAT_URL = "https://api.giga.chat/v1/chat/completions"

internal class GigaChatHttpError(val status: Int) : Exception()

internal class GigaChatClient(
    private val post: (url: String, headers: Map<String, String>, body: String) -> JSONObject = ::postGigaChat,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private data class Token(val value: String, val expiresAt: Long)

    private var token: Token? = null

    fun clearToken() {
        token = null
    }

    fun answer(credentials: GigaChatCredentials, language: String, question: AssistantQuestion, facts: String): String {
        val system = """
            You summarize a personal activity journal. Reply in ${if (language == "ru") "Russian" else "English"}.
            Answer only the given question, in at most three short plain-text sentences, using only the supplied facts.
            Do not guess missing times, causes, or trends. Do not give coaching, equipment, or technique advice.
            Do not invent references or links. When timestamps match and there is no recorded time, do not claim an order.
        """.trimIndent()
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", "${question.prompt}\nJournal facts:\n$facts"))
        val body = JSONObject().put("model", "GigaChat").put("messages", messages)
            .put("temperature", 0.1).put("max_tokens", 240).toString()
        val access = accessToken(credentials)
        val response = try {
            completion(access, body)
        } catch (error: GigaChatHttpError) {
            if (error.status != HttpURLConnection.HTTP_UNAUTHORIZED) throw error
            clearToken()
            completion(accessToken(credentials), body)
        }
        val answer = response.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
        require(answer.isNotEmpty())
        return answer
    }

    private fun accessToken(credentials: GigaChatCredentials): String {
        token?.takeIf { it.expiresAt > now() + 30_000 }?.let { return it.value }
        val response = post(
            OAUTH_URL,
            mapOf(
                "Authorization" to "Basic ${credentials.authorizationKey}",
                "RqUID" to UUID.randomUUID().toString(),
                "Content-Type" to "application/x-www-form-urlencoded",
            ),
            "scope=${credentials.scope.apiValue}",
        )
        val access = response.getString("access_token")
        val expires = response.getLong("expires_at")
        token = Token(access, if (expires < 100_000_000_000L) expires * 1000 else expires)
        return access
    }

    private fun completion(access: String, body: String): JSONObject = post(
        CHAT_URL,
        mapOf("Authorization" to "Bearer $access", "Content-Type" to "application/json"),
        body,
    )
}

private fun postGigaChat(url: String, headers: Map<String, String>, body: String): JSONObject {
    val connection = URL(url).openConnection() as HttpURLConnection
    return try {
        connection.requestMethod = "POST"
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 12_000
        connection.readTimeout = 30_000
        connection.doOutput = true
        connection.setRequestProperty("Accept", "application/json")
        headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        val bytes = body.encodeToByteArray()
        connection.setFixedLengthStreamingMode(bytes.size)
        connection.outputStream.use { it.write(bytes) }
        val code = connection.responseCode
        if (code !in 200..299) throw GigaChatHttpError(code)
        JSONObject(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
    } finally {
        connection.disconnect()
    }
}
