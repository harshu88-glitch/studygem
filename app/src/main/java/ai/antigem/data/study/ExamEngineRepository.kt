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

enum class ExamModeKind(val id: String, val label: String, val description: String) {
    AI_ADAPTIVE(
        "ai_adaptive",
        "AI Adaptive",
        "AI checks each answer immediately and adapts the next question to your exact weak spot."
    ),
    AI_STANDARD(
        "ai_standard",
        "AI Standard",
        "AI sets timer, pattern & full paper; you answer all questions first, then AI grades everything with proctoring review."
    ),
    STRICT_PROCTORED(
        "strict_proctored",
        "Strict Proctored",
        "Zero hints, mandatory timer, full proctoring. 3 app-switches auto-submits immediately."
    );

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: AI_STANDARD
    }
}

data class ExamRecord(
    val id: String = UUID.randomUUID().toString().replace("-", "").take(10),
    val title: String,
    val subject: String,
    val mode: ExamModeKind,
    val durationMinutes: Int,
    val score: Int,
    val maxScore: Int,
    val correct: Int,
    val wrong: Int,
    val skipped: Int,
    val trustScore: Int,
    val studentExcuse: String = "",
    val proctorEvents: List<ProctorEvent> = emptyList(),
    val conversationTranscript: String = "",
    val aiFeedback: String = "",
    val completedAt: Long = System.currentTimeMillis()
) {
    val accuracyPercent: Int
        get() = if (correct + wrong == 0) 0 else ((correct * 100f) / (correct + wrong)).toInt()
}

data class ReportCardSubjectRow(
    val subject: String,
    val grade: String,
    val accuracyPercent: Int,
    val avgSecondsPerQ: Int,
    val quadrant: String,
    val chaptersMastered: Int,
    val chaptersTotal: Int,
    val weakTopics: List<String>
)

data class StudentReportCard(
    val overallGrade: String,
    val estimatedPercentileBand: String,
    val overallAccuracy: Int,
    val integrityScore: Int,
    val studyMinutesToday: Int,
    val currentStreakDays: Int,
    val subjects: List<ReportCardSubjectRow>,
    val weakTopicHeatmap: List<Pair<String, Int>> // topic -> severity (0 = strong, 100 = urgent)
)

/**
 * Stores all 3-mode Exam results, proctoring logs, student excuses, and grading conversations,
 * and computes the live Student Report Card (grades, Accuracy vs Speed quadrant, Weak-Topic Heatmap).
 */
object ExamEngineRepository {
    private const val TAG = "ExamEngineRepository"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _records = MutableStateFlow<List<ExamRecord>>(emptyList())
    val records: StateFlow<List<ExamRecord>> = _records.asStateFlow()

    @Volatile private var file: File? = null

    fun init(context: Context) {
        if (file != null) return
        synchronized(this) {
            if (file != null) return
            val dir = File(context.applicationContext.filesDir, "study").apply { mkdirs() }
            val f = File(dir, "exam_records.json")
            if (f.exists()) {
                runCatching {
                    val arr = JSONArray(f.readText())
                    _records.value = (0 until arr.length()).mapNotNull { i ->
                        runCatching { parseRecord(arr.getJSONObject(i)) }.getOrNull()
                    }
                }.onFailure { Log.w(TAG, "Failed reading exam_records.json", it) }
            }
            file = f
        }
    }

    /** Re-reads exam_records.json from disk after a cloud sync pull so Report Card UI updates immediately. */
    fun reloadFromDisk(context: Context) {
        synchronized(this) {
            val dir = File(context.applicationContext.filesDir, "study").apply { mkdirs() }
            val f = File(dir, "exam_records.json")
            file = f
            if (f.exists()) {
                runCatching {
                    val arr = JSONArray(f.readText())
                    _records.value = (0 until arr.length()).mapNotNull { i ->
                        runCatching { parseRecord(arr.getJSONObject(i)) }.getOrNull()
                    }
                }.onFailure { Log.w(TAG, "Failed reloading exam_records.json", it) }
            }
        }
    }

