package ai.antigem.data.study

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class MockQuestionType(val id: String, val label: String) {
    MCQ("mcq", "Single Choice"),
    INTEGER("integer", "Integer / Numerical");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: MCQ
    }
}

/** 5-state NTA question palette statuses (clean-room inspired by Motion's exam engine). */
enum class PaletteStatus(val id: String, val label: String) {
    NOT_VISITED("not_visited", "Not Visited"),
    NOT_ANSWERED("not_answered", "Not Answered"),
    ANSWERED("answered", "Answered"),
    MARKED_FOR_REVIEW("marked", "Marked for Review"),
    ANSWERED_AND_MARKED("answered_marked", "Answered & Marked");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: NOT_VISITED
    }
}

data class MockQuestion(
    val id: String = UUID.randomUUID().toString().replace("-", "").take(10),
    val subject: String,
    val topic: String,
    val type: MockQuestionType = MockQuestionType.MCQ,
    val question: String,
    val options: List<String> = emptyList(),
    val correctIndex: Int = 0,
    val integerAnswer: String = "",
    val explanation: String = ""
)

data class MockQuestionState(
    val status: PaletteStatus = PaletteStatus.NOT_VISITED,
    val selectedOptionIndex: Int? = null,
    val integerInput: String = "",
    val timeSpentSeconds: Int = 0
)

data class ActiveMockSession(
    val id: String = UUID.randomUUID().toString().replace("-", "").take(10),
    val title: String,
    val exam: String, // "JEE" or "NEET"
    val durationSeconds: Int,
    val remainingSeconds: Int,
    val elapsedWallSeconds: Int = 0,
    val negativeMarking: Boolean = true,
    val currentIndex: Int = 0,
    val questions: List<MockQuestion>,
    val states: Map<String, MockQuestionState>,
    val startedAt: Long = System.currentTimeMillis()
)

data class SubjectResultBreakdown(
    val subject: String,
    val total: Int,
    val correct: Int,
    val wrong: Int,
    val skipped: Int,
    val score: Int,
    val maxScore: Int,
    val timeSeconds: Int
)

data class MockTestResult(
    val id: String = UUID.randomUUID().toString().replace("-", "").take(10),
    val title: String,
    val exam: String,
    val totalQuestions: Int,
    val correct: Int,
    val wrong: Int,
    val skipped: Int,
    val score: Int,
    val maxScore: Int,
    val totalTimeSeconds: Int,
    val negativeMarking: Boolean,
    val subjectBreakdowns: List<SubjectResultBreakdown>,
    val questionResults: List<QuestionResultDetail>,
    val syncedMistakeCount: Int,
    val completedAt: Long = System.currentTimeMillis()
) {
    val accuracyPercent: Int
        get() = if (correct + wrong == 0) 0 else ((correct * 100f) / (correct + wrong)).toInt()
}

data class QuestionResultDetail(
    val question: MockQuestion,
    val chosenText: String?,
    val correctText: String,
    val isCorrect: Boolean,
    val isSkipped: Boolean,
    val timeSpentSeconds: Int
)

/**
 * Local NTA-style PYQ Mock Test engine with incremental auto-save (for seamless Resume Test),
 * smart timing guard (max(wallClock, sumOfQuestionTimes)), subject/section breakdown, and
 * automatic sync of wrong answers into StudyRepository Mistakes + SM-2 Flashcards.
 */
object MockTestRepository {
    private const val TAG = "MockTestRepository"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _activeSession = MutableStateFlow<ActiveMockSession?>(null)
    val activeSession: StateFlow<ActiveMockSession?> = _activeSession.asStateFlow()

    private val _results = MutableStateFlow<List<MockTestResult>>(emptyList())
    val results: StateFlow<List<MockTestResult>> = _results.asStateFlow()

    @Volatile
    private var activeFile: File? = null
    @Volatile
    private var resultsFile: File? = null

    fun init(context: Context) {
        if (activeFile != null) return
        synchronized(this) {
            if (activeFile != null) return
            val dir = File(context.applicationContext.filesDir, "study").apply { mkdirs() }
            activeFile = File(dir, "mock_test_active.json")
            resultsFile = File(dir, "mock_test_results.json")
            runCatching {
                activeFile?.takeIf { it.exists() }?.readText()?.let {
                    _activeSession.value = parseSession(JSONObject(it))
                }
            }.onFailure { Log.w(TAG, "Failed reading mock_test_active.json", it) }
            runCatching {
                resultsFile?.takeIf { it.exists() }?.readText()?.let {
                    val arr = JSONArray(it)
                    _results.value = (0 until arr.length()).mapNotNull { i ->
                        runCatching { parseResult(arr.getJSONObject(i)) }.getOrNull()
                    }
                }
            }.onFailure { Log.w(TAG, "Failed reading mock_test_results.json", it) }
        }
    }

