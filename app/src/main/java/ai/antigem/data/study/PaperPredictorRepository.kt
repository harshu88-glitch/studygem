package ai.antigem.data.study

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

data class UploadedStudySource(
    val id: String = UUID.randomUUID().toString().replace("-", "").take(8),
    val name: String,
    val path: String,
    val kind: String // "pyq" or "note"
)

data class TopicWeightageRow(
    val subject: String,
    val topic: String,
    val confidence: String, // "High", "Medium", "Low"
    val predictedMarks: Int,
    val reason: String
)

data class PredictedPaper(
    val title: String,
    val exam: String,
    val totalMarks: Int,
    val durationMinutes: Int,
    val instructions: List<String>,
    val weightage: List<TopicWeightageRow>,
    val questions: List<MockQuestion>,
    val createdAt: Long = System.currentTimeMillis()
)

data class AutoPredictionOutcome(
    val paper: PredictedPaper,
    val questionPaperPdf: ExportedPdf,
    val answerKeyPdf: ExportedPdf,
    val usedAiApi: Boolean
)

/**
 * Automated Paper Prediction repository:
 * (1) Upload PYQs / previous papers
 * (2) Upload study notes
 * (3) Optional student clues / hints
 * Tapping "Predict & Export PDFs" runs AUTOMATICALLY with zero copy-paste:
 * - Calls configured OpenAI-compatible API directly in the background if present.
 * - Otherwise generates a real weighted JEE/NEET/Boards paper from your MCQ bank,
 *   built-in JEE/NEET bank, hints, and mistake history.
 * - Immediately exports BOTH Question Paper PDF and Answer Key PDF to Downloads/StudyGem_Archive/.
 */
object PaperPredictorRepository {
    private const val PREFS = "paper_predictor_prefs"
    private const val KEY_SOURCES = "sources_json"
    private const val KEY_HINT = "student_hint"
    private const val KEY_EXAM = "target_exam"
    private const val KEY_LAST_PAPER = "last_paper_json"

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private var sp: SharedPreferences? = null

    private val _sources = MutableStateFlow<List<UploadedStudySource>>(emptyList())
    val sources: StateFlow<List<UploadedStudySource>> = _sources.asStateFlow()

    private val _studentHint = MutableStateFlow("")
    val studentHint: StateFlow<String> = _studentHint.asStateFlow()

    private val _targetExam = MutableStateFlow("JEE")
    val targetExam: StateFlow<String> = _targetExam.asStateFlow()

    private val _lastPaper = MutableStateFlow<PredictedPaper?>(null)
    val lastPaper: StateFlow<PredictedPaper?> = _lastPaper.asStateFlow()

    fun init(context: Context) {
        if (sp != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _studentHint.value = p.getString(KEY_HINT, "").orEmpty()
        _targetExam.value = p.getString(KEY_EXAM, "JEE").orEmpty().ifBlank { "JEE" }
        runCatching {
            val arr = JSONArray(p.getString(KEY_SOURCES, "[]") ?: "[]")
            _sources.value = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                UploadedStudySource(o.optString("id"), o.optString("name"), o.optString("path"), o.optString("kind", "pyq"))
            }
        }
        p.getString(KEY_LAST_PAPER, null)?.let { raw ->
            runCatching { _lastPaper.value = parsePaper(JSONObject(raw)) }
        }
        sp = p
    }

    fun addSource(name: String, path: String, kind: String) {
        saveSources(_sources.value + UploadedStudySource(name = name, path = path, kind = kind))
    }

    fun removeSource(id: String) = saveSources(_sources.value.filterNot { it.id == id })

    fun setHint(hint: String) {
        _studentHint.value = hint
        sp?.edit()?.putString(KEY_HINT, hint)?.apply()
    }

    fun setTargetExam(exam: String) {
        _targetExam.value = exam
        sp?.edit()?.putString(KEY_EXAM, exam)?.apply()
    }