    /** Smart-merges remote exam_records.json by id, keeping the newer completedAt timestamp. */
    fun mergeFromJson(context: Context, remoteJson: String): Int {
        val remote = runCatching {
            val arr = JSONArray(remoteJson)
            (0 until arr.length()).mapNotNull { i ->
                runCatching { parseRecord(arr.getJSONObject(i)) }.getOrNull()
            }
        }.getOrElse {
            Log.w(TAG, "Failed parsing remote exam_records.json for merge", it)
            return 0
        }
        var changed = 0
        val merged: List<ExamRecord>
        synchronized(this) {
            val dir = File(context.applicationContext.filesDir, "study").apply { mkdirs() }
            file = File(dir, "exam_records.json")
            val map = _records.value.associateBy { it.id }.toMutableMap()
            remote.forEach { r ->
                val l = map[r.id]
                if (l == null || r.completedAt > l.completedAt) {
                    map[r.id] = r; changed++
                }
            }
            merged = map.values.sortedByDescending { it.completedAt }.take(100)
            _records.value = merged
        }
        if (changed > 0) persist()
        return changed
    }

    fun saveRecord(record: ExamRecord) {
        _records.value = listOf(record) + _records.value.take(99)
        persist()
    }

    fun deleteRecord(id: String) {
        _records.value = _records.value.filterNot { it.id == id }
        persist()
    }

    fun updateExcuseAndFeedback(id: String, excuse: String, aiFeedback: String? = null) {
        _records.value = _records.value.map { r ->
            if (r.id != id) r else r.copy(
                studentExcuse = excuse,
                aiFeedback = aiFeedback ?: r.aiFeedback
            )
        }
        persist()
    }

    fun computeReportCard(): StudentReportCard {
        val study = StudyRepository.data.value
        val mocks = MockTestRepository.results.value
        val exams = _records.value
        val todayMin = StudyActivityTracker.today.value.totalMinutes
        val streak = FocusTracker.currentStreak()

        val allSubjects = (
            study.chapters.map { it.subject } +
                mocks.flatMap { it.subjectBreakdowns.map { b -> b.subject } } +
                study.mistakes.map { it.subject }
            ).distinct().ifEmpty { listOf("Physics", "Chemistry", "Mathematics") }

        val rows = allSubjects.map { subj ->
            val subjBreakdowns = mocks.flatMap { it.subjectBreakdowns }.filter { it.subject.equals(subj, ignoreCase = true) }
            val c = subjBreakdowns.sumOf { it.correct }
            val w = subjBreakdowns.sumOf { it.wrong }
            val t = subjBreakdowns.sumOf { it.timeSeconds }
            val subjExams = exams.filter { it.subject.equals(subj, ignoreCase = true) }
            val ec = subjExams.sumOf { it.correct }
            val ew = subjExams.sumOf { it.wrong }
            val totC = c + ec
            val totW = w + ew
            val acc = if (totC + totW == 0) {
                val mastered = study.chapters.count { it.subject.equals(subj, true) && it.status == ChapterStatus.MASTERED }
                val totalCh = study.chapters.count { it.subject.equals(subj, true) }.coerceAtLeast(1)
                ((mastered * 100f) / totalCh).toInt()
            } else {
                ((totC * 100f) / (totC + totW)).toInt()
            }
            val avgSec = if (totC + totW == 0) 0 else t / (totC + totW).coerceAtLeast(1)
            val quadrant = when {
                totC + totW == 0 -> "Not Tested"
                acc >= 70 && avgSec in 1..110 -> "Fast & Accurate"
                acc >= 70 -> "Slow & Accurate"
                avgSec in 1..110 -> "Fast & Careless"
                else -> "Slow & Stuck"
            }
            val weak = study.mistakes.filter { !it.resolved && it.subject.equals(subj, true) }
                .groupBy { it.topic }
                .entries.sortedByDescending { it.value.size }
                .take(3).map { it.key }
            ReportCardSubjectRow(
                subject = subj,
                grade = gradeFor(acc),
                accuracyPercent = acc,
                avgSecondsPerQ = avgSec,
                quadrant = quadrant,
                chaptersMastered = study.chapters.count { it.subject.equals(subj, true) && it.status == ChapterStatus.MASTERED },
                chaptersTotal = study.chapters.count { it.subject.equals(subj, true) },
                weakTopics = weak
            )
        }

        val overallAcc = if (rows.isEmpty()) 0 else rows.map { it.accuracyPercent }.average().toInt()
        val avgTrust = if (exams.isEmpty()) 100 else exams.map { it.trustScore }.average().toInt()
        val percentileBand = when {
            overallAcc >= 85 -> "Est. 98–99.5%ile band"
            overallAcc >= 75 -> "Est. 94–98%ile band"
            overallAcc >= 60 -> "Est. 85–94%ile band"
            overallAcc >= 45 -> "Est. 70–85%ile band"
            else -> "Building foundation"
        }

        val heatmap = study.mistakes.filter { !it.resolved }
            .groupBy { "${it.subject}: ${it.topic}" }
            .mapValues { (_, list) -> (list.size * 25).coerceIn(25, 100) }
            .entries.sortedByDescending { it.value }
            .take(10)
            .map { it.key to it.value }

        return StudentReportCard(
            overallGrade = gradeFor(overallAcc),
            estimatedPercentileBand = percentileBand,
            overallAccuracy = overallAcc,
            integrityScore = avgTrust,
            studyMinutesToday = todayMin,
            currentStreakDays = streak,
            subjects = rows,
            weakTopicHeatmap = heatmap
        )
    }

