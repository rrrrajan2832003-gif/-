package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Built-in Free AI Assistant (Ask AI) Gemini Engine:
 * - Automatically trims whitespace from the saved Gemini API key ("gemini_api_key").
 * - Uses primary endpoint gemini-3.5-flash-lite with automatic fallback to gemini-2.5-flash-lite
 *   when primary returns HTTP 404 or "no longer available".
 * - Enforces 15-second timeouts on Dispatchers.IO and safe markdown-stripped JSON extraction.
 */
object AiAssistantHelper {

    const val PREF_GEMINI_API_KEY = "gemini_api_key"
    const val GEMINI_PRIMARY_ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent"
    const val GEMINI_FALLBACK_ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite:generateContent"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    fun sanitizeApiKey(rawKey: String?): String {
        return rawKey?.trim()?.replace(Regex("\\s+"), "") ?: ""
    }

    fun getSavedApiKey(context: Context): String {
        val prefs = context.getSharedPreferences("smart_dot_prefs", Context.MODE_PRIVATE)
        return sanitizeApiKey(prefs.getString(PREF_GEMINI_API_KEY, ""))
    }

    fun formatHttpError(statusCode: Int, responseBody: String): String {
        val parsedMsg = runCatching {
            JSONObject(responseBody).optJSONObject("error")?.optString("message")?.trim()
        }.getOrNull()?.takeIf { it.isNotEmpty() }
        return if (parsedMsg != null) {
            "HTTP $statusCode: $parsedMsg"
        } else {
            "HTTP $statusCode"
        }
    }

    fun shouldRetryWithFallback(statusCode: Int, responseBody: String): Boolean {
        if (statusCode == 404) return true
        val lower = responseBody.lowercase(Locale.ROOT)
        return lower.contains("no longer available") ||
            lower.contains("not found for api version") ||
            lower.contains("model is not supported")
    }

    fun extractJsonObjectSlice(rawResponse: String): String? {
        var cleaned = rawResponse.trim()
        if (cleaned.isEmpty()) return null

        val fenceRegex = Regex("```(?:json|JSON)?\\s*([\\s\\S]*?)```")
        fenceRegex.find(cleaned)?.let { match ->
            cleaned = match.groupValues.getOrElse(1) { cleaned }.trim()
        }

        val startIdx = cleaned.indexOf('{')
        val endIdx = cleaned.lastIndexOf('}')
        if (startIdx < 0 || endIdx <= startIdx) return null
        return cleaned.substring(startIdx, endIdx + 1)
    }

    fun collectVisibleScreenText(): String {
        val nodes = SmartDotAccessibilityService.instance?.extractVisibleScreenTextNodes().orEmpty()
        return nodes
            .map { it.text.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString("\n")
    }

    fun buildScreenSummaryPrompt(screenText: String): String {
        val trimmed = screenText.take(6000)
        return "Summarize the key points and actionable information from this phone screen clearly and concisely:\n\n$trimmed"
    }

    fun buildGeminiRequestBody(prompt: String): String {
        val part = JSONObject().put("text", prompt)
        val partsArray = JSONArray().put(part)
        val contentObj = JSONObject().put("parts", partsArray)
        val contentsArray = JSONArray().put(contentObj)
        return JSONObject().put("contents", contentsArray).toString()
    }

    fun parseGeminiResponseText(responseJson: String): String? {
        return runCatching {
            val root = JSONObject(responseJson)
            val candidates = root.optJSONArray("candidates") ?: return@runCatching null
            if (candidates.length() == 0) return@runCatching null
            val content = candidates.getJSONObject(0).optJSONObject("content") ?: return@runCatching null
            val parts = content.optJSONArray("parts") ?: return@runCatching null
            val builder = StringBuilder()
            for (i in 0 until parts.length()) {
                val partText = parts.getJSONObject(i).optString("text", "")
                if (partText.isNotEmpty()) {
                    if (builder.isNotEmpty()) builder.append("\n")
                    builder.append(partText)
                }
            }
            builder.toString().trim().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun executeSingleEndpoint(baseUrl: String, cleanKey: String, bodyJson: String): Pair<Int, String> {
        val url = "$baseUrl?key=$cleanKey"
        val requestBody = bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url(url)
            .post(requestBody)
            .build()
        client.newCall(request).execute().use { response ->
            return response.code to response.body?.string().orEmpty()
        }
    }

    suspend fun queryGemini(
        apiKey: String,
        prompt: String,
        endpointOverride: String? = null,
        fallbackEndpointOverride: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = sanitizeApiKey(apiKey)
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key is empty"))
        }
        return@withContext runCatching {
            val primaryBase = endpointOverride ?: GEMINI_PRIMARY_ENDPOINT
            val fallbackBase = fallbackEndpointOverride
                ?: if (endpointOverride == null) GEMINI_FALLBACK_ENDPOINT else null
            val bodyJson = buildGeminiRequestBody(prompt)

            val (primaryCode, primaryBody) = executeSingleEndpoint(primaryBase, cleanKey, bodyJson)
            if (primaryCode in 200..299) {
                return@runCatching parseGeminiResponseText(primaryBody)
                    ?: throw IllegalStateException("Empty AI response (HTTP $primaryCode)")
            }

            if (fallbackBase != null &&
                fallbackBase != primaryBase &&
                shouldRetryWithFallback(primaryCode, primaryBody)
            ) {
                val (fallbackCode, fallbackBody) = executeSingleEndpoint(fallbackBase, cleanKey, bodyJson)
                if (fallbackCode in 200..299) {
                    return@runCatching parseGeminiResponseText(fallbackBody)
                        ?: throw IllegalStateException("Empty AI response (HTTP $fallbackCode)")
                }
                throw IllegalStateException(formatHttpError(fallbackCode, fallbackBody))
            }

            throw IllegalStateException(formatHttpError(primaryCode, primaryBody))
        }
    }

    fun buildExternalAiFallbackIntents(context: Context): List<Intent> {
        val pm = context.packageManager
        val candidates = ArrayList<Intent>()

        pm.getLaunchIntentForPackage("com.google.android.apps.bard")?.let { intent ->
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            candidates.add(intent)
        }
        pm.getLaunchIntentForPackage("com.openai.chatgpt")?.let { intent ->
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            candidates.add(intent)
        }
        candidates.add(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com/")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
        candidates.add(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://chatgpt.com/")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
        return candidates
    }

    fun launchExternalAiFallback(context: Context): Boolean {
        for (intent in buildExternalAiFallbackIntents(context)) {
            val launched = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (launched) return true
        }
        return false
    }
}
