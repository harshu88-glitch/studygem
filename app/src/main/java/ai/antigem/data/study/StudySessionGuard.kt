package ai.antigem.data.study

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.MessageRole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ArchiveOutcome(
    val locationLabel: String,
    val copiedFilesCount: Int,
    val transcriptSaved: Boolean
)

data class GuardStatus(
    val elapsedMinutes: Int = 0,
    val violationCount: Int = 0,
    val lockoutCount: Int = 0,
    val cleanStudyMinutes: Int = 0,
    val probationActive: Boolean = false,
    val probationRemainingSeconds: Int = 0,
    val chatsLocked: Boolean = false,
    val lockRemainingSeconds: Int = 0,
    val lockReason: String = "",
    val lockBackupLocation: String = "",
    val clockTamperDetected: Boolean = false
)

/**
 * Tamper-resistant study-session guard with:
 * - Monotonic SystemClock.elapsedRealtime() + wall-clock rollback detection.
 * - Normal 1-hour limit; no idle reset during probation or active strikes.
 * - 3-strike escalation: Strike 1 (warn + archive/delete) -> Strike 2 (5-minute strict timer)
 *   -> Strike 3+ (full Downloads backup + escalating chat lock: 30m -> 2h -> 24h).
 * - Permanent accountability log mirrored to Downloads/StudyGem_Archive/audit_log.txt.
 */
object StudySessionGuard {
    private const val TAG = "StudySessionGuard"
    private const val PREFS = "study_session_guard"
    private const val KEY_CHAT_STARTS = "chat_starts"
    private const val KEY_SESSION_START = "session_start"
    private const val KEY_LAST_ACTIVITY = "last_activity"
    private const val KEY_LAST_WALL = "last_wall_seen"
    private const val KEY_VIOLATIONS = "violation_count"
    private const val KEY_LOCKOUT_COUNT = "lockout_count"
    private const val KEY_CLEAN_STUDY_MIN = "clean_study_min"
    private const val KEY_PROBATION_ACTIVE = "probation_active"
    private const val KEY_PROBATION_START_WALL = "probation_start_ms"
    private const val KEY_PROBATION_START_MONO = "probation_start_mono"
    private const val KEY_CHATS_LOCKED = "chats_locked"
    private const val KEY_LOCKED_UNTIL_WALL = "locked_until_ms"
    private const val KEY_LOCKED_REMAINING_MS = "locked_remaining_ms"
    private const val KEY_LOCK_REASON = "lock_reason"
    private const val KEY_LOCK_BACKUP = "lock_backup"

    const val ONE_HOUR_MS = 60L * 60L * 1000L
    const val FIVE_MIN_MS = 5L * 60L * 1000L
    private const val LOCK_1_MS = 30L * 60L * 1000L
    private const val LOCK_2_MS = 2L * 60L * 60L * 1000L
    private const val LOCK_3_MS = 24L * 60L * 60L * 1000L
    private const val IDLE_RESET_MS = 30L * 60L * 1000L
    private const val CLEAN_MINUTES_TO_RECOVER = 120
    private const val MAX_SINGLE_FILE_BYTES = 50L * 1024L * 1024L

    val ARCHIVE_DELETE_REGEX = Regex(
        """\[\[STUDYGEM_ARCHIVE_DELETE(?::\s*([^\]\n]+))?\]\]""",
        RegexOption.IGNORE_CASE
    )
    val THIRD_PARTY_STRIKE_REGEX = Regex(
        """\[\[STUDYGEM_THIRD_PARTY_STRIKE(?::\s*([^\]\n]+))?\]\]""",
        RegexOption.IGNORE_CASE
    )

    private var sp: SharedPreferences? = null
    private val chatStarts = LinkedHashMap<String, Long>()
    private var continuousSessionStartMs: Long = 0L
    private var lastActivityMs: Long = 0L
    private var lastWallSeenMs: Long = 0L
    private var lastMonoSeenMs: Long = 0L
    private var violationCount: Int = 0
    private var lockoutCount: Int = 0
    private var cleanStudyMinutes: Int = 0
    private var probationActive: Boolean = false
    private var probationStartWallMs: Long = 0L
    private var probationStartMonoMs: Long = 0L
    private var chatsLocked: Boolean = false
    private var lockedUntilWallMs: Long = 0L
    private var lockRemainingMonotonicMs: Long = 0L
    private var lockReason: String = ""
    private var lockBackupLocation: String = ""
    private var clockTamperDetected: Boolean = false

