package ai.antigem.ui.study

import ai.antigem.data.study.ExamEngineRepository
import ai.antigem.data.study.ExamModeKind
import ai.antigem.data.study.ExamProctorMonitor
import ai.antigem.data.study.ExamRecord
import ai.antigem.data.study.MockQuestion
import ai.antigem.data.study.MockQuestionState
import ai.antigem.data.study.MockQuestionType
import ai.antigem.data.study.PaletteStatus
import ai.antigem.data.study.ProctorEvent
import ai.antigem.data.study.StudyQuestionBank
import ai.antigem.data.study.StudyRepository
import ai.antigem.theme.ClaudeTerracotta
import ai.antigem.ui.components.MarkdownContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Full Motion-style 3-Mode Exam Engine (StudyGem v4):
 * - Mode 1 (AI Adaptive): Real interactive question screen! Checks each answer instantly,
 *   dynamically adapts difficulty/topic of the NEXT question based on your performance.
 * - Mode 2 (AI Standard): Full timed NTA-style paper with Subject Tabs, MCQ + Integer inputs,
 *   5-state Question Palette Grid, auto-submit at 00:00, grading + proctoring review + excuses.
 * - Mode 3 (Strict Proctored): Same full NTA paper with zero hints, mandatory timer,
 *   auto-submits at 00:00 OR immediately after 3 real app switches.
 */