    private fun gradeFor(pct: Int): String = when {
        pct >= 90 -> "A+"
        pct >= 80 -> "A"
        pct >= 70 -> "B+"
        pct >= 60 -> "B"
        pct >= 50 -> "C"
        else -> "D"
    }

    private fun persist() {
        val target = file ?: return
        val snap = _records.value
        scope.launch {
            runCatching {
                val arr = JSONArray()
                snap.forEach { r ->
                    arr.put(JSONObject().apply {
                        put("id", r.id); put("title", r.title); put("subject", r.subject)
                        put("mode", r.mode.id); put("durationMinutes", r.durationMinutes)
                        put("score", r.score); put("maxScore", r.maxScore)
                        put("correct", r.correct); put("wrong", r.wrong); put("skipped", r.skipped)
                        put("trustScore", r.trustScore); put("studentExcuse", r.studentExcuse)
                        put("conversationTranscript", r.conversationTranscript)
                        put("aiFeedback", r.aiFeedback); put("completedAt", r.completedAt)
                        put("proctorEvents", JSONArray().apply {
                            r.proctorEvents.forEach { ev ->
                                put(JSONObject().apply {
                                    put("id", ev.id); put("type", ev.type.name)
                                    put("timestamp", ev.timestamp); put("durationAwaySeconds", ev.durationAwaySeconds)
                                    put("detail", ev.detail); put("studentExcuse", ev.studentExcuse)
                                })
                            }
                        })
                    })
                }
                target.writeText(arr.toString())
            }.onFailure { Log.w(TAG, "Failed saving exam_records.json", it) }
        }
    }

    private fun parseRecord(o: JSONObject): ExamRecord {
        val evArr = o.optJSONArray("proctorEvents") ?: JSONArray()
        val evs = (0 until evArr.length()).mapNotNull { i ->
            val e = evArr.optJSONObject(i) ?: return@mapNotNull null
            runCatching {
                ProctorEvent(
                    id = e.optString("id"),
                    type = ProctorEventType.valueOf(e.optString("type", "APP_SWITCH")),
                    timestamp = e.optLong("timestamp"),
                    durationAwaySeconds = e.optInt("durationAwaySeconds"),
                    detail = e.optString("detail"),
                    studentExcuse = e.optString("studentExcuse")
                )
            }.getOrNull()
        }
        return ExamRecord(
            id = o.optString("id"),
            title = o.optString("title"),
            subject = o.optString("subject", "Mixed"),
            mode = ExamModeKind.fromId(o.optString("mode")),
            durationMinutes = o.optInt("durationMinutes", 30),
            score = o.optInt("score"), maxScore = o.optInt("maxScore"),
            correct = o.optInt("correct"), wrong = o.optInt("wrong"), skipped = o.optInt("skipped"),
            trustScore = o.optInt("trustScore", 100),
            studentExcuse = o.optString("studentExcuse"),
            proctorEvents = evs,
            conversationTranscript = o.optString("conversationTranscript"),
            aiFeedback = o.optString("aiFeedback"),
            completedAt = o.optLong("completedAt")
        )
    }
}