    private val _sessionElapsedMinutes = MutableStateFlow(0)
    val sessionElapsedMinutes: StateFlow<Int> = _sessionElapsedMinutes.asStateFlow()

    private val _status = MutableStateFlow(GuardStatus())
    val status: StateFlow<GuardStatus> = _status.asStateFlow()

    fun init(context: Context) {
        if (sp != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val wallNow = System.currentTimeMillis()
        val monoNow = SystemClock.elapsedRealtime()
        synchronized(chatStarts) {
            runCatching {
                val o = JSONObject(p.getString(KEY_CHAT_STARTS, "{}") ?: "{}")
                o.keys().forEach { k -> chatStarts[k] = o.getLong(k) }
            }
            continuousSessionStartMs = p.getLong(KEY_SESSION_START, 0L)
            lastActivityMs = p.getLong(KEY_LAST_ACTIVITY, 0L)
            lastWallSeenMs = p.getLong(KEY_LAST_WALL, wallNow)
            lastMonoSeenMs = monoNow
            violationCount = p.getInt(KEY_VIOLATIONS, 0)
            lockoutCount = p.getInt(KEY_LOCKOUT_COUNT, 0)
            cleanStudyMinutes = p.getInt(KEY_CLEAN_STUDY_MIN, 0)
            probationActive = p.getBoolean(KEY_PROBATION_ACTIVE, false)
            probationStartWallMs = p.getLong(KEY_PROBATION_START_WALL, 0L)
            probationStartMonoMs = p.getLong(KEY_PROBATION_START_MONO, 0L)
            chatsLocked = p.getBoolean(KEY_CHATS_LOCKED, false)
            lockedUntilWallMs = p.getLong(KEY_LOCKED_UNTIL_WALL, 0L)
            lockRemainingMonotonicMs = p.getLong(KEY_LOCKED_REMAINING_MS, 0L)
            lockReason = p.getString(KEY_LOCK_REASON, "").orEmpty()
            lockBackupLocation = p.getString(KEY_LOCK_BACKUP, "").orEmpty()
            checkClockTamperLocked(wallNow, monoNow)
        }
        sp = p
        refreshStatus()
    }

    /** Detects phone clock rollback and records a tamper strike instead of granting free time. */
    private fun checkClockTamperLocked(wallNow: Long, monoNow: Long) {
        if (lastWallSeenMs > 0L && wallNow < lastWallSeenMs - 60_000L) {
            clockTamperDetected = true
            StudyAuditLog.record("CLOCK_TAMPER", "System clock moved backward by ${(lastWallSeenMs - wallNow) / 1000L}s")
            // Do not move lastWallSeenMs backward; penalize with an extra strike
            violationCount++
            if (violationCount >= 2 && !probationActive && !chatsLocked) {
                probationActive = true
                probationStartWallMs = lastWallSeenMs
                probationStartMonoMs = monoNow
            }
            if (violationCount >= 3 && !chatsLocked) {
                chatsLocked = true
                lockoutCount++
                val dur = nextLockDurationMs(lockoutCount)
                lockedUntilWallMs = lastWallSeenMs + dur
                lockRemainingMonotonicMs = dur
                lockReason = "Device clock rollback detected"
            }
        } else {
            // Advance monotonic lock countdown honestly
            val monoDelta = (monoNow - lastMonoSeenMs).coerceAtLeast(0L)
            if (chatsLocked && lockRemainingMonotonicMs > 0L) {
                lockRemainingMonotonicMs = (lockRemainingMonotonicMs - monoDelta).coerceAtLeast(0L)
            }
            if (wallNow > lastWallSeenMs) lastWallSeenMs = wallNow
        }
        lastMonoSeenMs = monoNow
    }

    private fun nextLockDurationMs(count: Int): Long = when {
        count <= 1 -> LOCK_1_MS
        count == 2 -> LOCK_2_MS
        else -> LOCK_3_MS
    }

    fun recordActivity(chatId: String?) {
        val wallNow = System.currentTimeMillis()
        val monoNow = SystemClock.elapsedRealtime()
        synchronized(chatStarts) {
            checkClockTamperLocked(wallNow, monoNow)
            val effectiveNow = maxOf(wallNow, lastWallSeenMs)
            if (!chatId.isNullOrBlank() && chatId !in chatStarts) {
                chatStarts[chatId] = effectiveNow
                while (chatStarts.size > 400) chatStarts.remove(chatStarts.keys.first())
                StudyAuditLog.record("SESSION_START", "Started chat $chatId")
            }
            // Do NOT reset session timer via idle gap while on probation or carrying strikes
            val canIdleReset = !probationActive && violationCount == 0 && (effectiveNow - lastActivityMs > IDLE_RESET_MS)
            if (continuousSessionStartMs == 0L || canIdleReset) {
                continuousSessionStartMs = effectiveNow
            }
            lastActivityMs = effectiveNow
            persistLocked()
        }
        refreshStatus()
    }

    /** Called when an independent audit confirms REAL_STUDY — clears strikes only after 120 clean minutes. */
    fun recordCleanStudyTurn() {
        synchronized(chatStarts) {
            if (violationCount == 0 && !probationActive) return
            cleanStudyMinutes += 5
            if (cleanStudyMinutes >= CLEAN_MINUTES_TO_RECOVER && !chatsLocked) {
                violationCount = 0
                probationActive = false
                probationStartWallMs = 0L
                probationStartMonoMs = 0L
                cleanStudyMinutes = 0
                StudyAuditLog.record("STRIKES_CLEARED", "Cleared after ${CLEAN_MINUTES_TO_RECOVER}m of verified real study")
            }
            persistLocked()
        }
        refreshStatus()
    }

    fun elapsedMinutes(chatId: String? = null): Int {
        val wallNow = maxOf(System.currentTimeMillis(), lastWallSeenMs)
        synchronized(chatStarts) {
            val chatMs = chatId?.takeIf { it.isNotBlank() }?.let { id ->
                chatStarts[id]?.let { (wallNow - it).coerceAtLeast(0L) }
            } ?: 0L
            val sessionMs = if (continuousSessionStartMs > 0L && (probationActive || violationCount > 0 || wallNow - lastActivityMs <= IDLE_RESET_MS)) {
                (wallNow - continuousSessionStartMs).coerceAtLeast(0L)
            } else 0L
            return (maxOf(chatMs, sessionMs) / 60_000L).toInt()
        }
    }

    fun isProbationActive(): Boolean = synchronized(chatStarts) { probationActive }

    fun probationElapsedMinutes(): Int = synchronized(chatStarts) {
        if (!probationActive) 0
        else {
            val monoElapsed = if (probationStartMonoMs > 0L) (SystemClock.elapsedRealtime() - probationStartMonoMs).coerceAtLeast(0L) else 0L
            val wallElapsed = if (probationStartWallMs > 0L) (maxOf(System.currentTimeMillis(), lastWallSeenMs) - probationStartWallMs).coerceAtLeast(0L) else 0L
            (maxOf(monoElapsed, wallElapsed) / 60_000L).toInt()
        }
    }

    fun isProbationExpired(): Boolean = synchronized(chatStarts) {
        if (!probationActive) return false
        val monoElapsed = if (probationStartMonoMs > 0L) (SystemClock.elapsedRealtime() - probationStartMonoMs).coerceAtLeast(0L) else 0L
        val wallElapsed = if (probationStartWallMs > 0L) (maxOf(System.currentTimeMillis(), lastWallSeenMs) - probationStartWallMs).coerceAtLeast(0L) else 0L
        maxOf(monoElapsed, wallElapsed) >= FIVE_MIN_MS
    }

    fun isChatsLocked(): Boolean = synchronized(chatStarts) { chatsLocked }

    fun isOverOneHour(chatId: String? = null): Boolean = elapsedMinutes(chatId) >= 60

    fun getViolationCount(): Int = synchronized(chatStarts) { violationCount }

    /**
     * Records a third-party task violation and returns the escalation stage:
     * - 1: First strike (archive & delete chat, warn user)
     * - 2: Repeated attempt (archive & delete chat, activate 5-minute strict timer)
     * - 3+: Lock ALL chats with escalating cooldown (30m -> 2h -> 24h)
     */
    fun recordViolation(reason: String, backupLocation: String = ""): Int {
        val wallNow = System.currentTimeMillis()
        val monoNow = SystemClock.elapsedRealtime()
        val stage: Int
        synchronized(chatStarts) {
            checkClockTamperLocked(wallNow, monoNow)
            val effectiveNow = maxOf(wallNow, lastWallSeenMs)
            violationCount++
            cleanStudyMinutes = 0
            stage = when {
                chatsLocked || violationCount >= 3 || probationActive -> {
                    chatsLocked = true
                    lockoutCount++
                    val dur = nextLockDurationMs(lockoutCount)
                    lockedUntilWallMs = effectiveNow + dur
                    lockRemainingMonotonicMs = dur
                    lockReason = reason
                    if (backupLocation.isNotBlank()) lockBackupLocation = backupLocation
                    StudyAuditLog.record("LOCKDOWN_BACKUP", "Lock #$lockoutCount (${dur / 60_000L}m) | $reason | $lockBackupLocation")
                    3
                }
                violationCount == 2 -> {
                    probationActive = true
                    probationStartWallMs = effectiveNow
                    probationStartMonoMs = monoNow
                    StudyAuditLog.record("PROBATION_5M_START", "Strike $violationCount | $reason")
                    2
                }
                else -> {
                    StudyAuditLog.record("STRIKE_1", "$reason")
                    1
                }
            }
            persistLocked()
        }
        refreshStatus()
        return stage
    }

    /** Unlocks chats ONLY if cooldown expired AND (if configured) accountability PIN matches. */
    fun unlockIfCooldownPassed(pinInput: String = ""): Result<Boolean> {
        val wallNow = System.currentTimeMillis()
        val monoNow = SystemClock.elapsedRealtime()
        val canUnlock = synchronized(chatStarts) {
            checkClockTamperLocked(wallNow, monoNow)
            val wallOk = maxOf(wallNow, lastWallSeenMs) >= lockedUntilWallMs
            val monoOk = lockRemainingMonotonicMs <= 0L
            chatsLocked && wallOk && monoOk
        }
        if (!canUnlock) {
            StudyAuditLog.record("UNLOCK_DENIED", "Cooldown has not finished yet")
            return Result.success(false)
        }
        if (StudyTutorPolicy.config.value.hasPin && !StudyTutorPolicy.verifyPin(pinInput)) {
            StudyAuditLog.record("UNLOCK_DENIED", "Invalid accountability PIN")
            return Result.failure(IllegalArgumentException("Incorrect accountability PIN"))
        }
        synchronized(chatStarts) {
            chatsLocked = false
            lockedUntilWallMs = 0L
            lockRemainingMonotonicMs = 0L
            probationActive = false
            probationStartWallMs = 0L
            probationStartMonoMs = 0L
            violationCount = 0
            cleanStudyMinutes = 0
            lockReason = ""
            clockTamperDetected = false
            StudyAuditLog.record("LOCK_CLEARED", "Chats unlocked after cooldown completion")
            persistLocked()
        }
        refreshStatus()
        return Result.success(true)
    }

    fun forgetChat(chatId: String?) {
        if (chatId.isNullOrBlank()) return
        synchronized(chatStarts) {
            if (chatStarts.remove(chatId) != null) persistLocked()
        }
    }

    fun refreshStatus() {
        val wallNow = System.currentTimeMillis()
        val monoNow = SystemClock.elapsedRealtime()
        val snap = synchronized(chatStarts) {
            checkClockTamperLocked(wallNow, monoNow)
            val effectiveNow = maxOf(wallNow, lastWallSeenMs)
            val elapsed = if (continuousSessionStartMs > 0L && (probationActive || violationCount > 0 || effectiveNow - lastActivityMs <= IDLE_RESET_MS)) {
                ((effectiveNow - continuousSessionStartMs).coerceAtLeast(0L) / 60_000L).toInt()
            } else 0
            val probRem = if (probationActive) {
                val monoElapsed = if (probationStartMonoMs > 0L) (monoNow - probationStartMonoMs).coerceAtLeast(0L) else 0L
                val wallElapsed = if (probationStartWallMs > 0L) (effectiveNow - probationStartWallMs).coerceAtLeast(0L) else 0L
                ((FIVE_MIN_MS - maxOf(monoElapsed, wallElapsed)).coerceAtLeast(0L) / 1000L).toInt()
            } else 0
            val lockRemMs = if (chatsLocked) {
                maxOf((lockedUntilWallMs - effectiveNow).coerceAtLeast(0L), lockRemainingMonotonicMs)
            } else 0L
            GuardStatus(
                elapsedMinutes = elapsed,
                violationCount = violationCount,
                lockoutCount = lockoutCount,
                cleanStudyMinutes = cleanStudyMinutes,
                probationActive = probationActive,
                probationRemainingSeconds = probRem,
                chatsLocked = chatsLocked,
                lockRemainingSeconds = (lockRemMs / 1000L).toInt(),
                lockReason = lockReason,
                lockBackupLocation = lockBackupLocation,
                clockTamperDetected = clockTamperDetected
            )
        }
        _sessionElapsedMinutes.value = snap.elapsedMinutes
        _status.value = snap
    }

    fun extractArchiveReason(content: String): String? {
        val match = ARCHIVE_DELETE_REGEX.find(content) ?: return null
        return match.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Exceeded time limit for non-core-study or third-party project work"
    }

    fun extractStrikeReason(content: String): String? {
        val match = THIRD_PARTY_STRIKE_REGEX.find(content) ?: return null
        return match.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Repeated third-party task attempt"
    }

    fun stripArchiveMarker(content: String): String = content
        .let { ARCHIVE_DELETE_REGEX.replace(it, "") }
        .let { THIRD_PARTY_STRIKE_REGEX.replace(it, "") }
        .let { WhileThinkingStore.stripMarker(it) }
        .trim()

    fun archiveChatToDownloads(
        context: Context,
        title: String,
        messages: List<ChatMessage>,
        reason: String,
        lockdownBackup: Boolean = false
    ): Result<ArchiveOutcome> = runCatching {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safeTitle = title
            .replace(Regex("[^a-zA-Z0-9._-]+"), "_")
            .trim('_')
            .take(40)
            .ifBlank { "study_chat" }
        val folderName = if (lockdownBackup) "LOCKDOWN_BACKUP_${safeTitle}_$stamp" else "${safeTitle}_$stamp"

        val transcript = buildString {
            append(if (lockdownBackup) "# StudyGem LOCKDOWN Backup\n\n" else "# StudyGem Archived Chat\n\n")
            append("- **Title**: $title\n")
            append("- **Archived at**: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}\n")
            append("- **Reason**: $reason\n\n")
            append("---\n\n")
            messages.forEach { m ->
                val who = when (m.role) {
                    MessageRole.USER -> "Student"
                    MessageRole.ASSISTANT -> "StudyGem AI"
                    MessageRole.SYSTEM -> "System"
                    MessageRole.TOOL -> "Tool"
                    MessageRole.SUMMARY -> "Summary"
                }
                append("## $who\n\n")
                append(stripArchiveMarker(m.content))
                if (m.attachments.isNotEmpty()) {
                    append("\n\n**Attachments:** ")
                    append(m.attachments.joinToString(", ") { it.name })
                }
                append("\n\n---\n\n")
            }
        }

        val sourceFiles = LinkedHashMap<String, File>()
        messages.forEach { msg ->
            msg.attachments.forEach { att ->
                val p = att.path.trim()
                if (p.isNotEmpty()) {
                    val f = File(p)
                    if (f.exists() && f.isFile && f.length() <= MAX_SINGLE_FILE_BYTES) {
                        sourceFiles[att.name.ifBlank { f.name }] = f
                    }
                }
            }
        }
        val appFilesRoot = context.applicationContext.filesDir.absolutePath
        val pathRegex = Regex("""($appFilesRoot/home/projects/[^\s)`"'<>]+)""")
        messages.forEach { msg ->
            pathRegex.findAll(msg.content).forEach { match ->
                val f = File(match.groupValues[1].trimEnd('.', ',', ';'))
                if (f.exists() && f.isFile && f.length() <= MAX_SINGLE_FILE_BYTES &&
                    !f.absolutePath.contains("/.git/") && !f.absolutePath.contains("/node_modules/")
                ) {
                    sourceFiles.putIfAbsent(f.name, f)
                }
            }
        }
        if (lockdownBackup) {
            val projectsDir = File(appFilesRoot, "home/projects")
            if (projectsDir.exists() && projectsDir.isDirectory) {
                projectsDir.walkTopDown()
                    .maxDepth(3)
                    .onEnter { d -> d.name != ".git" && d.name != "node_modules" && d.name != "build" && d.name != "antigem-study" }
                    .filter { it.isFile && it.length() <= MAX_SINGLE_FILE_BYTES }
                    .take(60)
                    .forEach { f -> sourceFiles.putIfAbsent("proj_${f.name}", f) }
            }
        }

        val directResult = runCatching {
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val archiveDir = File(downloads, "StudyGem_Archive/$folderName").apply { mkdirs() }
            File(archiveDir, "transcript.md").writeText(transcript)
            var copied = 0
            if (sourceFiles.isNotEmpty()) {
                val filesDir = File(archiveDir, "files").apply { mkdirs() }
                sourceFiles.forEach { (name, src) ->
                    runCatching {
                        val safeName = name.replace(Regex("[^a-zA-Z0-9._-]+"), "_").ifBlank { src.name }
                        src.copyTo(File(filesDir, safeName), overwrite = true)
                        copied++
                    }.onFailure { Log.w(TAG, "Could not copy ${src.path}", it) }
                }
            }
            ArchiveOutcome("Downloads/StudyGem_Archive/$folderName", copied, true)
        }
        if (directResult.isSuccess) return@runCatching directResult.getOrThrow()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val relPath = "${Environment.DIRECTORY_DOWNLOADS}/StudyGem_Archive/$folderName"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "transcript.md")
                put(MediaStore.Downloads.MIME_TYPE, "text/markdown")
                put(MediaStore.Downloads.RELATIVE_PATH, relPath)
            }
            val uri: Uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed creating archive file in Downloads")
            resolver.openOutputStream(uri)?.use { it.write(transcript.toByteArray(Charsets.UTF_8)) }
                ?: error("Failed writing transcript to Downloads")