    fun computeWeightageTable(): List<TopicWeightageRow> {
        val exam = _targetExam.value
        val hintLower = _studentHint.value.lowercase()
        val chapters = StudyRepository.data.value.chapters.filter { it.exam.equals(exam, true) }
            .ifEmpty { StudyRepository.data.value.chapters }
        val mistakesByTopic = StudyRepository.data.value.mistakes.filterNot { it.resolved }.groupingBy { it.topic }.eachCount()
        val srcNames = _sources.value.joinToString(" ") { it.name.lowercase() }

        val rows = chapters.map { ch ->
            val keywords = ch.name.lowercase().split(" ", "&", "-", ",").filter { it.length >= 4 }
            val hintHit = hintLower.isNotBlank() && keywords.any { it in hintLower }
            val srcHit = srcNames.isNotBlank() && keywords.any { it in srcNames }
            val mistakeCount = mistakesByTopic[ch.name] ?: 0
            val dueBoost = ch.status == ChapterStatus.REVISION_DUE || ch.status == ChapterStatus.NOT_STARTED
            val conf = when {
                hintHit || mistakeCount >= 2 -> "High"
                srcHit || dueBoost || mistakeCount == 1 -> "Medium"
                else -> "Low"
            }
            val marks = when (conf) { "High" -> 8; "Medium" -> 4; else -> 4 }
            val reason = when {
                hintHit -> "Matched your hint/clue"
                mistakeCount >= 2 -> "$mistakeCount unresolved mistakes"
                srcHit -> "Found in uploaded file name"
                ch.status == ChapterStatus.REVISION_DUE -> "Revision overdue"
                else -> "Core syllabus frequency"
            }
            TopicWeightageRow(ch.subject, ch.name, conf, marks, reason)
        }
        return rows.sortedByDescending { when (it.confidence) { "High" -> 3; "Medium" -> 2; else -> 1 } }.take(15)
    }

