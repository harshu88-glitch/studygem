package ai.antigem.data.study

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class ProctorEventType(val label: String, val penalty: Int) {
    APP_SWITCH("Left StudyGem / App Switch", 15),
    HOME_OR_BACKGROUND("Home Screen / Background", 18),
    SCREEN_LOCK("Screen Turned Off / Locked", 10),
    SPLIT_SCREEN("Split-Screen / Multi-Window", 20),
    FOCUS_LOST("Window Focus Lost / Overlay", 10),
    FAST_ANSWER_SPIKE("Fast Answer Right After Returning", 22)
}

data class ProctorEvent(
    val id: String = UUID.randomUUID().toString().replace("-", "").take(8),
    val type: ProctorEventType,
    val timestamp: Long = System.currentTimeMillis(),
    val durationAwaySeconds: Int = 0,
    val detail: String = "",
    val studentExcuse: String = ""
) {
    fun formattedTime(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timestamp))
}

/**
 * Exam Proctoring Trust Score & Pattern Detection monitor.
 * Tracks app switches, home-screen exits, duration away, screen-off events,
 * split-screen mode, and suspiciously fast answers immediately after returning.
 */
object ExamProctorMonitor {
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _events = MutableStateFlow<List<ProctorEvent>>(emptyList())
    val events: StateFlow<List<ProctorEvent>> = _events.asStateFlow()

    private val _strictMode = MutableStateFlow(false)
    val strictMode: StateFlow<Boolean> = _strictMode.asStateFlow()

    @Volatile private var strictAutoSubmitCallback: (() -> Unit)? = null
    @Volatile private var suspendedForSystemPicker: Boolean = false
    @Volatile private var leftAtMonoMs: Long = 0L
    @Volatile private var returnedAtMonoMs: Long = 0L
    @Volatile private var lastAwayDurationSec: Int = 0

    fun suspendForSystemPicker(suspend: Boolean) {
        suspendedForSystemPicker = suspend
    }

    fun startMonitoring(strict: Boolean, onStrictLimitHit: (() -> Unit)? = null) {
        _events.value = emptyList()
        _strictMode.value = strict
        strictAutoSubmitCallback = onStrictLimitHit
        suspendedForSystemPicker = false
        leftAtMonoMs = 0L
        returnedAtMonoMs = 0L
        lastAwayDurationSec = 0
        _active.value = true
    }

    fun stopMonitoring(): List<ProctorEvent> {
        val snap = _events.value
        _active.value = false
        _strictMode.value = false
        strictAutoSubmitCallback = null
        return snap
    }

    fun onAppBackgrounded(screenOff: Boolean = false) {
        if (!_active.value || suspendedForSystemPicker) return
        if (leftAtMonoMs == 0L) leftAtMonoMs = SystemClock.elapsedRealtime()
        recordEvent(
            if (screenOff) ProctorEventType.SCREEN_LOCK else ProctorEventType.HOME_OR_BACKGROUND,
            detail = if (screenOff) "Screen locked during exam" else "App sent to background / home screen"
        )
    }

    fun onAppResumed() {
        suspendedForSystemPicker = false
        if (!_active.value || leftAtMonoMs == 0L) return
        val now = SystemClock.elapsedRealtime()
        val awaySec = ((now - leftAtMonoMs).coerceAtLeast(0L) / 1000L).toInt()
        leftAtMonoMs = 0L
        returnedAtMonoMs = now
        lastAwayDurationSec = awaySec
        // Update the most recent background event with exact duration away
        val cur = _events.value.toMutableList()
        if (cur.isNotEmpty()) {
            val last = cur.last()
            cur[cur.lastIndex] = last.copy(durationAwaySeconds = awaySec)
            _events.value = cur
        }
    }

    fun onMultiWindowChanged(inMultiWindow: Boolean) {
        if (!_active.value || !inMultiWindow) return
        recordEvent(ProctorEventType.SPLIT_SCREEN, detail = "Split-screen or pop-up window opened during exam")
    }

    fun onFocusLost() {
        // Intentionally no penalty on transient notification shade / system permission dialogs
        // (avoids false cheating flags). Genuine app switches, split-screen & screen locks are tracked.
    }

    /** Detects a pattern spike: returning after >=8s away and answering a question within 4 seconds. */
    fun onQuestionAnswered(questionLabel: String) {
        if (!_active.value || returnedAtMonoMs == 0L) return
        val sinceReturnMs = SystemClock.elapsedRealtime() - returnedAtMonoMs
        if (lastAwayDurationSec >= 8 && sinceReturnMs in 0..4_000L) {
            recordEvent(
                ProctorEventType.FAST_ANSWER_SPIKE,
                durationAwaySeconds = lastAwayDurationSec,
                detail = "Answered $questionLabel in ${sinceReturnMs / 1000L}s right after being away ${lastAwayDurationSec}s"
            )
            returnedAtMonoMs = 0L
        }
    }

    fun setExcuse(eventId: String, excuse: String) {
        _events.value = _events.value.map { ev ->
            if (ev.id == eventId) ev.copy(studentExcuse = excuse.trim()) else ev
        }
    }

    fun trustScore(list: List<ProctorEvent> = _events.value): Int {
        var score = 100
        list.forEach { ev ->
            val extraAwayPenalty = (ev.durationAwaySeconds / 20).coerceAtMost(15)
            score -= (ev.type.penalty + extraAwayPenalty)
        }
        return score.coerceIn(0, 100)
    }

    fun formatReportForAi(list: List<ProctorEvent>, studentOverallExcuse: String = ""): String {
        if (list.isEmpty()) return "Proctoring Log: CLEAN (Trust Score 100/100, 0 app switches or suspicious events)."
        val score = trustScore(list)
        return buildString {
            append("Proctoring Trust Score: $score/100 (${list.size} flagged event(s)):\n")
            list.forEachIndexed { idx, ev ->
                val away = if (ev.durationAwaySeconds > 0) " [away ${ev.durationAwaySeconds}s]" else ""
                val exc = if (ev.studentExcuse.isNotBlank()) " | Student excuse: \"${ev.studentExcuse}\"" else ""
                append("${idx + 1}. [${ev.formattedTime()}] ${ev.type.label}$away — ${ev.detail}$exc\n")
            }
            if (studentOverallExcuse.isNotBlank()) {
                append("Overall student explanation: \"$studentOverallExcuse\"\n")
            }
            append("Evaluate honestly whether the excuses are plausible and adjust your integrity comment accordingly.")
        }
    }

    private fun recordEvent(type: ProctorEventType, durationAwaySeconds: Int = 0, detail: String = "") {
        val ev = ProctorEvent(type = type, durationAwaySeconds = durationAwaySeconds, detail = detail)
        val updated = _events.value + ev
        _events.value = updated
        StudyAuditLog.record("EXAM_PROCTOR", "${type.label} | $detail")
        if (_strictMode.value && updated.count { it.type != ProctorEventType.FOCUS_LOST && it.type != ProctorEventType.FAST_ANSWER_SPIKE } >= 3) {
            strictAutoSubmitCallback?.invoke()
        }
    }
}
