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
import java.util.UUID

enum class ChapterStatus(val id: String, val label: String) {
    NOT_STARTED("not_started", "Not Started"),
    LEARNING("learning", "Learning"),
    PRACTICED("practiced", "Practiced"),
    MASTERED("mastered", "Mastered"),
    REVISION_DUE("revision_due", "Revision Due");

    fun next(): ChapterStatus = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromId(id: String?): ChapterStatus = entries.firstOrNull { it.id == id } ?: NOT_STARTED
    }
}

enum class ReviewRating { AGAIN, HARD, GOOD, EASY }

data class Flashcard(
    val id: String = studyId(),
    val deck: String,
    val front: String,
    val back: String,
    val ease: Double = 2.5,
    val intervalDays: Int = 0,
    val reps: Int = 0,
    val nextReviewAt: Long = 0L,
    val lastReviewedAt: Long = 0L
) {
    fun isDue(now: Long = System.currentTimeMillis()): Boolean = nextReviewAt <= now
}

data class McqQuestion(
    val id: String = studyId(),
    val subject: String,
    val topic: String,
    val question: String,
    val options: List<String>,
    val correctIndex: Int,
    val explanation: String = ""
)

data class QuizAttempt(
    val id: String = studyId(),
    val subject: String,
    val topic: String,
    val total: Int,
    val correct: Int,
    val wrong: Int,
    val skipped: Int,
    val score: Int,
    val maxScore: Int,
    val negativeMarking: Boolean,
    val timestamp: Long = System.currentTimeMillis()
)

data class MistakeEntry(
    val id: String = studyId(),
    val questionId: String,
    val subject: String,
    val topic: String,
    val question: String,
    val chosenText: String,
    val correctText: String,
    val explanation: String,
    val reasonTag: String = "Conceptual",
    val timestamp: Long = System.currentTimeMillis(),
    val resolved: Boolean = false
)

data class SyllabusChapter(
    val id: String = studyId(),
    val exam: String,
    val subject: String,
    val name: String,
    val status: ChapterStatus = ChapterStatus.NOT_STARTED,
    val revisionCount: Int = 0,
    val lastStudiedAt: Long = 0L
)