    fun startNewSession(
        title: String,
        exam: String,
        durationMinutes: Int,
        negativeMarking: Boolean,
        customQuestions: List<MockQuestion>? = null
    ): ActiveMockSession {
        val bank = customQuestions?.takeIf { it.isNotEmpty() } ?: buildQuestionBankFromStudyOrSample(exam)
        val states = bank.associate { q -> q.id to MockQuestionState(status = PaletteStatus.NOT_VISITED) }.toMutableMap()
        bank.firstOrNull()?.let { first ->
            states[first.id] = MockQuestionState(status = PaletteStatus.NOT_ANSWERED)
        }
        val session = ActiveMockSession(
            title = title,
            exam = exam,
            durationSeconds = durationMinutes * 60,
            remainingSeconds = durationMinutes * 60,
            negativeMarking = negativeMarking,
            currentIndex = 0,
            questions = bank,
            states = states
        )
        _activeSession.value = session
        persistActive()
        return session
    }

    fun updateSession(transform: (ActiveMockSession) -> ActiveMockSession) {
        val cur = _activeSession.value ?: return
        val next = transform(cur)
        _activeSession.value = next
        persistActive()
    }

    /** Marks a question as visited (NOT_ANSWERED if still NOT_VISITED) when jumped to. */
    fun selectIndex(index: Int) {
        updateSession { s ->
            val safeIdx = index.coerceIn(0, (s.questions.size - 1).coerceAtLeast(0))
            val q = s.questions.getOrNull(safeIdx) ?: return@updateSession s
            val curState = s.states[q.id] ?: MockQuestionState()
            val updated = if (curState.status == PaletteStatus.NOT_VISITED) {
                curState.copy(status = PaletteStatus.NOT_ANSWERED)
            } else curState
            s.copy(currentIndex = safeIdx, states = s.states + (q.id to updated))
        }
    }

    /** Saves current answer/status incrementally (same pattern as Motion's exam_single_save). */
    fun saveAnswer(questionId: String, optionIndex: Int?, integerInput: String, markForReview: Boolean) {
        updateSession { s ->
            val cur = s.states[questionId] ?: MockQuestionState()
            val hasAnswer = optionIndex != null || integerInput.isNotBlank()
            val status = when {
                hasAnswer && markForReview -> PaletteStatus.ANSWERED_AND_MARKED
                !hasAnswer && markForReview -> PaletteStatus.MARKED_FOR_REVIEW
                hasAnswer -> PaletteStatus.ANSWERED
                else -> PaletteStatus.NOT_ANSWERED
            }
            s.copy(
                states = s.states + (questionId to cur.copy(
                    status = status,
                    selectedOptionIndex = optionIndex,
                    integerInput = integerInput.trim()
                ))
            )
        }
    }

    fun clearResponse(questionId: String) {
        updateSession { s ->
            val cur = s.states[questionId] ?: MockQuestionState()
            s.copy(
                states = s.states + (questionId to cur.copy(
                    status = PaletteStatus.NOT_ANSWERED,
                    selectedOptionIndex = null,
                    integerInput = ""
                ))
            )
        }
    }

    fun tickSecond() {
        val cur = _activeSession.value ?: return
        val q = cur.questions.getOrNull(cur.currentIndex)
        val newStates = if (q != null) {
            val qs = cur.states[q.id] ?: MockQuestionState()
            cur.states + (q.id to qs.copy(timeSpentSeconds = qs.timeSpentSeconds + 1))
        } else cur.states
        _activeSession.value = cur.copy(
            remainingSeconds = (cur.remainingSeconds - 1).coerceAtLeast(0),
            elapsedWallSeconds = cur.elapsedWallSeconds + 1,
            states = newStates
        )
        // Persist every 5 seconds to keep disk IO light
        if (cur.elapsedWallSeconds % 5 == 0) persistActive()
    }

