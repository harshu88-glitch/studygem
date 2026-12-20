package ai.antigem.data.study

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

data class FocusSession(
    val id: String = UUID.randomUUID().toString().replace("-", "").take(10),
    val subject: String,
    val minutes: Int,
    val completedAt: Long = System.currentTimeMillis()
)

data class FocusTimerState(
    val running: Boolean = false,
    val isBreak: Boolean = false,
    val workMinutes: Int = 25,
    val breakMinutes: Int = 5,
    val remainingSeconds: Int = 25 * 60,
    val selectedSubject: String = "Physics",
    val dailyGoalMinutes: Int = 180,
    val sessions: List<FocusSession> = emptyList(),
    val lastCompletedBanner: String? = null
) {
    val totalSeconds: Int get() = (if (isBreak) breakMinutes else workMinutes).coerceAtLeast(1) * 60
    val progress: Float get() = 1f - (remainingSeconds.toFloat() / totalSeconds.toFloat()).coerceIn(0f, 1f)
}

/**
 * Persistent Pomodoro / Focus timer and study streak tracker.
 * Runs inside an application-scoped coroutine so switching screens does not pause or reset the timer.
 */
object FocusTracker {
    private const val TAG = "FocusTracker"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private val _state = MutableStateFlow(FocusTimerState())
    val state: StateFlow<FocusTimerState> = _state.asStateFlow()

    @Volatile
    private var file: File? = null
    private var tickerJob: Job? = null

    fun init(context: Context) {
        if (file != null) return
        synchronized(this) {
            if (file != null) return
            val dir = File(context.applicationContext.filesDir, "study").apply { mkdirs() }
            val f = File(dir, "focus_data.json")
            if (f.exists()) {
                runCatching {
                    val o = JSONObject(f.readText())
                    val arr = o.optJSONArray("sessions") ?: JSONArray()
                    val sessions = (0 until arr.length()).map { i ->
                        val s = arr.getJSONObject(i)
                        FocusSession(
                            id = s.optString("id"),
                            subject = s.optString("subject", "Study"),
                            minutes = s.optInt("minutes", 25),
                            completedAt = s.optLong("completedAt")
                        )
                    }
                    val work = o.optInt("workMinutes", 25).coerceIn(1, 180)
                    val brk = o.optInt("breakMinutes", 5).coerceIn(1, 60)
                    _state.value = _state.value.copy(
                        workMinutes = work,
                        breakMinutes = brk,
                        remainingSeconds = work * 60,
                        dailyGoalMinutes = o.optInt("dailyGoalMinutes", 180).coerceIn(15, 960),
                        selectedSubject = o.optString("selectedSubject", "Physics"),
                        sessions = sessions
                    )
                }.onFailure { Log.w(TAG, "Failed reading focus_data.json", it) }
            }
            file = f
        }
    }

    fun setPreset(workMinutes: Int, breakMinutes: Int) {
        val w = workMinutes.coerceIn(1, 180)
        val b = breakMinutes.coerceIn(1, 60)
        pause()
        _state.value = _state.value.copy(
            workMinutes = w,
            breakMinutes = b,
            isBreak = false,
            remainingSeconds = w * 60,
            lastCompletedBanner = null
        )
        persist()
    }

    fun setSubject(subject: String) {
        _state.value = _state.value.copy(selectedSubject = subject.trim().ifBlank { "Study" })
        persist()
    }

    fun setDailyGoal(minutes: Int) {
        _state.value = _state.value.copy(dailyGoalMinutes = minutes.coerceIn(15, 960))
        persist()
    }

    fun dismissBanner() {
        _state.value = _state.value.copy(lastCompletedBanner = null)
    }

    fun toggleStartPause() {
        if (_state.value.running) pause() else start()
    }

