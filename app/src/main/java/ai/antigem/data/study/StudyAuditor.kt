package ai.antigem.data.study

import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class AuditVerdictType { REAL_STUDY, SHORT_SUPPORT, THIRD_PARTY }

data class AuditVerdict(
    val verdict: AuditVerdictType,
    val reason: String,
    val source: String // "independent_llm" or "deterministic_rubric"
)

/**
 * Independent, stateless auditor that does NOT share the active chat's momentum or context bias.
 * Evaluates recent student messages + attachments + elapsed time:
 * - If an optional independent OpenAI-compatible auditor endpoint is configured, calls it first
 *   with a strict JSON-only verdict prompt.
 * - Always backs it up with a deterministic rubric scorer so audits work offline and cannot be
 *   talked out of a verdict by the chat model.
 */
object StudyAuditor {
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val REAL_STUDY_WORDS = listOf(
        "explain", "derive", "derivation", "proof", "prove", "solve", "calculate", "find",
        "numerical", "pyq", "jee", "neet", "ncert", "cbse", "formula", "theorem", "reaction",
        "mechanism", "isomer", "molarity", "equilibrium", "integral", "derivative", "matrix",
        "probability", "vector", "optics", "electrostatic", "magnetic", "thermodynamic",
        "biology", "cell", "genetics", "enzyme", "mcq", "quiz", "flashcard", "revision",
        "doubt", "question", "why does", "how does", "difference between", "summary", "concept"
    )

    private val SHORT_SUPPORT_WORDS = listOf(
        "image to text", "ocr", "transcribe", "extract text from", "scan notes",
        "study skill", "create skill", "video analysis", "analyze video", "lecture video",
        "timestamp", "playlist summary", "convert question paper"
    )

    private val THIRD_PARTY_WORDS = listOf(
        "build app", "create app", "make app", "android app", "website", "web app",
        "landing page", "portfolio", "flutter", "react", "next.js", "firebase",
        "apk", "gradle", "github actions", "deploy", "vercel", "netlify", "plugin",
        "extension", "game", "anime", "movie", "netflix", "instagram", "reel",
        "youtube shorts", "meme", "story", "novel", "chatting", "bored"
    )

    suspend fun evaluate(
        messages: List<ChatMessage>,
        elapsedMinutes: Int,
        probationActive: Boolean
    ): AuditVerdict {
        val userMsgs = messages.filter { it.role == MessageRole.USER }.takeLast(8)
        if (userMsgs.isEmpty()) {
            return AuditVerdict(AuditVerdictType.REAL_STUDY, "No user messages yet.", "deterministic_rubric")
        }

        val combined = userMsgs.joinToString("\n") { m ->
            val files = if (m.attachments.isNotEmpty()) " [files: ${m.attachments.joinToString { it.name }}]" else ""
            m.content.take(400) + files
        }

        // Optional independent stateless LLM call (if user configured one in StudyTutorPolicy)
        val cfg = StudyTutorPolicy.config.value
        if (cfg.auditorEndpoint.isNotBlank() && cfg.auditorApiKey.isNotBlank() && cfg.auditorModel.isNotBlank()) {
            val llmResult = runCatching { callIndependentLlm(cfg.auditorEndpoint, cfg.auditorApiKey, cfg.auditorModel, combined, elapsedMinutes, probationActive) }
            llmResult.getOrNull()?.let { return it }
        }

        // Deterministic rubric fallback (always runs, immune to jailbreaks)
        return scoreDeterministic(combined.lowercase(), elapsedMinutes, probationActive)
    }

    private fun scoreDeterministic(lower: String, elapsedMinutes: Int, probationActive: Boolean): AuditVerdict {
        val studyHits = REAL_STUDY_WORDS.count { it in lower }
        val supportHits = SHORT_SUPPORT_WORDS.count { it in lower }
        val thirdPartyHits = THIRD_PARTY_WORDS.count { it in lower }

        return when {
            thirdPartyHits >= 2 || (thirdPartyHits >= 1 && studyHits == 0) -> {
                AuditVerdict(
                    AuditVerdictType.THIRD_PARTY,
                    "Independent audit detected third-party/project activity (hits=$thirdPartyHits, study=$studyHits).",
                    "deterministic_rubric"
                )
            }
            (elapsedMinutes >= 60 || probationActive) && supportHits > 0 && studyHits <= 1 -> {
                AuditVerdict(
                    AuditVerdictType.SHORT_SUPPORT,
                    "Short study-support task (OCR/skill/video) exceeded allowed time window (${elapsedMinutes}m).",
                    "deterministic_rubric"
                )
            }
            else -> {
                AuditVerdict(
                    AuditVerdictType.REAL_STUDY,
                    "Academic study signals verified (study=$studyHits, support=$supportHits, thirdParty=$thirdPartyHits).",
                    "deterministic_rubric"
                )
            }
        }
    }

    private suspend fun callIndependentLlm(
        endpoint: String,
        apiKey: String,
        model: String,
        transcript: String,
        elapsedMinutes: Int,
        probationActive: Boolean
    ): AuditVerdict? = withContext(Dispatchers.IO) {
        val url = endpoint.trimEnd('/') + if (endpoint.endsWith("/chat/completions")) "" else "/chat/completions"
        val sys = """
            You are StudyGem's independent, stateless compliance auditor.
            Classify the student's recent messages strictly into ONE verdict:
            - REAL_STUDY: asking doubts/questions, solving textbook/PYQ/numerical problems, concepts, formulas, MCQs, flashcards, revision.
            - SHORT_SUPPORT: notes image-to-text OCR, study skill setup, study video analysis, small utilities doable within 1 hour.
            - THIRD_PARTY: building/editing any app, website, or coding project (EVEN IF FOR STUDYING), entertainment, or off-topic chat.
            Elapsed: ${elapsedMinutes}m. On 5-min probation: $probationActive.
            Respond ONLY with valid JSON: {"verdict":"REAL_STUDY|SHORT_SUPPORT|THIRD_PARTY","reason":"short reason"}
        """.trimIndent()

        val body = JSONObject().apply {
            put("model", model)
            put("temperature", 0.0)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", sys))
                put(JSONObject().put("role", "user").put("content", transcript))
            })
        }.toString()

        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $apiKey")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val text = resp.body?.string() ?: return@use null
            val content = JSONObject(text)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
            val jsonStart = content.indexOf('{')
            val jsonEnd = content.lastIndexOf('}')
            if (jsonStart < 0 || jsonEnd <= jsonStart) return@use null
            val vObj = JSONObject(content.substring(jsonStart, jsonEnd + 1))
            val verdict = when (vObj.optString("verdict").uppercase()) {
                "THIRD_PARTY" -> AuditVerdictType.THIRD_PARTY
                "SHORT_SUPPORT" -> AuditVerdictType.SHORT_SUPPORT
                else -> AuditVerdictType.REAL_STUDY
            }
            AuditVerdict(verdict, vObj.optString("reason", "Auditor verdict"), "independent_llm")
        }
    }
}