    /** Submits the active test, applies timing guard, auto-syncs mistakes -> flashcards, clears active session. */
    fun submitActiveSession(): MockTestResult? {
        val s = _activeSession.value ?: return null
        val details = mutableListOf<QuestionResultDetail>()
        val bySubject = LinkedHashMap<String, MutableList<QuestionResultDetail>>()
        var syncedMistakes = 0

        s.questions.forEach { q ->
            val st = s.states[q.id] ?: MockQuestionState()
            val (chosenText, correctText, isSkipped, isCorrect) = if (q.type == MockQuestionType.INTEGER) {
                val input = st.integerInput.trim()
                val skipped = input.isEmpty()
                val correct = !skipped && (
                    input.equals(q.integerAnswer.trim(), ignoreCase = true) ||
                        (input.toDoubleOrNull() != null && q.integerAnswer.toDoubleOrNull() != null &&
                            kotlin.math.abs(input.toDouble() - q.integerAnswer.toDouble()) < 1e-3)
                    )
                Quad(input.ifEmpty { null }, q.integerAnswer, skipped, correct)
            } else {
                val idx = st.selectedOptionIndex
                val skipped = idx == null
                val correct = !skipped && idx == q.correctIndex
                val chosen = idx?.let { q.options.getOrElse(it) { "Option ${it + 1}" } }
                val corr = q.options.getOrElse(q.correctIndex) { "Option ${q.correctIndex + 1}" }
                Quad(chosen, corr, skipped, correct)
            }

            val detail = QuestionResultDetail(q, chosenText, correctText, isCorrect, isSkipped, st.timeSpentSeconds)
            details += detail
            bySubject.getOrPut(q.subject) { mutableListOf() } += detail

            if (!isSkipped && !isCorrect) {
                StudyRepository.addMistakeAndSyncCard(
                    questionId = q.id,
                    subject = q.subject,
                    topic = q.topic,
                    question = q.question,
                    chosenText = chosenText.orEmpty(),
                    correctText = correctText,
                    explanation = q.explanation
                )
                syncedMistakes++
            }
        }

        val totalCorrect = details.count { it.isCorrect }
        val totalWrong = details.count { !it.isCorrect && !it.isSkipped }
        val totalSkipped = details.count { it.isSkipped }
        val score = if (s.negativeMarking) totalCorrect * 4 - totalWrong else totalCorrect
        val maxScore = if (s.negativeMarking) details.size * 4 else details.size

        // Smart timing guard inspired by Motion's askRightCount
        val sumQuestionTime = details.sumOf { it.timeSpentSeconds }
        val finalTime = maxOf(s.elapsedWallSeconds, sumQuestionTime)

        val breakdowns = bySubject.map { (subj, list) ->
            val c = list.count { it.isCorrect }
            val w = list.count { !it.isCorrect && !it.isSkipped }
            val sk = list.count { it.isSkipped }
            SubjectResultBreakdown(
                subject = subj,
                total = list.size,
                correct = c,
                wrong = w,
                skipped = sk,
                score = if (s.negativeMarking) c * 4 - w else c,
                maxScore = if (s.negativeMarking) list.size * 4 else list.size,
                timeSeconds = list.sumOf { it.timeSpentSeconds }
            )
        }

        val result = MockTestResult(
            title = s.title,
            exam = s.exam,
            totalQuestions = details.size,
            correct = totalCorrect,
            wrong = totalWrong,
            skipped = totalSkipped,
            score = score,
            maxScore = maxScore,
            totalTimeSeconds = finalTime,
            negativeMarking = s.negativeMarking,
            subjectBreakdowns = breakdowns,
            questionResults = details,
            syncedMistakeCount = syncedMistakes
        )

        _results.value = listOf(result) + _results.value.take(49)
        _activeSession.value = null
        activeFile?.delete()
        persistResults()
        return result
    }

    fun discardActiveSession() {
        _activeSession.value = null
        activeFile?.delete()
    }

    private fun buildQuestionBankFromStudyOrSample(exam: String): List<MockQuestion> {
        val fromMcqs = StudyRepository.data.value.mcqs.map { m ->
            MockQuestion(
                id = m.id,
                subject = m.subject,
                topic = m.topic,
                type = MockQuestionType.MCQ,
                question = m.question,
                options = m.options,
                correctIndex = m.correctIndex,
                explanation = m.explanation
            )
        }
        return if (fromMcqs.size >= 3) fromMcqs else sampleMockQuestions(exam)
    }

