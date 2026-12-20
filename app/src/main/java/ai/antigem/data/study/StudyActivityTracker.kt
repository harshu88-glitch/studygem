package ai.antigem.data.study

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class StudyActivityKind(val id: String, val label: String) {
    TUTOR_CHAT("tutor_chat", "Tutor Chat"),
    READER("reader", "PDF & LaTeX Reader"),
    PRACTICE("practice", "Flashcards & Quiz"),
    EXAM_MODE("exam_mode", "Exam / Mock Test"),
    FOCUS_TIMER("focus_timer", "Focus Timer"),
    SYLLABUS("syllabus", "Syllabus & Planner"),
    PAPER_PREDICTOR("paper_predictor", "Paper Prediction"),
    NOTES("notes", "Notes"),
    FILES("files", "Study Files");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: TUTOR_CHAT
    }
}

data class DailyStudyBreakdown(
    val dateKey: String,
    val secondsByActivity: Map<StudyActivityKind, Long> = emptyMap(),
    val idlePaused: Boolean = false,
    val activeActivity: StudyActivityKind = StudyActivityKind.TUTOR_CHAT
) {
    val totalSeconds: Long get() = secondsByActivity.values.sum()
    val totalMinutes: Int get() = (totalSeconds / 60L).toInt()
}

/**
 * Activity-aware background Study Calculator.
 * Counts active study seconds per screen/activity across the entire app,
 * pausing automatically after 3 minutes of no touch/scroll interaction or when the app
 * is backgrounded (unless a Focus Timer or active Exam is running).
 */
object StudyActivityTracker {
    private const val TAG = "StudyActivityTracker"
    private const val IDLE_TIMEOUT_MS = 3L * 60L * 1000L
    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _today = MutableStateFlow(DailyStudyBreakdown(dayFmt.format(Date())))
    val today: StateFlow<DailyStudyBreakdown> = _today.asStateFlow()

    @Volatile private var file: File? = null
    @Volatile private var isForeground: Boolean = true
    @Volatile private var lastInteractionMonoMs: Long = 0L
    @Volatile private var currentActivity: StudyActivityKind = StudyActivityKind.TUTOR_CHAT
    @Volatile private var tickerStarted: Boolean = false
    private val history = LinkedHashMap<String, MutableMap<String, Long>>()

    fun init(context: Context) {
        if (file != null) return
        synchronized(this) {
            if (file != null) return
            val dir = File(context.applicationContext.filesDir, "study").apply { mkdirs() }
            val f = File(dir, "activity_calc.json")
            if (f.exists()) {
                runCatching {
                    val o = JSONObject(f.readText())
                    o.keys().forEach { day ->
                        val dayObj = o.optJSONObject(day) ?: return@forEach
                        val map = mutableMapOf<String, Long>()
                        dayObj.keys().forEach { k -> map[k] = dayObj.optLong(k, 0L) }
                        history[day] = map
                    }
                }.onFailure { Log.w(TAG, "Could not load activity_calc.json", it) }
            }
            file = f
            lastInteractionMonoMs = SystemClock.elapsedRealtime()
            publishToday(false)
            if (!tickerStarted) {
                tickerStarted = true
                startTicker()
            }
        }
    }

    fun onUserInteraction() {
        lastInteractionMonoMs = SystemClock.elapsedRealtime()
    }

    fun onForegroundChanged(foreground: Boolean) {
        isForeground = foreground
        if (foreground) lastInteractionMonoMs = SystemClock.elapsedRealtime()
        else persist()
    }

    fun setActiveActivity(kind: StudyActivityKind) {
        currentActivity = kind
        lastInteractionMonoMs = SystemClock.elapsedRealtime()
        publishToday(false)
    }

    fun totalMinutesForDate(dateKey: String = dayFmt.format(Date())): Int {
        val map = synchronized(this) { history[dateKey]?.toMap().orEmpty() }
        return (map.values.sum() / 60L).toInt()
    }