            var copied = 0
            sourceFiles.forEach { (name, src) ->
                runCatching {
                    val safeName = name.replace(Regex("[^a-zA-Z0-9._-]+"), "_").ifBlank { src.name }
                    val fv = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                        put(MediaStore.Downloads.RELATIVE_PATH, "$relPath/files")
                    }
                    resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, fv)?.let { outUri ->
                        resolver.openOutputStream(outUri)?.use { out ->
                            src.inputStream().use { inp -> inp.copyTo(out) }
                        }
                        copied++
                    }
                }.onFailure { Log.w(TAG, "MediaStore copy failed for ${src.path}", it) }
            }
            return@runCatching ArchiveOutcome(relPath, copied, true)
        }

        val fallbackDir = File(context.applicationContext.filesDir, "StudyGem_Archive/$folderName").apply { mkdirs() }
        File(fallbackDir, "transcript.md").writeText(transcript)
        ArchiveOutcome(fallbackDir.absolutePath, 0, true)
    }

    private fun persistLocked() {
        val o = JSONObject()
        chatStarts.forEach { (k, v) -> o.put(k, v) }
        sp?.edit()
            ?.putString(KEY_CHAT_STARTS, o.toString())
            ?.putLong(KEY_SESSION_START, continuousSessionStartMs)
            ?.putLong(KEY_LAST_ACTIVITY, lastActivityMs)
            ?.putLong(KEY_LAST_WALL, lastWallSeenMs)
            ?.putInt(KEY_VIOLATIONS, violationCount)
            ?.putInt(KEY_LOCKOUT_COUNT, lockoutCount)
            ?.putInt(KEY_CLEAN_STUDY_MIN, cleanStudyMinutes)
            ?.putBoolean(KEY_PROBATION_ACTIVE, probationActive)
            ?.putLong(KEY_PROBATION_START_WALL, probationStartWallMs)
            ?.putLong(KEY_PROBATION_START_MONO, probationStartMonoMs)
            ?.putBoolean(KEY_CHATS_LOCKED, chatsLocked)
            ?.putLong(KEY_LOCKED_UNTIL_WALL, lockedUntilWallMs)
            ?.putLong(KEY_LOCKED_REMAINING_MS, lockRemainingMonotonicMs)
            ?.putString(KEY_LOCK_REASON, lockReason)
            ?.putString(KEY_LOCK_BACKUP, lockBackupLocation)
            ?.apply()
    }
}