    private fun sampleMockQuestions(exam: String): List<MockQuestion> {
        val thirdSubject = if (exam.equals("NEET", ignoreCase = true)) "Biology" else "Mathematics"
        return listOf(
            MockQuestion(
                subject = "Physics",
                topic = "Kinematics",
                type = MockQuestionType.MCQ,
                question = "A particle starts from rest with constant acceleration \u0024a = 2\\,\\text{m/s}^2\u0024. Distance covered in the 5th second is:",
                options = listOf("9 m", "10 m", "25 m", "18 m"),
                correctIndex = 0,
                explanation = "Using \u0024s_n = u + \\frac{a}{2}(2n-1) = 0 + \\frac{2}{2}(9) = 9\\,\\text{m}\u0024."
            ),
            MockQuestion(
                subject = "Physics",
                topic = "Work, Energy & Power",
                type = MockQuestionType.INTEGER,
                question = "A 2 kg block moves at 3 m/s. Enter its kinetic energy in Joules (integer).",
                integerAnswer = "9",
                explanation = "\u0024KE = \\frac{1}{2}mv^2 = \\frac{1}{2}(2)(9) = 9\\,\\text{J}\u0024."
            ),
            MockQuestion(
                subject = "Chemistry",
                topic = "Mole Concept",
                type = MockQuestionType.MCQ,
                question = "Number of moles of \u0024\\ce{O2}\u0024 required to completely burn 2 moles of \u0024\\ce{H2}\u0024 is:",
                options = listOf("1 mol", "2 mol", "0.5 mol", "4 mol"),
                correctIndex = 0,
                explanation = "\u0024\\ce{2H2 + O2 -> 2H2O}\u0024, so 2 mol \u0024\\ce{H2}\u0024 needs 1 mol \u0024\\ce{O2}\u0024."
            ),
            MockQuestion(
                subject = "Chemistry",
                topic = "Atomic Structure",
                type = MockQuestionType.INTEGER,
                question = "Maximum number of electrons in the n = 2 shell is (integer):",
                integerAnswer = "8",
                explanation = "Maximum electrons in shell n is \u00242n^2 = 2(4) = 8\u0024."
            ),
            MockQuestion(
                subject = thirdSubject,
                topic = if (thirdSubject == "Biology") "Cell: Unit of Life" else "Quadratic Equations",
                type = MockQuestionType.MCQ,
                question = if (thirdSubject == "Biology") {
                    "Which organelle is known as the powerhouse of the cell?"
                } else {
                    "Sum of the roots of \u00242x^2 - 7x + 3 = 0\u0024 is:"
                },
                options = if (thirdSubject == "Biology") {
                    listOf("Mitochondria", "Ribosome", "Golgi apparatus", "Lysosome")
                } else {
                    listOf("7/2", "-7/2", "3/2", "7")
                },
                correctIndex = 0,
                explanation = if (thirdSubject == "Biology") {
                    "Mitochondria synthesize ATP via oxidative phosphorylation."
                } else {
                    "Sum of roots = \u0024-b/a = 7/2\u0024."
                }
            )
        )
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    private fun persistActive() {
        val f = activeFile ?: return
        val s = _activeSession.value ?: return
        scope.launch {
            runCatching {
                val obj = JSONObject().apply {
                    put("id", s.id); put("title", s.title); put("exam", s.exam)
                    put("durationSeconds", s.durationSeconds); put("remainingSeconds", s.remainingSeconds)
                    put("elapsedWallSeconds", s.elapsedWallSeconds); put("negativeMarking", s.negativeMarking)
                    put("currentIndex", s.currentIndex); put("startedAt", s.startedAt)
                    put("questions", JSONArray().apply {
                        s.questions.forEach { q ->
                            put(JSONObject().apply {
                                put("id", q.id); put("subject", q.subject); put("topic", q.topic)
                                put("type", q.type.id); put("question", q.question)
                                put("options", JSONArray(q.options)); put("correctIndex", q.correctIndex)
                                put("integerAnswer", q.integerAnswer); put("explanation", q.explanation)
                            })
                        }
                    })
                    put("states", JSONObject().apply {
                        s.states.forEach { (k, st) ->
                            put(k, JSONObject().apply {
                                put("status", st.status.id)
                                if (st.selectedOptionIndex != null) put("opt", st.selectedOptionIndex)
                                put("int", st.integerInput)
                                put("time", st.timeSpentSeconds)
                            })
                        }
                    })
                }
                f.writeText(obj.toString())
            }.onFailure { Log.w(TAG, "Failed saving active mock session", it) }
        }
    }

    private fun persistResults() {
        val f = resultsFile ?: return
        val list = _results.value
        scope.launch {
            runCatching {
                val arr = JSONArray()
                list.forEach { r ->
                    arr.put(JSONObject().apply {
                        put("id", r.id); put("title", r.title); put("exam", r.exam)
                        put("totalQuestions", r.totalQuestions); put("correct", r.correct)
                        put("wrong", r.wrong); put("skipped", r.skipped)
                        put("score", r.score); put("maxScore", r.maxScore)
                        put("totalTimeSeconds", r.totalTimeSeconds); put("negativeMarking", r.negativeMarking)
                        put("syncedMistakeCount", r.syncedMistakeCount); put("completedAt", r.completedAt)
                        put("subjectBreakdowns", JSONArray().apply {
                            r.subjectBreakdowns.forEach { b ->
                                put(JSONObject().apply {
                                    put("subject", b.subject); put("total", b.total); put("correct", b.correct)
                                    put("wrong", b.wrong); put("skipped", b.skipped); put("score", b.score)
                                    put("maxScore", b.maxScore); put("timeSeconds", b.timeSeconds)
                                })
                            }
                        })
                    })
                }
                f.writeText(arr.toString())
            }.onFailure { Log.w(TAG, "Failed saving mock results", it) }
        }
    }

    private fun parseSession(o: JSONObject): ActiveMockSession {
        val qArr = o.getJSONArray("questions")
        val questions = (0 until qArr.length()).map { i ->
            val q = qArr.getJSONObject(i)
            val opts = q.optJSONArray("options")?.let { oa -> (0 until oa.length()).map { oa.getString(it) } }.orEmpty()
            MockQuestion(
                id = q.getString("id"), subject = q.optString("subject", "General"),
                topic = q.optString("topic", "Practice"), type = MockQuestionType.fromId(q.optString("type")),
                question = q.getString("question"), options = opts,
                correctIndex = q.optInt("correctIndex", 0), integerAnswer = q.optString("integerAnswer"),
                explanation = q.optString("explanation")
            )
        }
        val stObj = o.optJSONObject("states") ?: JSONObject()
        val states = mutableMapOf<String, MockQuestionState>()
        stObj.keys().forEach { k ->
            val so = stObj.getJSONObject(k)
            states[k] = MockQuestionState(
                status = PaletteStatus.fromId(so.optString("status")),
                selectedOptionIndex = if (so.has("opt")) so.optInt("opt") else null,
                integerInput = so.optString("int"),
                timeSpentSeconds = so.optInt("time")
            )
        }
        return ActiveMockSession(
            id = o.getString("id"), title = o.getString("title"), exam = o.optString("exam", "JEE"),
            durationSeconds = o.optInt("durationSeconds", 10800), remainingSeconds = o.optInt("remainingSeconds", 10800),
            elapsedWallSeconds = o.optInt("elapsedWallSeconds", 0), negativeMarking = o.optBoolean("negativeMarking", true),
            currentIndex = o.optInt("currentIndex", 0), questions = questions, states = states,
            startedAt = o.optLong("startedAt")
        )
    }

    private fun parseResult(o: JSONObject): MockTestResult {
        val bArr = o.optJSONArray("subjectBreakdowns") ?: JSONArray()
        val breakdowns = (0 until bArr.length()).map { i ->
            val b = bArr.getJSONObject(i)
            SubjectResultBreakdown(
                subject = b.optString("subject"), total = b.optInt("total"), correct = b.optInt("correct"),
                wrong = b.optInt("wrong"), skipped = b.optInt("skipped"), score = b.optInt("score"),
                maxScore = b.optInt("maxScore"), timeSeconds = b.optInt("timeSeconds")
            )
        }
        return MockTestResult(
            id = o.optString("id"), title = o.optString("title"), exam = o.optString("exam", "JEE"),
            totalQuestions = o.optInt("totalQuestions"), correct = o.optInt("correct"),
            wrong = o.optInt("wrong"), skipped = o.optInt("skipped"),
            score = o.optInt("score"), maxScore = o.optInt("maxScore"),
            totalTimeSeconds = o.optInt("totalTimeSeconds"), negativeMarking = o.optBoolean("negativeMarking", true),
            subjectBreakdowns = breakdowns, questionResults = emptyList(),
            syncedMistakeCount = o.optInt("syncedMistakeCount"), completedAt = o.optLong("completedAt")
        )
    }
}