    /**
     * Fully automated 1-tap pipeline: predicts paper + saves BOTH Question Paper PDF and Answer Key PDF.
     */
    suspend fun predictAndExportAutomatically(context: Context): Result<AutoPredictionOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = StudyTutorPolicy.config.value
            var usedAi = false
            val paper: PredictedPaper = if (cfg.auditorEndpoint.isNotBlank() && cfg.auditorApiKey.isNotBlank() && cfg.auditorModel.isNotBlank()) {
                runCatching { callAiPredictor(cfg.auditorEndpoint, cfg.auditorApiKey, cfg.auditorModel) }
                    .onSuccess { usedAi = true }
                    .getOrElse { buildSmartWeightedPaper() }
            } else {
                buildSmartWeightedPaper()
            }
            _lastPaper.value = paper
            val qPdf = StudyPdfExporter.exportPredictedPaper(context, paper, includeAnswerKey = false).getOrThrow()
            val aPdf = StudyPdfExporter.exportPredictedPaper(context, paper, includeAnswerKey = true).getOrThrow()
            AutoPredictionOutcome(paper, qPdf, aPdf, usedAi)
        }
    }

    private fun callAiPredictor(endpoint: String, apiKey: String, model: String): PredictedPaper {
        val url = endpoint.trimEnd('/') + if (endpoint.endsWith("/chat/completions")) "" else "/chat/completions"
        val prompt = buildPredictionPrompt(includeLocalExcerpt = true)
        val body = JSONObject().apply {
            put("model", model)
            put("temperature", 0.35)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", "You are an expert JEE/NEET exam paper setter. Output ONLY a single valid JSON object matching the requested schema."))
                put(JSONObject().put("role", "user").put("content", prompt))
            })
        }.toString()

        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $apiKey")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("AI predictor HTTP ${resp.code}")
            val rawResp = resp.body?.string() ?: error("Empty AI response")
            val content = JSONObject(rawResp).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
            return importPredictedPaperJson(content).getOrThrow()
        }
    }

    fun buildPredictionPrompt(includeLocalExcerpt: Boolean = false): String {
        val exam = _targetExam.value
        val pyqs = _sources.value.filter { it.kind == "pyq" }
        val notes = _sources.value.filter { it.kind == "note" }
        val hint = _studentHint.value.trim()
        val weightage = computeWeightageTable().take(10)
            .joinToString("\n") { "- ${it.subject} | ${it.topic} (${it.confidence}, ~${it.predictedMarks}m): ${it.reason}" }

        val textExcerpt = if (!includeLocalExcerpt) "" else {
            _sources.value.mapNotNull { src ->
                val f = File(src.path)
                val ext = f.extension.lowercase()
                if (f.exists() && ext in setOf("txt", "md", "csv")) {
                    "[${src.kind.uppercase()} ${src.name}]:\n" + runCatching { f.readText().take(1200) }.getOrDefault("")
                } else null
            }.joinToString("\n\n").take(3000)
        }

        return buildString {
            append("Predict my next **$exam Question Paper** matching the reference PYQ pattern.\n\n")
            append("**Uploaded PYQs / Previous Papers:** ${if (pyqs.isEmpty()) "Standard $exam pattern" else pyqs.joinToString { it.name }}\n")
            append("**Uploaded Notes:** ${if (notes.isEmpty()) "None" else notes.joinToString { it.name }}\n")
            if (hint.isNotBlank()) append("**Student Clue / Hint:** $hint\n")
            if (textExcerpt.isNotBlank()) append("\n**Uploaded Excerpts:**\n$textExcerpt\n")
            append("\n**Weightage Table:**\n$weightage\n\n")
            append("Output a complete predicted paper as a valid ```json object:\n")
            append("{\"title\":\"Predicted $exam Paper\",\"exam\":\"$exam\",\"totalMarks\":60,\"durationMinutes\":90,\"instructions\":[\"Attempt all questions\",\"+4 correct, -1 wrong\"],\"weightage\":[{\"subject\":\"Physics\",\"topic\":\"...\",\"confidence\":\"High\",\"predictedMarks\":8,\"reason\":\"...\"}],\"questions\":[{\"subject\":\"Physics\",\"topic\":\"...\",\"type\":\"mcq\",\"question\":\"...\",\"options\":[\"A\",\"B\",\"C\",\"D\"],\"correctIndex\":0,\"explanation\":\"...\"}]}")
        }
    }

    /** Automatically builds a real weighted JEE/NEET/Boards paper with NO API key required. */
    fun buildSmartWeightedPaper(): PredictedPaper {
        val exam = _targetExam.value
        val weightage = computeWeightageTable()
        val highTopics = weightage.filter { it.confidence == "High" }.map { it.topic.lowercase() }.toSet()
        val pool = (
            StudyRepository.data.value.mcqs.map { m ->
                MockQuestion(subject = m.subject, topic = m.topic, type = MockQuestionType.MCQ, question = m.question, options = m.options, correctIndex = m.correctIndex, explanation = m.explanation)
            } + StudyQuestionBank.forExam(exam)
            ).distinctBy { it.question.lowercase() }

        val prioritized = pool.sortedByDescending { q ->
            if (q.topic.lowercase() in highTopics || highTopics.any { it in q.topic.lowercase() }) 2 else 1
        }.take(15)

        val paper = PredictedPaper(
            title = "StudyGem Predicted $exam Paper",
            exam = exam,
            totalMarks = prioritized.size * 4,
            durationMinutes = if (prioritized.size >= 15) 60 else 30,
            instructions = listOf(
                "All questions carry +4 marks for correct answer and -1 mark for incorrect answer.",
                "Prioritized automatically from your hints, mistake log, and syllabus status.",
                "Solve cleanly on paper before checking the separate Answer Key PDF."
            ),
            weightage = weightage,
            questions = prioritized
        )
        _lastPaper.value = paper
        return paper
    }

    fun importPredictedPaperJson(raw: String): Result<PredictedPaper> = runCatching {
        val fenced = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1)
        val candidate = (fenced ?: raw).trim()
        val start = candidate.indexOf('{')
        val end = candidate.lastIndexOf('}')
        require(start >= 0 && end > start) { "No JSON object found in predicted paper." }
        val jsonStr = candidate.substring(start, end + 1)
        val paper = parsePaper(JSONObject(jsonStr))
        require(paper.questions.isNotEmpty()) { "Predicted paper contains no questions." }
        _lastPaper.value = paper
        sp?.edit()?.putString(KEY_LAST_PAPER, jsonStr)?.apply()
        paper
    }

    private fun saveSources(list: List<UploadedStudySource>) {
        _sources.value = list
        val arr = JSONArray()
        list.forEach { s -> arr.put(JSONObject().put("id", s.id).put("name", s.name).put("path", s.path).put("kind", s.kind)) }
        sp?.edit()?.putString(KEY_SOURCES, arr.toString())?.apply()
    }

    private fun parsePaper(o: JSONObject): PredictedPaper {
        val inst = o.optJSONArray("instructions")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val weightage = o.optJSONArray("weightage")?.let { a ->
            (0 until a.length()).map { i ->
                val w = a.getJSONObject(i)
                TopicWeightageRow(w.optString("subject"), w.optString("topic"), w.optString("confidence", "Medium"), w.optInt("predictedMarks", 4), w.optString("reason"))
            }
        }.orEmpty()
        val qs = o.optJSONArray("questions")?.let { a ->
            (0 until a.length()).map { i ->
                val q = a.getJSONObject(i)
                val opts = q.optJSONArray("options")?.let { oa -> (0 until oa.length()).map { oa.getString(it) } }.orEmpty()
                MockQuestion(
                    subject = q.optString("subject", "General"),
                    topic = q.optString("topic", "Predicted"),
                    type = MockQuestionType.fromId(q.optString("type", "mcq")),
                    question = q.optString("question"),
                    options = opts,
                    correctIndex = q.optInt("correctIndex", 0),
                    integerAnswer = q.optString("integerAnswer"),
                    explanation = q.optString("explanation")
                )
            }
        }.orEmpty()
        return PredictedPaper(
            title = o.optString("title", "Predicted Paper"),
            exam = o.optString("exam", "JEE"),
            totalMarks = o.optInt("totalMarks", qs.size * 4),
            durationMinutes = o.optInt("durationMinutes", 90),
            instructions = inst,
            weightage = weightage,
            questions = qs
        )
    }
}