data class PdfBookmark(
    val id: String = studyId(),
    val uriOrPath: String,
    val title: String,
    val page: Int,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

data class StudyData(
    val flashcards: List<Flashcard> = emptyList(),
    val mcqs: List<McqQuestion> = emptyList(),
    val quizAttempts: List<QuizAttempt> = emptyList(),
    val mistakes: List<MistakeEntry> = emptyList(),
    val chapters: List<SyllabusChapter> = emptyList(),
    val pdfBookmarks: List<PdfBookmark> = emptyList(),
    val lastReadPages: Map<String, Int> = emptyMap()
)

private fun studyId(): String = UUID.randomUUID().toString().replace("-", "").take(12)

/**
 * Local JSON store for StudyGem flashcards (SM-2 spaced repetition), MCQ bank, quiz attempts,
 * mistake log, exam syllabus chapters, and PDF bookmarks/reading progress.
 */
object StudyRepository {
    private const val TAG = "StudyRepository"
    private const val SAVE_DELAY_MS = 350L
    private const val DAY_MS = 86_400_000L

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _data = MutableStateFlow(StudyData())
    val data: StateFlow<StudyData> = _data.asStateFlow()

    @Volatile
    private var file: File? = null
    private var saveJob: Job? = null

    fun init(context: Context) {
        if (file != null) return
        synchronized(lock) {
            if (file != null) return
            val dir = File(context.applicationContext.filesDir, "study").apply { mkdirs() }
            val f = File(dir, "study_data.json")
            val loaded = runCatching { if (f.exists()) parse(f.readText()) else StudyData() }
                .onFailure { Log.w(TAG, "Failed reading study_data.json, starting fresh", it) }
                .getOrDefault(StudyData())
            _data.value = if (loaded.chapters.isEmpty()) loaded.copy(chapters = defaultChapters()) else loaded
            file = f
            if (loaded.chapters.isEmpty()) scheduleSave()
        }
    }

    /** Re-reads study_data.json from disk after a cloud sync pull so live UI updates immediately. */
    fun reloadFromDisk(context: Context) {
        synchronized(lock) {
            val dir = File(context.applicationContext.filesDir, "study").apply { mkdirs() }
            val f = File(dir, "study_data.json")
            file = f
            if (f.exists()) {
                runCatching { parse(f.readText()) }
                    .onSuccess { loaded ->
                        _data.value = if (loaded.chapters.isEmpty()) loaded.copy(chapters = defaultChapters()) else loaded
                    }
                    .onFailure { Log.w(TAG, "Failed reloading study_data.json", it) }
            }
        }
    }

    /**
     * Smart-merges a remote study_data.json payload with local data by id, keeping the newer
     * review/study/attempt timestamp instead of blindly overwriting offline progress.
     */
    fun mergeFromJson(context: Context, remoteJson: String): Int {
        val remote = runCatching { parse(remoteJson) }.getOrElse {
            Log.w(TAG, "Failed parsing remote study_data.json for merge", it)
            return 0
        }
        var changed = 0
        val mergedSnapshot: StudyData
        val target: File
        synchronized(lock) {
            val dir = File(context.applicationContext.filesDir, "study").apply { mkdirs() }
            target = File(dir, "study_data.json")
            file = target
            val local = _data.value

            val cardMap = local.flashcards.associateBy { it.id }.toMutableMap()
            remote.flashcards.forEach { r ->
                val l = cardMap[r.id]
                if (l == null || r.lastReviewedAt > l.lastReviewedAt) {
                    cardMap[r.id] = r; changed++
                }
            }

            val mcqMap = local.mcqs.associateBy { it.id }.toMutableMap()
            remote.mcqs.forEach { r ->
                if (!mcqMap.containsKey(r.id)) {
                    mcqMap[r.id] = r; changed++
                }
            }

            val attemptMap = local.quizAttempts.associateBy { it.id }.toMutableMap()
            remote.quizAttempts.forEach { r ->
                val l = attemptMap[r.id]
                if (l == null || r.timestamp > l.timestamp) {
                    attemptMap[r.id] = r; changed++
                }
            }

            val mistakeMap = local.mistakes.associateBy { it.id }.toMutableMap()
            remote.mistakes.forEach { r ->
                val l = mistakeMap[r.id]
                if (l == null || r.timestamp > l.timestamp) {
                    mistakeMap[r.id] = r; changed++
                }
            }

            val chapterMap = local.chapters.associateBy { it.id }.toMutableMap()
            remote.chapters.forEach { r ->
                val l = chapterMap[r.id]
                if (l == null || r.lastStudiedAt > l.lastStudiedAt || (r.lastStudiedAt == l.lastStudiedAt && r.revisionCount > l.revisionCount)) {
                    chapterMap[r.id] = r; changed++
                }
            }

            val bmMap = local.pdfBookmarks.associateBy { it.id }.toMutableMap()
            remote.pdfBookmarks.forEach { r ->
                val l = bmMap[r.id]
                if (l == null || r.createdAt > l.createdAt) {
                    bmMap[r.id] = r; changed++
                }
            }

            val pageMap = local.lastReadPages.toMutableMap()
            remote.lastReadPages.forEach { (k, v) ->
                val existing = pageMap[k]
                if (existing == null || v > existing) {
                    pageMap[k] = v; changed++
                }
            }

            mergedSnapshot = StudyData(
                flashcards = cardMap.values.toList(),
                mcqs = mcqMap.values.toList(),
                quizAttempts = attemptMap.values.sortedByDescending { it.timestamp },
                mistakes = mistakeMap.values.sortedByDescending { it.timestamp },
                chapters = if (chapterMap.isEmpty()) defaultChapters() else chapterMap.values.toList(),
                pdfBookmarks = bmMap.values.sortedByDescending { it.createdAt },
                lastReadPages = pageMap
            )
            _data.value = mergedSnapshot
        }
        runCatching {
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(serialize(mergedSnapshot).toString())
            if (!tmp.renameTo(target)) {
                target.writeText(tmp.readText())
                tmp.delete()
            }
        }.onFailure { Log.e(TAG, "Failed saving merged study_data.json", it) }
        return changed
    }

    // ------------------------------------------------------------ flashcards (SM-2)

    fun addFlashcard(deck: String, front: String, back: String): Flashcard {
        val card = Flashcard(deck = deck.trim().ifBlank { "General" }, front = front.trim(), back = back.trim())
        mutate { it.copy(flashcards = it.flashcards + card) }
        return card
    }

    fun deleteFlashcard(id: String) {
        mutate { it.copy(flashcards = it.flashcards.filterNot { c -> c.id == id }) }
    }

    fun reviewFlashcard(id: String, rating: ReviewRating) {
        val now = System.currentTimeMillis()
        mutate { d ->
            d.copy(flashcards = d.flashcards.map { c ->
                if (c.id != id) c else applySm2(c, rating, now)
            })
        }
    }

    private fun applySm2(card: Flashcard, rating: ReviewRating, now: Long): Flashcard {
        return when (rating) {
            ReviewRating.AGAIN -> card.copy(
                reps = 0,
                intervalDays = 0,
                ease = (card.ease - 0.2).coerceAtLeast(1.3),
                nextReviewAt = now + 10 * 60_000L, // 10 minutes
                lastReviewedAt = now
            )
            ReviewRating.HARD -> {
                val interval = if (card.intervalDays <= 0) 1 else (card.intervalDays * 1.2).toInt().coerceAtLeast(1)
                card.copy(
                    reps = card.reps + 1,
                    intervalDays = interval,
                    ease = (card.ease - 0.15).coerceAtLeast(1.3),
                    nextReviewAt = now + interval * DAY_MS,
                    lastReviewedAt = now
                )
            }
            ReviewRating.GOOD -> {
                val interval = when (card.reps) {
                    0 -> 1
                    1 -> 6
                    else -> (card.intervalDays * card.ease).toInt().coerceAtLeast(1)
                }
                card.copy(
                    reps = card.reps + 1,
                    intervalDays = interval,
                    nextReviewAt = now + interval * DAY_MS,
                    lastReviewedAt = now
                )
            }
            ReviewRating.EASY -> {
                val interval = when (card.reps) {
                    0 -> 4
                    1 -> 10
                    else -> (card.intervalDays * card.ease * 1.3).toInt().coerceAtLeast(2)
                }
                card.copy(
                    reps = card.reps + 1,
                    intervalDays = interval,
                    ease = (card.ease + 0.15).coerceAtMost(3.2),
                    nextReviewAt = now + interval * DAY_MS,
                    lastReviewedAt = now
                )
            }
        }
    }

    fun importFlashcardsJson(raw: String): Result<Int> = runCatching {
        val cleaned = extractJsonArray(raw)
        val arr = JSONArray(cleaned)
        val added = mutableListOf<Flashcard>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val front = o.optString("front").trim()
            val back = o.optString("back").trim()
            if (front.isNotEmpty() && back.isNotEmpty()) {
                added += Flashcard(
                    deck = o.optString("deck").trim().ifBlank { "Imported" },
                    front = front,
                    back = back
                )
            }
        }
        require(added.isNotEmpty()) { "No valid flashcards found. Expected JSON array with front & back." }
        mutate { it.copy(flashcards = it.flashcards + added) }
        added.size
    }

    // ------------------------------------------------------------ MCQs, Quizzes & Mistakes

    fun addMcq(subject: String, topic: String, question: String, options: List<String>, correctIndex: Int, explanation: String): McqQuestion {
        val q = McqQuestion(
            subject = subject.trim().ifBlank { "General" },
            topic = topic.trim().ifBlank { "Practice" },
            question = question.trim(),
            options = options.map { it.trim() },
            correctIndex = correctIndex.coerceIn(0, (options.size - 1).coerceAtLeast(0)),
            explanation = explanation.trim()
        )
        mutate { it.copy(mcqs = it.mcqs + q) }
        return q
    }

    fun deleteMcq(id: String) {
        mutate { it.copy(mcqs = it.mcqs.filterNot { q -> q.id == id }) }
    }

    fun importMcqsJson(raw: String): Result<Int> = runCatching {
        val cleaned = extractJsonArray(raw)
        val arr = JSONArray(cleaned)
        val added = mutableListOf<McqQuestion>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val question = o.optString("question").trim()
            val optsArr = o.optJSONArray("options") ?: continue
            val opts = (0 until optsArr.length()).map { optsArr.getString(it).trim() }.filter { it.isNotEmpty() }
            if (question.isNotEmpty() && opts.size >= 2) {
                added += McqQuestion(
                    subject = o.optString("subject").trim().ifBlank { "General" },
                    topic = o.optString("topic").trim().ifBlank { "Imported" },
                    question = question,
                    options = opts,
                    correctIndex = o.optInt("correctIndex", 0).coerceIn(0, opts.lastIndex),
                    explanation = o.optString("explanation").trim()
                )
            }
        }
        require(added.isNotEmpty()) { "No valid MCQs found. Expected JSON array with question, options & correctIndex." }
        mutate { it.copy(mcqs = it.mcqs + added) }
        added.size
    }

    fun recordQuizAttempt(
        questions: List<McqQuestion>,
        answers: Map<String, Int>,
        negativeMarking: Boolean
    ): QuizAttempt {
        var correct = 0
        var wrong = 0
        var skipped = 0
        val newMistakes = mutableListOf<MistakeEntry>()
        questions.forEach { q ->
            val ans = answers[q.id]
            when {
                ans == null -> skipped++
                ans == q.correctIndex -> correct++
                else -> {
                    wrong++
                    newMistakes += MistakeEntry(
                        questionId = q.id,
                        subject = q.subject,
                        topic = q.topic,
                        question = q.question,
                        chosenText = q.options.getOrElse(ans) { "Option ${ans + 1}" },
                        correctText = q.options.getOrElse(q.correctIndex) { "Option ${q.correctIndex + 1}" },
                        explanation = q.explanation
                    )
                }
            }
        }
        val score = if (negativeMarking) correct * 4 - wrong else correct
        val maxScore = if (negativeMarking) questions.size * 4 else questions.size
        val attempt = QuizAttempt(
            subject = questions.firstOrNull()?.subject ?: "Mixed",
            topic = questions.map { it.topic }.distinct().take(2).joinToString(", ").ifBlank { "Quiz" },
            total = questions.size,
            correct = correct,
            wrong = wrong,
            skipped = skipped,
            score = score,
            maxScore = maxScore,
            negativeMarking = negativeMarking
        )
        val newCards = mutableListOf<Flashcard>()
        val existingFronts = _data.value.flashcards.map { it.front.trim().lowercase() }.toMutableSet()
        newMistakes.forEach { m ->
            val card = mistakeToFlashcard(m)
            if (existingFronts.add(card.front.trim().lowercase())) {
                newCards += card
            }
            WhileThinkingStore.addMistakeTrap(m.subject, m.topic, m.question, m.correctText)
        }
        mutate { d ->
            d.copy(
                flashcards = d.flashcards + newCards,
                quizAttempts = listOf(attempt) + d.quizAttempts.take(199),
                mistakes = (newMistakes + d.mistakes).take(300)
            )
        }
        return attempt
    }

    /** Logs a mistake from PYQ Mock Test Mode and auto-syncs it to a spaced-repetition flashcard. */
    fun addMistakeAndSyncCard(
        questionId: String,
        subject: String,
        topic: String,
        question: String,
        chosenText: String,
        correctText: String,
        explanation: String,
        reasonTag: String = "Conceptual"
    ) {
        val m = MistakeEntry(
            questionId = questionId,
            subject = subject.ifBlank { "General" },
            topic = topic.ifBlank { "Mock Test" },
            question = question,
            chosenText = chosenText,
            correctText = correctText,
            explanation = explanation,
            reasonTag = reasonTag
        )
        WhileThinkingStore.addMistakeTrap(m.subject, m.topic, m.question, m.correctText)
        mutate { d ->
            val card = mistakeToFlashcard(m)
            val alreadyExists = d.flashcards.any { it.front.equals(card.front, ignoreCase = true) }
            d.copy(
                flashcards = if (alreadyExists) d.flashcards else d.flashcards + card,
                mistakes = (listOf(m) + d.mistakes).take(300)
            )
        }
    }

    fun updateMistakeTag(id: String, tag: String) {
        mutate { d ->
            d.copy(mistakes = d.mistakes.map { if (it.id == id) it.copy(reasonTag = tag) else it })
        }
    }

    /** Syncs any existing mistakes that don't yet have a matching spaced-repetition flashcard. */
    fun syncMistakesToFlashcards(): Int {
        var added = 0
        mutate { d ->
            val fronts = d.flashcards.map { it.front.trim().lowercase() }.toMutableSet()
            val toAdd = mutableListOf<Flashcard>()
            d.mistakes.filterNot { it.resolved }.forEach { m ->
                val card = mistakeToFlashcard(m)
                if (fronts.add(card.front.trim().lowercase())) {
                    toAdd += card
                }
            }
            added = toAdd.size
            d.copy(flashcards = d.flashcards + toAdd)
        }
        return added
    }

    private fun mistakeToFlashcard(m: MistakeEntry): Flashcard {
        val back = buildString {
            append("**Correct:** ${m.correctText}")
            if (m.explanation.isNotBlank()) append("\n\n${m.explanation}")
            append("\n\n*Tag: ${m.reasonTag} • Your mistake: ${m.chosenText}*")
        }
        return Flashcard(
            deck = "Mistakes — ${m.subject}",
            front = "[${m.topic}] ${m.question}",
            back = back
        )
    }

    /** Detects whether raw text (e.g., an AI chat reply) contains importable flashcard/MCQ JSON arrays. */
    fun detectImportableCounts(raw: String): Pair<Int, Int> {
        if (!raw.contains('[') || !raw.contains('{')) return 0 to 0
        val candidate = runCatching { extractJsonArray(raw) }.getOrNull() ?: return 0 to 0
        val arr = runCatching { JSONArray(candidate) }.getOrNull() ?: return 0 to 0
        var flashcards = 0
        var mcqs = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("front").isNotBlank() && o.optString("back").isNotBlank()) flashcards++
            if (o.optString("question").isNotBlank() && (o.optJSONArray("options")?.length() ?: 0) >= 2) mcqs++
        }
        return flashcards to mcqs
    }

    fun toggleMistakeResolved(id: String) {
        mutate { d ->
            d.copy(mistakes = d.mistakes.map { if (it.id == id) it.copy(resolved = !it.resolved) else it })
        }
    }

    fun deleteMistake(id: String) {
        mutate { d -> d.copy(mistakes = d.mistakes.filterNot { it.id == id }) }
    }

    // ------------------------------------------------------------ Syllabus Chapters

    fun addChapter(exam: String, subject: String, name: String): SyllabusChapter {
        val ch = SyllabusChapter(exam = exam, subject = subject.trim(), name = name.trim())
        mutate { it.copy(chapters = it.chapters + ch) }
        return ch
    }

    fun cycleChapterStatus(id: String) {
        val now = System.currentTimeMillis()
        mutate { d ->
            d.copy(chapters = d.chapters.map { ch ->
                if (ch.id != id) ch else {
                    val next = ch.status.next()
                    val bumped = if (next == ChapterStatus.MASTERED || ch.status == ChapterStatus.REVISION_DUE) ch.revisionCount + 1 else ch.revisionCount
                    ch.copy(status = next, revisionCount = bumped, lastStudiedAt = now)
                }
            })
        }
    }

    fun setChapterStatus(id: String, status: ChapterStatus) {
        val now = System.currentTimeMillis()
        mutate { d ->
            d.copy(chapters = d.chapters.map { ch ->
                if (ch.id != id) ch else ch.copy(status = status, lastStudiedAt = now)
            })
        }
    }

    fun incrementRevision(id: String) {
        val now = System.currentTimeMillis()
        mutate { d ->
            d.copy(chapters = d.chapters.map { ch ->
                if (ch.id != id) ch else ch.copy(revisionCount = ch.revisionCount + 1, lastStudiedAt = now)
            })
        }
    }

    fun deleteChapter(id: String) {
        mutate { d -> d.copy(chapters = d.chapters.filterNot { it.id == id }) }
    }

    // ------------------------------------------------------------ PDF Reader State

    fun saveLastReadPage(uriOrPath: String, page: Int) {
        if (uriOrPath.isBlank()) return
        mutate { d ->
            d.copy(lastReadPages = d.lastReadPages + (uriOrPath to page.coerceAtLeast(0)))
        }
    }

    fun addPdfBookmark(uriOrPath: String, title: String, page: Int, note: String = "") {
        val bm = PdfBookmark(uriOrPath = uriOrPath, title = title.trim().ifBlank { "Document" }, page = page, note = note.trim())
        mutate { d -> d.copy(pdfBookmarks = listOf(bm) + d.pdfBookmarks.filterNot { it.uriOrPath == uriOrPath && it.page == page }) }
    }

    fun deletePdfBookmark(id: String) {
        mutate { d -> d.copy(pdfBookmarks = d.pdfBookmarks.filterNot { it.id == id }) }
    }

    // ------------------------------------------------------------ helpers

    private fun extractJsonArray(raw: String): String {
        val fenced = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1)
        val candidate = (fenced ?: raw).trim()
        val start = candidate.indexOf('[')
        val end = candidate.lastIndexOf(']')
        require(start >= 0 && end > start) { "No JSON array ([...]) found in input." }
        return candidate.substring(start, end + 1)
    }

    private fun mutate(change: (StudyData) -> StudyData) {
        synchronized(lock) {
            _data.value = change(_data.value)
        }
        scheduleSave()
    }

    private fun scheduleSave() {
        val target = file ?: return
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(SAVE_DELAY_MS)
            runCatching {
                val snapshot = synchronized(lock) { _data.value }
                val tmp = File(target.parentFile, "${target.name}.tmp")
                tmp.writeText(serialize(snapshot).toString())
                if (!tmp.renameTo(target)) {
                    target.writeText(tmp.readText())
                    tmp.delete()
                }
            }.onFailure { Log.e(TAG, "Failed saving study_data.json", it) }
        }
    }

    private fun serialize(d: StudyData): JSONObject = JSONObject().apply {
        put("flashcards", JSONArray().apply {
            d.flashcards.forEach { c ->
                put(JSONObject().apply {
                    put("id", c.id); put("deck", c.deck); put("front", c.front); put("back", c.back)
                    put("ease", c.ease); put("intervalDays", c.intervalDays); put("reps", c.reps)
                    put("nextReviewAt", c.nextReviewAt); put("lastReviewedAt", c.lastReviewedAt)
                })
            }
        })
        put("mcqs", JSONArray().apply {
            d.mcqs.forEach { q ->
                put(JSONObject().apply {
                    put("id", q.id); put("subject", q.subject); put("topic", q.topic)
                    put("question", q.question); put("options", JSONArray(q.options))
                    put("correctIndex", q.correctIndex); put("explanation", q.explanation)
                })
            }
        })
        put("quizAttempts", JSONArray().apply {
            d.quizAttempts.forEach { a ->
                put(JSONObject().apply {
                    put("id", a.id); put("subject", a.subject); put("topic", a.topic)
                    put("total", a.total); put("correct", a.correct); put("wrong", a.wrong)
                    put("skipped", a.skipped); put("score", a.score); put("maxScore", a.maxScore)
                    put("negativeMarking", a.negativeMarking); put("timestamp", a.timestamp)
                })
            }
        })
        put("mistakes", JSONArray().apply {
            d.mistakes.forEach { m ->
                put(JSONObject().apply {
                    put("id", m.id); put("questionId", m.questionId); put("subject", m.subject)
                    put("topic", m.topic); put("question", m.question); put("chosenText", m.chosenText)
                    put("correctText", m.correctText); put("explanation", m.explanation)
                    put("reasonTag", m.reasonTag)
                    put("timestamp", m.timestamp); put("resolved", m.resolved)
                })
            }
        })
        put("chapters", JSONArray().apply {
            d.chapters.forEach { ch ->
                put(JSONObject().apply {
                    put("id", ch.id); put("exam", ch.exam); put("subject", ch.subject)
                    put("name", ch.name); put("status", ch.status.id)
                    put("revisionCount", ch.revisionCount); put("lastStudiedAt", ch.lastStudiedAt)
                })
            }
        })
        put("pdfBookmarks", JSONArray().apply {
            d.pdfBookmarks.forEach { bm ->
                put(JSONObject().apply {
                    put("id", bm.id); put("uriOrPath", bm.uriOrPath); put("title", bm.title)
                    put("page", bm.page); put("note", bm.note); put("createdAt", bm.createdAt)
                })
            }
        })
        put("lastReadPages", JSONObject().apply {
            d.lastReadPages.forEach { (k, v) -> put(k, v) }
        })
    }

    private fun parse(text: String): StudyData {
        val o = JSONObject(text)
        val flashcards = o.optJSONArray("flashcards")?.let { arr ->
            (0 until arr.length()).map { i ->
                val c = arr.getJSONObject(i)
                Flashcard(
                    id = c.optString("id", studyId()),
                    deck = c.optString("deck", "General"),
                    front = c.optString("front"),
                    back = c.optString("back"),
                    ease = c.optDouble("ease", 2.5),
                    intervalDays = c.optInt("intervalDays", 0),
                    reps = c.optInt("reps", 0),
                    nextReviewAt = c.optLong("nextReviewAt", 0L),
                    lastReviewedAt = c.optLong("lastReviewedAt", 0L)
                )
            }
        }.orEmpty()
        val mcqs = o.optJSONArray("mcqs")?.let { arr ->
            (0 until arr.length()).map { i ->
                val q = arr.getJSONObject(i)
                val opts = q.optJSONArray("options")?.let { oa ->
                    (0 until oa.length()).map { oa.getString(it) }
                }.orEmpty()
                McqQuestion(
                    id = q.optString("id", studyId()),
                    subject = q.optString("subject", "General"),
                    topic = q.optString("topic", "Practice"),
                    question = q.optString("question"),
                    options = opts,
                    correctIndex = q.optInt("correctIndex", 0),
                    explanation = q.optString("explanation")
                )
            }
        }.orEmpty()
        val attempts = o.optJSONArray("quizAttempts")?.let { arr ->
            (0 until arr.length()).map { i ->
                val a = arr.getJSONObject(i)
                QuizAttempt(
                    id = a.optString("id", studyId()),
                    subject = a.optString("subject"),
                    topic = a.optString("topic"),
                    total = a.optInt("total"),
                    correct = a.optInt("correct"),
                    wrong = a.optInt("wrong"),
                    skipped = a.optInt("skipped"),
                    score = a.optInt("score"),
                    maxScore = a.optInt("maxScore"),
                    negativeMarking = a.optBoolean("negativeMarking"),
                    timestamp = a.optLong("timestamp")
                )
            }
        }.orEmpty()
        val mistakes = o.optJSONArray("mistakes")?.let { arr ->
            (0 until arr.length()).map { i ->
                val m = arr.getJSONObject(i)
                MistakeEntry(
                    id = m.optString("id", studyId()),
                    questionId = m.optString("questionId"),
                    subject = m.optString("subject"),
                    topic = m.optString("topic"),
                    question = m.optString("question"),
                    chosenText = m.optString("chosenText"),
                    correctText = m.optString("correctText"),
                    explanation = m.optString("explanation"),
                    reasonTag = m.optString("reasonTag", "Conceptual").ifBlank { "Conceptual" },
                    timestamp = m.optLong("timestamp"),
                    resolved = m.optBoolean("resolved")
                )
            }
        }.orEmpty()
        val chapters = o.optJSONArray("chapters")?.let { arr ->
            (0 until arr.length()).map { i ->
                val ch = arr.getJSONObject(i)
                SyllabusChapter(
                    id = ch.optString("id", studyId()),
                    exam = ch.optString("exam", ExamMode.JEE.id),
                    subject = ch.optString("subject"),
                    name = ch.optString("name"),
                    status = ChapterStatus.fromId(ch.optString("status")),
                    revisionCount = ch.optInt("revisionCount"),
                    lastStudiedAt = ch.optLong("lastStudiedAt")
                )
            }
        }.orEmpty()
        val bookmarks = o.optJSONArray("pdfBookmarks")?.let { arr ->
            (0 until arr.length()).map { i ->
                val bm = arr.getJSONObject(i)
                PdfBookmark(
                    id = bm.optString("id", studyId()),
                    uriOrPath = bm.optString("uriOrPath"),
                    title = bm.optString("title"),
                    page = bm.optInt("page"),
                    note = bm.optString("note"),
                    createdAt = bm.optLong("createdAt")
                )
            }
        }.orEmpty()
        val lastPages = mutableMapOf<String, Int>()
        o.optJSONObject("lastReadPages")?.let { lp ->
            lp.keys().forEach { k -> lastPages[k] = lp.optInt(k, 0) }
        }
        return StudyData(flashcards, mcqs, attempts, mistakes, chapters, bookmarks, lastPages)
    }

    private fun defaultChapters(): List<SyllabusChapter> {
        fun list(exam: String, subject: String, names: List<String>) =
            names.map { SyllabusChapter(exam = exam, subject = subject, name = it) }
        return list("jee", "Physics", listOf("Kinematics", "Laws of Motion", "Work, Energy & Power", "Rotational Motion", "Electrostatics", "Current Electricity", "Magnetism & EMI", "Optics", "Modern Physics")) +
            list("jee", "Chemistry", listOf("Mole Concept", "Atomic Structure", "Chemical Bonding", "Thermodynamics", "Chemical Equilibrium", "GOC & Isomerism", "Hydrocarbons", "Electrochemistry", "Coordination Compounds")) +
            list("jee", "Mathematics", listOf("Quadratic Equations", "Sequences & Series", "Trigonometry", "Straight Lines & Circles", "Limits & Continuity", "Differentiation & AOD", "Integration", "Vectors & 3D", "Probability & Matrices")) +
            list("neet", "Biology", listOf("Cell: Unit of Life", "Biomolecules", "Human Physiology", "Genetics & Inheritance", "Molecular Basis of Inheritance", "Plant Physiology", "Biotechnology", "Ecology & Environment")) +
            list("neet", "Physics", listOf("Mechanics", "Gravitation & SHM", "Thermodynamics", "Electrostatics & Current", "Optics", "Modern Physics")) +
            list("neet", "Chemistry", listOf("Physical Chemistry Basics", "Chemical Bonding", "Organic Reaction Mechanisms", "Biomolecules & Polymers", "d & f Block Elements"))
    }
}