    fun start() {
        if (_state.value.running) return
        _state.value = _state.value.copy(running = true, lastCompletedBanner = null)
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (_state.value.running) {
                delay(1000L)
                val cur = _state.value
                if (!cur.running) break
                val next = cur.remainingSeconds - 1
                if (next <= 0) {
                    onTimerFinished(cur)
                } else {
                    _state.value = cur.copy(remainingSeconds = next)
                }
            }
        }
    }

    fun pause() {
        tickerJob?.cancel()
        tickerJob = null
        _state.value = _state.value.copy(running = false)
    }

    fun reset() {
        pause()
        val cur = _state.value
        _state.value = cur.copy(
            remainingSeconds = (if (cur.isBreak) cur.breakMinutes else cur.workMinutes) * 60,
            lastCompletedBanner = null
        )
    }

    fun skipToNextPhase() {
        pause()
        val cur = _state.value
        val nextBreak = !cur.isBreak
        _state.value = cur.copy(
            isBreak = nextBreak,
            remainingSeconds = (if (nextBreak) cur.breakMinutes else cur.workMinutes) * 60
        )
    }

    fun logManualMinutes(subject: String, minutes: Int) {
        if (minutes <= 0) return
        val session = FocusSession(subject = subject.trim().ifBlank { "Study" }, minutes = minutes)
        _state.value = _state.value.copy(sessions = listOf(session) + _state.value.sessions.take(499))
        persist()
    }

    private fun onTimerFinished(cur: FocusTimerState) {
        tickerJob?.cancel()
        tickerJob = null
        if (!cur.isBreak) {
            val session = FocusSession(subject = cur.selectedSubject, minutes = cur.workMinutes)
            _state.value = cur.copy(
                running = false,
                isBreak = true,
                remainingSeconds = cur.breakMinutes * 60,
                sessions = listOf(session) + cur.sessions.take(499),
                lastCompletedBanner = "Logged ${cur.workMinutes}m of ${cur.selectedSubject}! Time for a ${cur.breakMinutes}m break."
            )
            persist()
        } else {
            _state.value = cur.copy(
                running = false,
                isBreak = false,
                remainingSeconds = cur.workMinutes * 60,
                lastCompletedBanner = "Break complete. Ready for the next ${cur.workMinutes}m focus session!"
            )
        }
    }

    // ------------------------------------------------------------ stats

    fun todayMinutes(sessions: List<FocusSession> = _state.value.sessions): Int {
        val today = dayFmt.format(Date())
        return sessions.filter { dayFmt.format(Date(it.completedAt)) == today }.sumOf { it.minutes }
    }

    fun last7Days(sessions: List<FocusSession> = _state.value.sessions): List<Pair<String, Int>> {
        val labelFmt = SimpleDateFormat("EEE", Locale.US)
        val byDay = sessions.groupBy { dayFmt.format(Date(it.completedAt)) }
            .mapValues { (_, list) -> list.sumOf { it.minutes } }
        return (6 downTo 0).map { offset ->
            val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -offset) }
            val key = dayFmt.format(cal.time)
            labelFmt.format(cal.time) to (byDay[key] ?: 0)
        }
    }

    fun currentStreak(sessions: List<FocusSession> = _state.value.sessions, minMinutesPerDay: Int = 25): Int {
        val byDay = sessions.groupBy { dayFmt.format(Date(it.completedAt)) }
            .mapValues { (_, list) -> list.sumOf { it.minutes } }
        val cal = Calendar.getInstance()
        // Allow today to still be in progress without breaking yesterday's streak
        if ((byDay[dayFmt.format(cal.time)] ?: 0) < minMinutesPerDay) {
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        var streak = 0
        while ((byDay[dayFmt.format(cal.time)] ?: 0) >= minMinutesPerDay) {
            streak++
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        return streak
    }

    fun bestStreak(sessions: List<FocusSession> = _state.value.sessions, minMinutesPerDay: Int = 25): Int {
        val activeDays = sessions.groupBy { dayFmt.format(Date(it.completedAt)) }
            .filterValues { list -> list.sumOf { it.minutes } >= minMinutesPerDay }
            .keys.sorted()
        if (activeDays.isEmpty()) return 0
        var best = 1
        var cur = 1
        for (i in 1 until activeDays.size) {
            val prev = dayFmt.parse(activeDays[i - 1])?.time ?: continue
            val next = dayFmt.parse(activeDays[i])?.time ?: continue
            val diffDays = Math.round((next - prev) / 86_400_000.0).toInt()
            if (diffDays == 1) {
                cur++
                if (cur > best) best = cur
            } else if (diffDays > 1) {
                cur = 1
            }
        }
        return best
    }

    private fun persist() {
        val target = file ?: return
        val snapshot = _state.value
        scope.launch(Dispatchers.IO) {
            runCatching {
                val o = JSONObject().apply {
                    put("workMinutes", snapshot.workMinutes)
                    put("breakMinutes", snapshot.breakMinutes)
                    put("dailyGoalMinutes", snapshot.dailyGoalMinutes)
                    put("selectedSubject", snapshot.selectedSubject)
                    put("sessions", JSONArray().apply {
                        snapshot.sessions.forEach { s ->
                            put(JSONObject().apply {
                                put("id", s.id)
                                put("subject", s.subject)
                                put("minutes", s.minutes)
                                put("completedAt", s.completedAt)
                            })
                        }
                    })
                }
                val tmp = File(target.parentFile, "${target.name}.tmp")
                tmp.writeText(o.toString())
                if (!tmp.renameTo(target)) {
                    target.writeText(tmp.readText())
                    tmp.delete()
                }
            }.onFailure { Log.e(TAG, "Failed saving focus_data.json", it) }
        }
    }
}
