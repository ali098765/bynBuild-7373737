package com.motarjama.cinema.browser

import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class TranslationResult(
    val cues: List<SubtitleCue>,
    val modelUsed: String
)

class GeminiSubtitleTranslator(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
) {

    /**
     * Primary Gemini 4 model with verified fast fallbacks.
     * Note: temperature is omitted for gemini-4-* models per Gemini 4 API rules.
     */
    private val modelChain = listOf(
        "gemini-4-neon",
        "gemini-3.5-flash-lite",
        "gemini-3.6-flash"
    )

    private val systemStyleInstruction = """
        You are an expert Netflix-style movie subtitle translator.
        Translate ALL spoken dialogue into natural, clear, simplified Modern Standard Arabic (الفصحى المبسّطة، أسلوب Netflix).
        STRICT RULES:
        - NEVER use Egyptian, Gulf, Levantine, Iraqi, or any regional slang/dialect.
        - Keep each subtitle concise (max 2 short lines, natural reading speed).
        - Preserve exact meaning, emotion, names, and timing.
        - Return ONLY a valid JSON array with no markdown, no extra prose:
          [{"start": 0.5, "end": 3.2, "text": "النص العربي"}]
    """.trimIndent()

    fun translateCuesBatch(apiKey: String, cues: List<SubtitleCue>): TranslationResult {
        if (cues.isEmpty()) return TranslationResult(emptyList(), modelChain.first())
        val numbered = JSONArray()
        cues.forEachIndexed { idx, cue ->
            numbered.put(
                JSONObject()
                    .put("id", idx)
                    .put("text", cue.text)
            )
        }
        val prompt = """
            Translate each item's "text" to simplified Modern Standard Arabic (الفصحى المبسّطة، أسلوب Netflix).
            Return ONLY a JSON array of objects with the exact same "id" and translated "text":
            [{"id": 0, "text": "..."}]
            Input:
            $numbered
        """.trimIndent()

        val parts = JSONArray().put(JSONObject().put("text", prompt))
        val (rawText, modelUsed) = executeWithFallback(apiKey, parts, useSimpleStyle = true)

        val stripped = rawText.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val sIdx = stripped.indexOf('[')
        val eIdx = stripped.lastIndexOf(']')
        if (sIdx < 0 || eIdx <= sIdx) {
            throw IOException("لم يُرجِع النموذج صيغة ترجمة صالحة")
        }
        val arr = JSONArray(stripped.substring(sIdx, eIdx + 1))
        val translatedMap = mutableMapOf<Int, String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optInt("id", -1)
            val text = obj.optString("text", "").trim()
            if (id in cues.indices && text.isNotEmpty()) {
                translatedMap[id] = text
            }
        }
        val mapped = cues.mapIndexed { idx, original ->
            val translated = translatedMap[idx] ?: original.text
            original.copy(text = translated)
        }
        return TranslationResult(mapped, modelUsed)
    }

    fun translateAudioChunk(
        apiKey: String,
        audioBytes: ByteArray,
        mimeType: String,
        chunkStartMs: Long,
        chunkDurationMs: Long
    ): TranslationResult {
        val durationSec = (chunkDurationMs / 1000.0).coerceAtLeast(1.0)
        val b64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
        val prompt = """
            Listen carefully to this ${"%.1f".format(durationSec)}-second audio clip from a movie/video.
            Transcribe and translate ALL spoken dialogue into natural simplified Modern Standard Arabic (الفصحى المبسّطة، أسلوب Netflix).
            If there is no speech (only music/silence), return [].
            Timestamps "start" and "end" must be in seconds RELATIVE to the start of THIS clip (between 0.0 and ${"%.1f".format(durationSec)}).
            Return ONLY a JSON array:
            [{"start": 0.4, "end": 2.9, "text": "النص العربي"}]
        """.trimIndent()

        val parts = JSONArray()
            .put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", mimeType)
                        .put("data", b64)
                )
            )
            .put(JSONObject().put("text", prompt))

        val (rawText, modelUsed) = executeWithFallback(apiKey, parts, useSimpleStyle = false)
        val cues = SubtitleParser.parseGeminiTimedJson(rawText, offsetMs = chunkStartMs)
        return TranslationResult(cues, modelUsed)
    }

    private fun executeWithFallback(
        apiKey: String,
        userParts: JSONArray,
        useSimpleStyle: Boolean
    ): Pair<String, String> {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            throw IOException("أضف مفتاح Gemini API من الصفحة الرئيسية أولاً")
        }

        var lastError = ""
        for (model in modelChain) {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$cleanKey"
            val bodyJson = JSONObject().apply {
                put(
                    "system_instruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(
                            JSONObject().put(
                                "text",
                                if (useSimpleStyle) {
                                    "You are a Netflix-style subtitle translator. Output ONLY simplified Modern Standard Arabic (الفصحى المبسّطة). Strictly forbid Egyptian or regional dialects. Return ONLY valid JSON."
                                } else {
                                    systemStyleInstruction
                                }
                            )
                        )
                    )
                )
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", userParts)
                    )
                )
                val genConfig = JSONObject().apply {
                    put("responseMimeType", "application/json")
                    if (!model.startsWith("gemini-4")) {
                        put("temperature", 0.2)
                    }
                }
                put("generationConfig", genConfig)
            }

            val req = Request.Builder()
                .url(url)
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            try {
                client.newCall(req).execute().use { resp ->
                    val respBody = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val root = JSONObject(respBody)
                        val text = root.optJSONArray("candidates")
                            ?.optJSONObject(0)
                            ?.optJSONObject("content")
                            ?.optJSONArray("parts")
                            ?.optJSONObject(0)
                            ?.optString("text")
                            .orEmpty()
                        if (text.isNotBlank()) {
                            return text to model
                        }
                        // Empty candidates (e.g., silent chunk)
                        return "[]" to model
                    } else {
                        val msg = runCatching {
                            JSONObject(respBody).optJSONObject("error")?.optString("message").orEmpty()
                        }.getOrDefault(respBody.take(180))
                        lastError = "HTTP ${resp.code} ($model): $msg"
                        // Fallback on model not found, bad request, rate limit, or forbidden
                        if (resp.code in setOf(400, 403, 404, 429, 500, 503)) {
                            continue
                        } else {
                            throw IOException(lastError)
                        }
                    }
                }
            } catch (e: IOException) {
                lastError = e.message ?: "خطأ اتصال بالخادم"
                if (lastError.startsWith("HTTP ") &&
                    listOf("400", "403", "404", "429", "500", "503").any { lastError.contains("HTTP $it") }
                ) {
                    continue
                }
                continue
            }
        }
        throw IOException(lastError.ifBlank { "تعذّرت الترجمة، تحقق من مفتاح Gemini API والإنترنت" })
    }
}
