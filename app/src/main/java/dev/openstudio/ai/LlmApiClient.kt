package dev.openstudio.ai

import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class LlmApiClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    fun stream(
        baseUrl: String,
        apiKey: String,
        model: String,
        system: String,
        history: List<Pair<String, String>>,
        onDelta: (String) -> Unit,
    ): String? {
        if (baseUrl.isBlank() || apiKey.isBlank()) return null
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", system))
        history.takeLast(8).forEach { (role, text) ->
            messages.put(JSONObject().put("role", role).put("content", text))
        }
        val payload = JSONObject()
            .put("model", model.ifBlank { "deepseek-chat" })
            .put("temperature", 0.3)
            .put("stream", true)
            .put("messages", messages)
        val url = baseUrl.trimEnd('/') + "/chat/completions"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody(JSON))
            .build()
        return try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val type = response.header("Content-Type").orEmpty()
                val body = response.body ?: return null
                if (!type.contains("event-stream")) {
                    val text = extractContent(body.string()) ?: return null
                    onDelta(text)
                    return text
                }
                val full = StringBuilder()
                body.source().use { source ->
                    while (!source.exhausted()) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data == "[DONE]") break
                        val piece = runCatching {
                            val json = JSONObject(data)
                            json.optJSONArray("choices")
                                ?.optJSONObject(0)
                                ?.optJSONObject("delta")
                                ?.optString("content")
                                .orEmpty()
                        }.getOrDefault("")
                        if (piece.isNotEmpty()) {
                            full.append(piece)
                            onDelta(piece)
                        }
                    }
                }
                full.toString().ifBlank { null }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractContent(raw: String): String? {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        return json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
