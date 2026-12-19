package com.aviatorpredictor

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONArray

class SupportAiResponder {

    companion object {
        private const val TAG = "SupportAiResponder"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L

        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded",
        )

        private val LANGUAGE_NAMES = mapOf(
            "en" to "English",
            "tn" to "Setswana",
            "af" to "Afrikaans",
            "zu" to "isiZulu",
            "xh" to "isiXhosa",
            "sw" to "Kiswahili",
            "fr" to "French",
            "es" to "Spanish",
            "pt" to "Portuguese",
            "de" to "German",
            "it" to "Italian",
            "nl" to "Dutch",
            "hi" to "Hindi",
            "ar" to "Arabic",
            "zh" to "Chinese",
            "ja" to "Japanese",
            "ko" to "Korean",
            "ru" to "Russian",
            "tr" to "Turkish",
            "yo" to "Yoruba",
            "ha" to "Hausa"
        )

        private val SUPPORT_SYSTEM_INSTRUCTION: Content = content {
            text(
                """
                You are the concise, helpful in-app AI Support Assistant for ABK Aviator Predictor (Engine RNGV12).
                Keep replies clear, friendly, practical, and short (under 110 words unless the user asks for step-by-step detail).

                Privacy & contact rule (CRITICAL):
                - NEVER print or disclose raw phone numbers, Telegram handles/URLs, email addresses, or Master ID unlock codes in your reply.
                - If the user asks for direct human support, tell them to tap the WhatsApp, Telegram, or Email icons at the top of the Support panel.

                Accurate app knowledge:
                - Engines (switchable in Settings):
                  1) ABKRNGV1 (Auto Engine): offsets [+2, +4, +5, +7, +9, +10] minutes (1 to 6 signals) with FNV-1a 32-bit seed (HH:MM:SS|MULTIPLIER|RNGV12) and LCG for target multipliers.
                  2) ABKRNGV2 (Manual Engine — High Spike Reset Method): requires 6.00x or higher pink crash multiplier; uses intervals [2, 3, 5, 7, 9, 10] minutes where signals 1–6 are at offsets +2, +3, +5, +7, +9, +10m from the pink crash time. Outputs six 60-second time windows (SIGNAL 01–06, start - end) with seeded possible result; displays auto-calculated half of the result in the radar tag; displays both previous times range in PREVIOUS; always uses raw seconds :00.
                  • Time & seconds rule: ABKRNGV1 adds one unbiased random second (00–59) per signal. ABKRNGV2 always uses raw seconds :00 for both start and end time windows. They calculate time windows/numbers only and never predict or guarantee Aviator results.
                - ABKRNGV1 Target Paths:
                  • Purple Path: input 5.00x to <10.00x -> targets 2.00x–9.00x.
                  • Boost A: near 10x, 14x, 16x (dist < 0.4) at +5/+7/+9/+10m -> targets 30x–70x.
                  • Boost B: near 11x, 17x, 23x (dist < 0.4) at +7/+9/+10m -> targets 78x–151x.
                  • Standard Path: other inputs -> targets 10x–20x.
                - GET PREDICTION: standalone quick scan (2.00x–9.00x, 1.9s animation) that does not overwrite the scheduled queue.
                - Alerts & Tools: T-10s pre-signal warning, Signal % Strength indicator (5%–99%, never a guarantee), Recovery hold (~4x, .xx, mirror decimals), Blue Train (:01/:03/:06/:08), Purple Pink Jackpot (:00/:02/:04/:05/:07/:09), Huge JP (+1h..+12h), Android Keystore HMAC-SHA-256 & SHA-256 fingerprint, Portrait PiP, Screen locks, 20 fonts, 10 themes, 21 languages, Field Guide PDF & JSON backup/export.
                - Responsible note: This is a probability pattern & timing reference (~80% heuristic reference), never a 100% guarantee; advise responsible play.
                - Respond in the language requested by the user message/context unless the user writes clearly in another language.
                """.trimIndent()
            )
        }
    }

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
                maxOutputTokens = 1024
            },
            systemInstruction = SUPPORT_SYSTEM_INSTRUCTION
        )

    private val primaryModel by lazy {
        // gemini-4-hydrogen defaults to HIGH and rejects MINIMAL with HTTP 400; LOW keeps latency low safely.
        createModel(modelName = "gemini-4-hydrogen", level = ThinkingLevel.LOW)
    }

    private val fallbackModel by lazy {
        createModel(modelName = "gemini-3.5-flash-lite", level = ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    private fun parseHistory(historyJson: String): List<Content> {
        val out = mutableListOf<Content>()
        if (historyJson.isBlank()) return out
        try {
            val arr = JSONArray(historyJson)
            val start = (arr.length() - 12).coerceAtLeast(0)
            for (i in start until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val rawRole = obj.optString("role", "user").lowercase()
                val role = if (rawRole == "model") "model" else "user"
                val txt = obj.optString("text", "").trim()
                if (txt.isNotEmpty()) {
                    out.add(content(role) { text(txt) })
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Ignoring malformed support history JSON", e)
        }
        return out
    }

    suspend fun streamReply(
        historyJson: String,
        userMessage: String,
        appLang: String,
        onResetAttempt: () -> Unit,
        onChunk: (String) -> Unit,
        onComplete: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        val cleanMsg = userMessage.trim()
        if (cleanMsg.isEmpty()) {
            onError("Please enter a message.")
            return
        }
        val history = parseHistory(historyJson)
        val langCode = appLang.trim().lowercase()
        val langName = LANGUAGE_NAMES[langCode] ?: "English"
        val prompt = "[App language: $langName ($langCode). Reply concisely in $langName.]\n$cleanMsg"

        try {
            var attemptIndex = 0
            val fullText = runWithFallback { model ->
                if (attemptIndex > 0) {
                    onResetAttempt()
                }
                attemptIndex++
                val chat = model.startChat(history = history)
                val accumulated = StringBuilder()
                chat.sendMessageStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        accumulated.append(delta)
                        onChunk(delta)
                    }
                }
                accumulated.toString()
            }
            if (fullText.isNotBlank()) {
                onComplete(fullText)
            } else {
                onError("AI support returned an empty response. Please try again.")
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "AI support generation timed out after fallback attempt", e)
            onError("AI response timed out. Please check your connection and try again.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "AI support generation failed", e)
            val detail = e.localizedMessage?.takeIf { it.isNotBlank() }
                ?: "AI support request failed."
            onError(detail)
        }
    }
}