    fun buildAiDailyReportPrompt(): String {
        val snap = _today.value
        val data = StudyRepository.data.value
        val exams = ExamEngineRepository.records.value.take(5)
        val focusMin = FocusTracker.todayMinutes()
        val breakdown = StudyActivityKind.entries.mapNotNull { k ->
            val sec = snap.secondsByActivity[k] ?: 0L
            if (sec < 30L) null else "- ${k.label}: ${formatDuration(sec)}"
        }.ifEmpty { listOf("- No tracked activity yet today") }.joinToString("\n")
        val examSummary = if (exams.isEmpty()) "No saved exams yet." else exams.joinToString("\n") { r ->
            "- ${r.title} (${r.mode.label}): ${r.score}/${r.maxScore}, Trust ${r.trustScore}/100, Flagged events: ${r.proctorEvents.size}"
        }
        return buildString {
            append("Generate my complete **Daily Study Report** from today's tracked background StudyGem data:\n\n")
            append("**Date:** ${snap.dateKey}\n")
            append("**Total Active Study Time:** ${formatDuration(snap.totalSeconds)}\n")
            append("**Pomodoro Focus Logged Today:** ${focusMin}m\n")
            append("**Current Streak:** ${FocusTracker.currentStreak()} day(s)\n")
            append("**Activity Breakdown:**\n$breakdown\n\n")
            append("**Practice Stats:** ${data.flashcards.count { it.isDue() }} flashcards due, ${data.mistakes.count { !it.resolved }} unresolved mistakes, ${data.chapters.count { it.status == ChapterStatus.MASTERED }}/${data.chapters.size} syllabus chapters mastered.\n")
            append("**Recent Exams:**\n$examSummary\n\n")
            append("Give me: (1) Honest verdict on quality & balance of my study today, (2) Time-waster / imbalance warning if any, (3) Top 3 weak-spot priorities, and (4) Concrete plan for tomorrow.")
        }
    }

    fun formatDuration(totalSeconds: Long): String {
        val s = totalSeconds.coerceAtLeast(0L)
        val h = s / 3600L
        val m = (s % 3600L) / 60L
        return when {
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m"
            else -> "${s}s"
        }
    }

    private fun startTicker() {
        scope.launch {
            var tickCount = 0
            while (true) {
                delay(1000L)
                val focusRunning = FocusTracker.state.value.running
                val idle = (SystemClock.elapsedRealtime() - lastInteractionMonoMs) > IDLE_TIMEOUT_MS
                val shouldCount = (isForeground && !idle) || focusRunning
                if (shouldCount) {
                    val key = if (focusRunning && !isForeground) StudyActivityKind.FOCUS_TIMER else currentActivity
                    val dayKey = dayFmt.format(Date())
                    synchronized(this@StudyActivityTracker) {
                        val dayMap = history.getOrPut(dayKey) { mutableMapOf() }
                        dayMap[key.id] = (dayMap[key.id] ?: 0L) + 1L
                    }
                    publishToday(false)
                    tickCount++
                    if (tickCount % 20 == 0) persist()
                } else {
                    publishToday(isForeground && idle)
                }
            }
        }
    }

    private fun publishToday(idlePaused: Boolean) {
        val dayKey = dayFmt.format(Date())
        val mapped = synchronized(this) {
            history[dayKey]?.entries?.associate { (k, v) -> StudyActivityKind.fromId(k) to v }.orEmpty()
        }
        _today.value = DailyStudyBreakdown(
            dateKey = dayKey,
            secondsByActivity = mapped,
            idlePaused = idlePaused,
            activeActivity = currentActivity
        )
    }

    private fun persist() {
        val target = file ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val root = JSONObject()
                synchronized(this@StudyActivityTracker) {
                    val recentDays = history.keys.sorted().takeLast(30)
                    recentDays.forEach { d ->
                        val obj = JSONObject()
                        history[d]?.forEach { (k, v) -> obj.put(k, v) }
                        root.put(d, obj)
                    }
                }
                val tmp = File(target.parentFile, "${target.name}.tmp")
                tmp.writeText(root.toString())
                if (!tmp.renameTo(target)) {
                    target.writeText(tmp.readText())
                    tmp.delete()
                }
            }.onFailure { Log.w(TAG, "Failed saving activity_calc.json", it) }
        }
    }
}