@Composable
fun StudyExamModeScreen(
    onOpenTutorChat: (String) -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        ExamEngineRepository.init(context)
        StudyRepository.init(context)
    }

    val records by ExamEngineRepository.records.collectAsState()
    val studyData by StudyRepository.data.collectAsState()
    val proctorEvents by ExamProctorMonitor.events.collectAsState()

    var selectedMode by remember { mutableStateOf(ExamModeKind.AI_ADAPTIVE) }
    var examTrack by remember { mutableStateOf("JEE") }
    var subject by remember { mutableStateOf("Full Syllabus") }
    var durationMin by remember { mutableIntStateOf(30) }
    var questionCount by remember { mutableIntStateOf(10) }

    var activePaper by remember { mutableStateOf<List<MockQuestion>>(emptyList()) }
    var activeStates by remember { mutableStateOf<Map<String, MockQuestionState>>(emptyMap()) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var remainingSec by remember { mutableIntStateOf(0) }
    var inRunner by remember { mutableStateOf(false) }

    // Adaptive-mode tracking
    var adaptiveDifficulty by remember { mutableIntStateOf(2) }
    var adaptiveChecked by remember { mutableStateOf(false) }
    var adaptiveLastCorrect by remember { mutableStateOf<Boolean?>(null) }
    var adaptiveAnsweredCount by remember { mutableIntStateOf(0) }
    var adaptiveCorrectCount by remember { mutableIntStateOf(0) }
    var adaptiveWrongCount by remember { mutableIntStateOf(0) }
    var adaptiveUsedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var adaptiveTranscript by remember { mutableStateOf("") }

    var showPalette by remember { mutableStateOf(false) }
    var showSubmitDialog by remember { mutableStateOf(false) }
    var finishedRecord by remember { mutableStateOf<ExamRecord?>(null) }
    var finishedDetails by remember { mutableStateOf<List<ExamDetailItem>>(emptyList()) }
    var autoSubmitNotice by remember { mutableStateOf<String?>(null) }

    fun finishAndGrade(reasonNote: String = "") {
        val evs = ExamProctorMonitor.stopMonitoring()
        inRunner = false
        val trust = ExamProctorMonitor.trustScore(evs)

        val details = mutableListOf<ExamDetailItem>()
        var correct = 0
        var wrong = 0
        var skipped = 0
        val transcript = StringBuilder(reasonNote)

        activePaper.forEachIndexed { idx, q ->
            val st = activeStates[q.id] ?: MockQuestionState()
            val isInt = q.type == MockQuestionType.INTEGER
            val chosen = if (isInt) st.integerInput.trim().ifEmpty { null }
            else st.selectedOptionIndex?.let { q.options.getOrElse(it) { "Option ${it + 1}" } }
            val expected = if (isInt) q.integerAnswer else q.options.getOrElse(q.correctIndex) { "" }
            val isSkip = chosen == null
            val isOk = !isSkip && if (isInt) {
                chosen.equals(q.integerAnswer.trim(), true) ||
                    (chosen.toDoubleOrNull() != null && q.integerAnswer.toDoubleOrNull() != null &&
                        kotlin.math.abs(chosen.toDouble() - q.integerAnswer.toDouble()) < 1e-3)
            } else {
                st.selectedOptionIndex == q.correctIndex
            }
            when {
                isSkip -> skipped++
                isOk -> correct++
                else -> {
                    wrong++
                    StudyRepository.addMistakeAndSyncCard(
                        questionId = q.id,
                        subject = q.subject,
                        topic = q.topic,
                        question = q.question,
                        chosenText = chosen.orEmpty(),
                        correctText = expected,
                        explanation = q.explanation
                    )
                }
            }
            details += ExamDetailItem(q, chosen, expected, isOk, isSkip, st.timeSpentSeconds)
            transcript.append("Q${idx + 1} [${q.subject}]: ${if (isSkip) "Skipped" else if (isOk) "Correct" else "Wrong (got $chosen, ans $expected)"}\n")
        }

        val finalCorrect = if (selectedMode == ExamModeKind.AI_ADAPTIVE) adaptiveCorrectCount else correct
        val finalWrong = if (selectedMode == ExamModeKind.AI_ADAPTIVE) adaptiveWrongCount else wrong
        val finalSkipped = if (selectedMode == ExamModeKind.AI_ADAPTIVE) (activePaper.size - finalCorrect - finalWrong).coerceAtLeast(0) else skipped
        val maxScore = activePaper.size * 4
        val score = finalCorrect * 4 - finalWrong

        val rec = ExamRecord(
            title = "$examTrack ${subject.take(14)} (${selectedMode.label})",
            subject = if (subject == "Full Syllabus") examTrack else subject,
            mode = selectedMode,
            durationMinutes = durationMin,
            score = score,
            maxScore = maxScore,
            correct = finalCorrect,
            wrong = finalWrong,
            skipped = finalSkipped,
            trustScore = trust,
            proctorEvents = evs,
            conversationTranscript = if (selectedMode == ExamModeKind.AI_ADAPTIVE) adaptiveTranscript else transcript.toString()
        )
        ExamEngineRepository.saveRecord(rec)
        finishedDetails = details
        finishedRecord = rec
    }

    fun startSelectedExam() {
        autoSubmitNotice = null
        finishedRecord = null
        finishedDetails = emptyList()
        val bankFromUser = studyData.mcqs.map { m ->
            MockQuestion(id = m.id, subject = m.subject, topic = m.topic, type = MockQuestionType.MCQ, question = m.question, options = m.options, correctIndex = m.correctIndex, explanation = m.explanation)
        }
        val builtIn = StudyQuestionBank.forExam(examTrack, subject)
        val combined = (bankFromUser.filter { subject == "Full Syllabus" || it.subject.equals(subject, true) } + builtIn)
            .distinctBy { it.question.lowercase() }

        if (selectedMode == ExamModeKind.AI_ADAPTIVE) {
            adaptiveDifficulty = 2
            adaptiveChecked = false
            adaptiveLastCorrect = null
            adaptiveAnsweredCount = 0
            adaptiveCorrectCount = 0
            adaptiveWrongCount = 0
            adaptiveTranscript = ""
            val pool = StudyQuestionBank.allTagged(examTrack)
                .filter { subject == "Full Syllabus" || it.question.subject.equals(subject, true) }
                .ifEmpty { StudyQuestionBank.allTagged(examTrack) }
            val first = pool.firstOrNull { it.difficulty == 2 }?.question ?: pool.first().question
            adaptiveUsedIds = setOf(first.id)
            activePaper = listOf(first)
            activeStates = mapOf(first.id to MockQuestionState(status = PaletteStatus.NOT_ANSWERED))
        } else {
            val paper = combined.take(questionCount.coerceAtMost(combined.size))
            activePaper = paper
            val map = paper.associate { it.id to MockQuestionState(status = PaletteStatus.NOT_VISITED) }.toMutableMap()
            paper.firstOrNull()?.let { map[it.id] = MockQuestionState(status = PaletteStatus.NOT_ANSWERED) }
            activeStates = map
        }

        currentIndex = 0
        remainingSec = durationMin * 60
        inRunner = true
        ExamProctorMonitor.startMonitoring(
            strict = selectedMode == ExamModeKind.STRICT_PROCTORED,
            onStrictLimitHit = {
                autoSubmitNotice = "Strict Mode auto-submitted after 3 app switches!"
                finishAndGrade("AUTO-SUBMITTED: 3 app switches detected.\n")
            }
        )
    }

    // Bug #1 FIXED: Timer auto-submits automatically when remainingSec reaches 0!
    LaunchedEffect(inRunner) {
        if (!inRunner) return@LaunchedEffect
        while (inRunner) {
            delay(1000L)
            if (!inRunner) break
            val curQ = activePaper.getOrNull(currentIndex)
            if (curQ != null) {
                val qs = activeStates[curQ.id] ?: MockQuestionState()
                activeStates = activeStates + (curQ.id to qs.copy(timeSpentSeconds = qs.timeSpentSeconds + 1))
            }
            if (remainingSec <= 1) {
                remainingSec = 0
                autoSubmitNotice = "Time's up! Exam auto-submitted & graded."
                finishAndGrade("AUTO-SUBMITTED: Timer expired at 00:00.\n")
                break
            } else {
                remainingSec--
            }
        }
    }

    // RESULTS VIEW (with excuse input + AI deep review + solutions)
    if (finishedRecord != null) {
        ExamResultDashboard(
            record = finishedRecord!!,
            details = finishedDetails,
            notice = autoSubmitNotice,
            onDone = { finishedRecord = null; finishedDetails = emptyList() },
            onSendWithExcuse = { r, exc ->
                ExamEngineRepository.updateExcuseAndFeedback(r.id, exc)
                val report = ExamProctorMonitor.formatReportForAi(r.proctorEvents, exc)
                onOpenTutorChat(
                    "Review my completed **${r.title}** exam (${r.score}/${r.maxScore}, ✓${r.correct} ✗${r.wrong} –${r.skipped}).\n" +
                        "$report\n\nSummary:\n${r.conversationTranscript}\n\n" +
                        "Evaluate my excuse honestly and give me my top 3 improvement actions."
                )
            }
        )
        return
    }

    // LIVE MOTION-STYLE EXAM RUNNER (ALL 3 MODES!)
    if (inRunner && activePaper.isNotEmpty()) {
        val q = activePaper.getOrNull(currentIndex) ?: return
        val qs = activeStates[q.id] ?: MockQuestionState()
        val trust = ExamProctorMonitor.trustScore(proctorEvents)
        val subjects = remember(activePaper) { activePaper.map { it.subject }.distinct() }

        var localOpt by remember(q.id) { mutableStateOf(qs.selectedOptionIndex) }
        var localInt by remember(q.id) { mutableStateOf(qs.integerInput) }

        Column(modifier = Modifier.fillMaxSize()) {
            // Top exam bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { showSubmitDialog = true }) {
                    Icon(Icons.Outlined.Close, contentDescription = "Finish")
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        "${selectedMode.label} • Trust $trust",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = if (trust < 70) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "%02d:%02d".format(remainingSec / 60, remainingSec % 60),
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = if (remainingSec < 180) MaterialTheme.colorScheme.error else ClaudeTerracotta
                    )
                }
                if (selectedMode != ExamModeKind.AI_ADAPTIVE) {
                    IconButton(onClick = { showPalette = true }) {
                        Icon(Icons.Outlined.GridView, contentDescription = "Palette")
                    }
                }
                Button(
                    onClick = { showSubmitDialog = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Submit", fontSize = 12.sp) }
            }

            // Subject Tabs (Standard & Strict modes)
            if (selectedMode != ExamModeKind.AI_ADAPTIVE && subjects.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    subjects.forEach { s ->
                        FilterChip(
                            selected = q.subject == s,
                            onClick = {
                                val target = activePaper.indexOfFirst { it.subject == s }
                                if (target >= 0) {
                                    currentIndex = target
                                    val tq = activePaper[target]
                                    val tSt = activeStates[tq.id] ?: MockQuestionState()
                                    if (tSt.status == PaletteStatus.NOT_VISITED) {
                                        activeStates = activeStates + (tq.id to tSt.copy(status = PaletteStatus.NOT_ANSWERED))
                                    }
                                }
                            },
                            label = { Text(s, fontSize = 11.sp) }
                        )
                    }
                }
            }

            // Question Body
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (selectedMode == ExamModeKind.AI_ADAPTIVE)
                            "Q.${adaptiveAnsweredCount + 1} / $questionCount  (Diff: L$adaptiveDifficulty)"
                        else "Q.${currentIndex + 1} / ${activePaper.size}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(shape = RoundedCornerShape(8.dp), color = subjectColor(q.subject).copy(alpha = 0.14f)) {
                            Text(q.subject, fontSize = 10.sp, color = subjectColor(q.subject), fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
                        }
                        Surface(shape = RoundedCornerShape(8.dp), color = ClaudeTerracotta.copy(alpha = 0.14f)) {
                            Text("+4 / -1", fontSize = 10.sp, color = ClaudeTerracotta, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
                        }
                    }
                }

                MarkdownContent(content = q.question)

                if (q.type == MockQuestionType.INTEGER) {
                    OutlinedTextField(
                        value = localInt,
                        onValueChange = { if (!adaptiveChecked) localInt = it },
                        label = { Text("Enter Your Answer (Integer / Numerical)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    q.options.forEachIndexed { idx, opt ->
                        val chosen = localOpt == idx
                        val borderCol = when {
                            selectedMode == ExamModeKind.AI_ADAPTIVE && adaptiveChecked && idx == q.correctIndex -> Color(0xFF2E7D32)
                            selectedMode == ExamModeKind.AI_ADAPTIVE && adaptiveChecked && chosen && idx != q.correctIndex -> MaterialTheme.colorScheme.error
                            chosen -> ClaudeTerracotta
                            else -> MaterialTheme.colorScheme.outlineVariant
                        }
                        OutlinedCard(
                            modifier = Modifier.fillMaxWidth().clickable(enabled = !adaptiveChecked) { localOpt = idx },
                            border = BorderStroke(if (chosen || (adaptiveChecked && idx == q.correctIndex)) 2.dp else 1.dp, borderCol),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(
                                    modifier = Modifier.size(26.dp).clip(CircleShape).background(if (chosen) borderCol else MaterialTheme.colorScheme.surfaceVariant),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("${'A' + idx}", color = if (chosen) Color.White else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                                Text(opt, modifier = Modifier.weight(1f), fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
                            }
                        }
                    }
                }

                // Instant adaptive feedback inline (Mode 1 only!)
                if (selectedMode == ExamModeKind.AI_ADAPTIVE && adaptiveChecked && adaptiveLastCorrect != null) {
                    val ok = adaptiveLastCorrect == true
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = (if (ok) Color(0xFF2E7D32) else Color(0xFFD32F2F)).copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                if (ok) "Correct! Adapting next question to L${(adaptiveDifficulty + 1).coerceAtMost(3)}..."
                                else "Wrong — syncing to Flashcards & targeting ${q.topic} / L${(adaptiveDifficulty - 1).coerceAtLeast(1)}...",
                                fontWeight = FontWeight.Bold,
                                color = if (ok) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                                fontSize = 12.sp
                            )
                            if (q.explanation.isNotBlank()) MarkdownContent(content = q.explanation)
                        }
                    }
                }
            }

            // Action Footer
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selectedMode == ExamModeKind.AI_ADAPTIVE) {
                    Button(
                        enabled = (localOpt != null || localInt.isNotBlank()),
                        onClick = {
                            if (!adaptiveChecked) {
                                val isInt = q.type == MockQuestionType.INTEGER
                                val chosenText = if (isInt) localInt.trim() else localOpt?.let { q.options.getOrElse(it) { "" } }.orEmpty()
                                val expected = if (isInt) q.integerAnswer else q.options.getOrElse(q.correctIndex) { "" }
                                val ok = if (isInt) {
                                    chosenText.equals(q.integerAnswer.trim(), true) ||
                                        (chosenText.toDoubleOrNull() != null && q.integerAnswer.toDoubleOrNull() != null &&
                                            kotlin.math.abs(chosenText.toDouble() - q.integerAnswer.toDouble()) < 1e-3)
                                } else localOpt == q.correctIndex

                                adaptiveChecked = true
                                adaptiveLastCorrect = ok
                                adaptiveAnsweredCount++
                                if (ok) adaptiveCorrectCount++ else {
                                    adaptiveWrongCount++
                                    StudyRepository.addMistakeAndSyncCard(q.id, q.subject, q.topic, q.question, chosenText, expected, q.explanation)
                                }
                                adaptiveTranscript += "Q$adaptiveAnsweredCount [${q.subject}/${q.topic}] L$adaptiveDifficulty: ${if (ok) "Correct" else "Wrong ($chosenText vs $expected)"}\n"
                                activeStates = activeStates + (q.id to qs.copy(status = PaletteStatus.ANSWERED, selectedOptionIndex = localOpt, integerInput = localInt))
                                ExamProctorMonitor.onQuestionAnswered("Q$adaptiveAnsweredCount")
                            } else {
                                if (adaptiveAnsweredCount >= questionCount) {
                                    finishAndGrade()
                                } else {
                                    val nextDiff = if (adaptiveLastCorrect == true) (adaptiveDifficulty + 1).coerceAtMost(3) else (adaptiveDifficulty - 1).coerceAtLeast(1)
                                    val pool = StudyQuestionBank.allTagged(examTrack)
                                        .filter { subject == "Full Syllabus" || it.question.subject.equals(subject, true) }
                                        .ifEmpty { StudyQuestionBank.allTagged(examTrack) }
                                    val remaining = pool.filterNot { it.question.id in adaptiveUsedIds }
                                    val next = remaining.firstOrNull {
                                        if (adaptiveLastCorrect == false) it.question.subject == q.subject && it.difficulty <= nextDiff else it.difficulty == nextDiff
                                    }?.question ?: remaining.firstOrNull()?.question
                                    if (next == null) {
                                        finishAndGrade()
                                    } else {
                                        adaptiveDifficulty = nextDiff
                                        adaptiveChecked = false
                                        adaptiveLastCorrect = null
                                        adaptiveUsedIds = adaptiveUsedIds + next.id
                                        activePaper = activePaper + next
                                        activeStates = activeStates + (next.id to MockQuestionState(status = PaletteStatus.NOT_ANSWERED))
                                        currentIndex = activePaper.lastIndex
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (!adaptiveChecked) "Check Answer" else if (adaptiveAnsweredCount >= questionCount) "Finish Exam" else "Next Adaptive Question →")
                    }
                } else {
                    TextButton(onClick = {
                        localOpt = null; localInt = ""
                        activeStates = activeStates + (q.id to qs.copy(status = PaletteStatus.NOT_ANSWERED, selectedOptionIndex = null, integerInput = ""))
                    }) { Text("Clear", fontSize = 12.sp) }

                    OutlinedButton(
                        onClick = {
                            val hasAns = localOpt != null || localInt.isNotBlank()
                            val st = if (hasAns) PaletteStatus.ANSWERED_AND_MARKED else PaletteStatus.MARKED_FOR_REVIEW
                            activeStates = activeStates + (q.id to qs.copy(status = st, selectedOptionIndex = localOpt, integerInput = localInt))
                            if (currentIndex < activePaper.lastIndex) currentIndex++
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Mark Review", fontSize = 12.sp) }

                    Button(
                        onClick = {
                            val hasAns = localOpt != null || localInt.isNotBlank()
                            val st = if (hasAns) PaletteStatus.ANSWERED else PaletteStatus.NOT_ANSWERED
                            activeStates = activeStates + (q.id to qs.copy(status = st, selectedOptionIndex = localOpt, integerInput = localInt))
                            if (hasAns) ExamProctorMonitor.onQuestionAnswered("Q${currentIndex + 1}")
                            if (currentIndex < activePaper.lastIndex) {
                                currentIndex++
                                val nq = activePaper[currentIndex]
                                val ns = activeStates[nq.id] ?: MockQuestionState()
                                if (ns.status == PaletteStatus.NOT_VISITED) {
                                    activeStates = activeStates + (nq.id to ns.copy(status = PaletteStatus.NOT_ANSWERED))
                                }
                            } else {
                                showSubmitDialog = true
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text(if (currentIndex < activePaper.lastIndex) "Save & Next" else "Finish", fontSize = 12.sp) }
                }
            }
        }

        if (showPalette) {
            AlertDialog(
                onDismissRequest = { showPalette = false },
                title = { Text("Question Palette") },
                text = {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(5),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.heightIn(max = 260.dp)
                    ) {
                        itemsIndexed(activePaper) { idx, mq ->
                            val st = activeStates[mq.id]?.status ?: PaletteStatus.NOT_VISITED
                            val bg = when (st) {
                                PaletteStatus.ANSWERED -> Color(0xFF2E7D32)
                                PaletteStatus.NOT_ANSWERED -> Color(0xFFD32F2F)
                                PaletteStatus.MARKED_FOR_REVIEW -> Color(0xFF6A1B9A)
                                PaletteStatus.ANSWERED_AND_MARKED -> Color(0xFF00838F)
                                PaletteStatus.NOT_VISITED -> Color(0xFF757575)
                            }
                            Box(
                                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(bg).clickable {
                                    currentIndex = idx
                                    showPalette = false
                                },
                                contentAlignment = Alignment.Center
                            ) { Text("${idx + 1}", color = Color.White, fontWeight = FontWeight.Bold) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showPalette = false }) { Text("Close") } }
            )
        }

        if (showSubmitDialog) {
            val counts = activeStates.values.groupingBy { it.status }.eachCount()
            val answered = (counts[PaletteStatus.ANSWERED] ?: 0) + (counts[PaletteStatus.ANSWERED_AND_MARKED] ?: 0)
            AlertDialog(
                onDismissRequest = { showSubmitDialog = false },
                title = { Text("Submit Exam?") },
                text = { Text("Answered $answered / ${activePaper.size}  •  Trust Score: $trust/100  •  Flagged switches: ${proctorEvents.size}") },
                confirmButton = { Button(onClick = { showSubmitDialog = false; finishAndGrade() }) { Text("Submit & Grade") } },
                dismissButton = { TextButton(onClick = { showSubmitDialog = false }) { Text("Keep Solving") } }
            )
        }
        return
    }

    // LOBBY VIEW
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Exam Mode (Motion-Style Simulator)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        ExamModeKind.entries.forEach { mode ->
            val selected = selectedMode == mode
            OutlinedCard(
                modifier = Modifier.fillMaxWidth().clickable { selectedMode = mode },
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) ClaudeTerracotta else MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(
                        when (mode) {
                            ExamModeKind.AI_ADAPTIVE -> Icons.Outlined.Psychology
                            ExamModeKind.AI_STANDARD -> Icons.Outlined.Assignment
                            ExamModeKind.STRICT_PROCTORED -> Icons.Outlined.Security
                        },
                        null,
                        tint = if (selected) ClaudeTerracotta else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column(Modifier.weight(1f)) {
                        Text(mode.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(mode.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("JEE", "NEET").forEach { e -> FilterChip(selected = examTrack == e, onClick = { examTrack = e }, label = { Text(e) }) }
            listOf("Full Syllabus", "Physics", "Chemistry", if (examTrack == "NEET") "Biology" else "Mathematics").forEach { s ->
                FilterChip(selected = subject == s, onClick = { subject = s }, label = { Text(s, fontSize = 11.sp) })
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15, 30, 60, 180).forEach { m ->
                FilterChip(selected = durationMin == m, onClick = { durationMin = m }, label = { Text("${m}m", fontSize = 11.sp) })
            }
            Spacer(Modifier.width(4.dp))
            listOf(5, 10, 15).forEach { c ->
                FilterChip(selected = questionCount == c, onClick = { questionCount = c }, label = { Text("${c}Q", fontSize = 11.sp) })
            }
        }

        Button(
            onClick = { startSelectedExam() },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Outlined.PlayArrow, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Start ${selectedMode.label} Exam")
        }

        if (records.isNotEmpty()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            Text("Saved Exam History", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            records.take(10).forEach { r ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth().clickable { finishedRecord = r; finishedDetails = emptyList() }
                ) {
                    Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(r.title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${r.mode.label} • ${r.score}/${r.maxScore} • Trust ${r.trustScore}/100",
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            "${r.accuracyPercent}%",
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            color = ClaudeTerracotta
                        )
                    }
                }
            }
        }
    }
}

private data class ExamDetailItem(
    val question: MockQuestion,
    val chosenText: String?,
    val correctText: String,
    val isCorrect: Boolean,
    val isSkipped: Boolean,
    val timeSec: Int
)

@Composable
private fun ExamResultDashboard(
    record: ExamRecord,
    details: List<ExamDetailItem>,
    notice: String?,
    onDone: () -> Unit,
    onSendWithExcuse: (ExamRecord, String) -> Unit
) {
    var excuse by remember(record.id) { mutableStateOf(record.studentExcuse) }
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        notice?.let {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Text(it, modifier = Modifier.padding(12.dp), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            }
        }
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${record.score} / ${record.maxScore}", fontSize = 36.sp, fontWeight = FontWeight.Bold, color = ClaudeTerracotta)
                Text("Accuracy ${record.accuracyPercent}%  •  Trust ${record.trustScore}/100", fontWeight = FontWeight.SemiBold)
                Text("✓${record.correct} Correct  •  ✗${record.wrong} Wrong  •  –${record.skipped} Skipped", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (record.proctorEvents.isNotEmpty()) {
            Text("Proctoring Log (${record.proctorEvents.size} event(s))", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            record.proctorEvents.forEach { ev ->
                Text("• [${ev.formattedTime()}] ${ev.type.label}${if (ev.durationAwaySeconds > 0) " (${ev.durationAwaySeconds}s away)" else ""}", fontSize = 12.sp)
            }
            OutlinedTextField(
                value = excuse,
                onValueChange = { excuse = it },
                label = { Text("Excuse / reason for flagged events") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onDone, modifier = Modifier.weight(1f)) { Text("Back to Exams") }
            Button(onClick = { onSendWithExcuse(record, excuse) }, modifier = Modifier.weight(1f)) { Text("AI Deep Review") }
        }

        if (details.isNotEmpty()) {
            Text("Solutions & Time Breakdown", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            details.forEachIndexed { idx, d ->
                val accent = if (d.isCorrect) Color(0xFF2E7D32) else if (d.isSkipped) Color(0xFF757575) else MaterialTheme.colorScheme.error
                Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Q.${idx + 1} • ${d.question.subject}", fontWeight = FontWeight.Bold, color = accent, fontSize = 12.sp)
                            Text("${d.timeSec}s", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        MarkdownContent(content = d.question.question)
                        Text("Correct: ${d.correctText}  |  Yours: ${d.chosenText ?: "Skipped"}", fontSize = 12.sp)
                        if (d.question.explanation.isNotBlank()) MarkdownContent(content = d.question.explanation)
                    }
                }
            }
        }
    }
}

internal fun subjectColor(subject: String): Color = when {
    subject.contains("phys", true) -> Color(0xFF2979FF)
    subject.contains("chem", true) -> Color(0xFF00A854)
    subject.contains("math", true) -> Color(0xFFF59E0B)
    subject.contains("bio", true) -> Color(0xFF9333EA)
    else -> ClaudeTerracotta
}
