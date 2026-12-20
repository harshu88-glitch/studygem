package ai.antigem.data.study

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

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

/**
 * Paper Prediction repository (accessible in Settings & Study Hub):
 * (1) Uploaded PYQs / previous papers
 * (2) Uploaded study notes
 * (3) Optional student clues / teacher hints / deleted syllabus text
 * Builds the Smart Confidence & Weightage Table, sends prediction prompt to AI Tutor,
 * and parses predicted JSON paper blocks for True Android PDF Export (Question Paper + Answer Key).
 */
object PaperPredictorRepository {
    private const val PREFS = "paper_predictor_prefs"
    private const val KEY_SOURCES = "sources_json"
    private const val KEY_HINT = "student_hint"
    private const val KEY_EXAM = "target_exam"
    private const val KEY_LAST_PAPER = "last_paper_json"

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
        val next = _sources.value + UploadedStudySource(name = name, path = path, kind = kind)
        saveSources(next)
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

    /** Generates a smart baseline Confidence & Weightage table from syllabus + mistakes + hints. */
    fun computeWeightageTable(): List<TopicWeightageRow> {
        val exam = _targetExam.value
        val hintLower = _studentHint.value.lowercase()
        val chapters = StudyRepository.data.value.chapters.filter { it.exam.equals(exam, true) }
        val mistakesByTopic = StudyRepository.data.value.mistakes.filterNot { it.resolved }.groupingBy { it.topic }.eachCount()

        val rows = chapters.map { ch ->
            val hintHit = hintLower.isNotBlank() && ch.name.lowercase().split(" ").any { w -> w.length >= 4 && w in hintLower }
            val mistakeCount = mistakesByTopic[ch.name] ?: 0
            val dueBoost = ch.status == ChapterStatus.REVISION_DUE || ch.status == ChapterStatus.NOT_STARTED
            val conf = when {
                hintHit || mistakeCount >= 2 -> "High"
                dueBoost || mistakeCount == 1 -> "Medium"
                else -> "Low"
            }
            val marks = when (conf) { "High" -> 8; "Medium" -> 4; else -> 4 }
            val reason = when {
                hintHit -> "Mentioned in your hint/clue"
                mistakeCount >= 2 -> "$mistakeCount unresolved mistakes"
                ch.status == ChapterStatus.REVISION_DUE -> "Revision overdue"
                else -> "Core syllabus frequency"
            }
            TopicWeightageRow(ch.subject, ch.name, conf, marks, reason)
        }
        return rows.sortedByDescending { when (it.confidence) { "High" -> 3; "Medium" -> 2; else -> 1 } }.take(15)
    }

    fun buildPredictionPrompt(): String {
        val exam = _targetExam.value
        val pyqs = _sources.value.filter { it.kind == "pyq" }
        val notes = _sources.value.filter { it.kind == "note" }
        val hint = _studentHint.value.trim()
        val weightage = computeWeightageTable().take(10)
            .joinToString("\n") { "- ${it.subject} | ${it.topic} (${it.confidence}, ~${it.predictedMarks}m): ${it.reason}" }

        return buildString {
            append("Predict my next **$exam Question Paper** matching the reference PYQ pattern.\n\n")
            append("**Uploaded PYQs / Previous Papers:** ${if (pyqs.isEmpty()) "None attached (use standard $exam pattern)" else pyqs.joinToString { it.name }}\n")
            append("**Uploaded Notes:** ${if (notes.isEmpty()) "None attached" else notes.joinToString { it.name }}\n")
            if (hint.isNotBlank()) append("**Student Clue / Hint:** $hint\n")
            append("\n**StudyGem Preliminary Weightage Table:**\n$weightage\n\n")
            append("First show a concise **Confidence & Weightage Table** (High/Medium/Low + marks), then output the complete predicted paper in a single valid ```json object so StudyGem can export both Question Paper PDF and Answer Key PDF:\n")
            append("```json\n")
            append("{\"title\":\"Predicted $exam Paper\",\"exam\":\"$exam\",\"totalMarks\":60,\"durationMinutes\":90,\"instructions\":[\"Attempt all questions\",\"+4 for correct, -1 for wrong\"],\"weightage\":[{\"subject\":\"Physics\",\"topic\":\"...\",\"confidence\":\"High\",\"predictedMarks\":8,\"reason\":\"...\"}],\"questions\":[{\"subject\":\"Physics\",\"topic\":\"...\",\"type\":\"mcq\",\"question\":\"...\",\"options\":[\"A\",\"B\",\"C\",\"D\"],\"correctIndex\":0,\"explanation\":\"...\"}]}\n")
            append("```")
        }
    }

    /** Parses an AI-generated predicted paper JSON block and stores it as the latest exportable paper. */
    fun importPredictedPaperJson(raw: String): Result<PredictedPaper> = runCatching {
        val fenced = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1)
        val candidate = (fenced ?: raw).trim()
        val start = candidate.indexOf('{')
        val end = candidate.lastIndexOf('}')
        require(start >= 0 && end > start) { "No JSON object found in predicted paper." }
        val paper = parsePaper(JSONObject(candidate.substring(start, end + 1)))
        require(paper.questions.isNotEmpty()) { "Predicted paper contains no questions." }
        _lastPaper.value = paper
        sp?.edit()?.putString(KEY_LAST_PAPER, candidate.substring(start, end + 1))?.apply()
        paper
    }

    fun buildFallbackDraftPaper(): PredictedPaper {
        val exam = _targetExam.value
        val weightage = computeWeightageTable()
        val bank = StudyRepository.data.value.mcqs.map { m ->
            MockQuestion(subject = m.subject, topic = m.topic, type = MockQuestionType.MCQ, question = m.question, options = m.options, correctIndex = m.correctIndex, explanation = m.explanation)
        }.ifEmpty {
            weightage.take(6).map { w ->
                MockQuestion(
                    subject = w.subject,
                    topic = w.topic,
                    type = MockQuestionType.MCQ,
                    question = "[Predicted High-Yield] Core conceptual problem from ${w.topic} (${w.reason}).",
                    options = listOf("Option A", "Option B", "Option C", "Option D"),
                    correctIndex = 0,
                    explanation = "Predicted based on weightage analysis (${w.confidence} confidence)."
                )
            }
        }
        val paper = PredictedPaper(
            title = "StudyGem Predicted $exam Paper",
            exam = exam,
            totalMarks = bank.size * 4,
            durationMinutes = 60,
            instructions = listOf(
                "All questions carry +4 marks for correct answer and -1 mark for incorrect answer.",
                "Use clean rough sheets and verify units/sign conventions.",
                "Generated from your StudyGem weightage analysis & hints."
            ),
            weightage = weightage,
            questions = bank
        )
        _lastPaper.value = paper
        return paper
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
