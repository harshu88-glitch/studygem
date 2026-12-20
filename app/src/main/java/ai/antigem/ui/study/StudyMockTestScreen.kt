package ai.antigem.ui.study

import ai.antigem.data.study.ActiveMockSession
import ai.antigem.data.study.MockQuestionType
import ai.antigem.data.study.MockTestRepository
import ai.antigem.data.study.MockTestResult
import ai.antigem.data.study.PaletteStatus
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * NTA-style PYQ Mock Test Simulator (clean-room inspired by Motion's ExamScreen,
 * ExamSummeryScreen, SubmitTestModal, TimeUpModal, and ResumePracticeModal):
 * - 3-hour (180m) JEE/NEET or Quick 30m modes
 * - Subject tabs (Physics / Chemistry / Maths or Biology)
 * - MCQ + Integer/Numerical questions
 * - 5-state color-coded Question Palette grid
 * - Incremental auto-save + Resume paused attempt
 * - Auto-submit on time-up + Results/Analysis + auto-sync wrong answers -> Flashcards
 */
@Composable
fun StudyMockTestScreen(
    onAskTutor: (String) -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { MockTestRepository.init(context) }

    val activeSession by MockTestRepository.activeSession.collectAsState()
    val results by MockTestRepository.results.collectAsState()
    val studyData by StudyRepository.data.collectAsState()

    var viewingResult by remember { mutableStateOf<MockTestResult?>(null) }
    var inExamView by remember { mutableStateOf(false) }
    var showTimeUpModal by remember { mutableStateOf(false) }

    // Drive countdown & per-question timer only while actively inside the exam view
    LaunchedEffect(inExamView, activeSession?.id) {
        if (!inExamView || activeSession == null) return@LaunchedEffect
        while (inExamView) {
            val s = MockTestRepository.activeSession.value ?: break
            if (s.remainingSeconds <= 0) {
                showTimeUpModal = true
                break
            }
            delay(1000L)
            MockTestRepository.tickSecond()
        }
    }

    when {
        viewingResult != null -> {
            MockResultView(
                result = viewingResult!!,
                onBack = { viewingResult = null },
                onAskTutor = onAskTutor
            )
        }
        inExamView && activeSession != null -> {
            LiveMockExamView(
                session = activeSession!!,
                onExitToLobby = { inExamView = false },
                onSubmitted = { res ->
                    inExamView = false
                    viewingResult = res
                }
            )
        }
        else -> {
            MockLobbyView(
                activeSession = activeSession,
                results = results,
                mcqBankCount = studyData.mcqs.size,
                onResume = { inExamView = true },
                onSubmitPaused = {
                    MockTestRepository.submitActiveSession()?.let { viewingResult = it }
                },
                onDiscardPaused = { MockTestRepository.discardActiveSession() },
                onStart = { exam, durationMin, negMarking ->
                    val title = "$exam PYQ Mock (${durationMin}m)"
                    MockTestRepository.startNewSession(title, exam, durationMin, negMarking)
                    inExamView = true
                },
                onViewResult = { viewingResult = it },
                onAskTutor = onAskTutor
            )
        }
    }

    if (showTimeUpModal) {
        AlertDialog(
            onDismissRequest = {},
            icon = { Icon(Icons.Outlined.TimerOff, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(36.dp)) },
            title = { Text("Time's Up!", fontWeight = FontWeight.Bold) },
            text = { Text("Your mock test timer hit 00:00:00. Submitting your attempt and syncing mistakes to flashcards...") },
            confirmButton = {
                Button(onClick = {
                    showTimeUpModal = false
                    inExamView = false
                    MockTestRepository.submitActiveSession()?.let { viewingResult = it }
                }) { Text("View Results") }
            }
        )
    }
}

@Composable
private fun MockLobbyView(
    activeSession: ActiveMockSession?,
    results: List<MockTestResult>,
    mcqBankCount: Int,
    onResume: () -> Unit,
    onSubmitPaused: () -> Unit,
    onDiscardPaused: () -> Unit,
    onStart: (exam: String, durationMin: Int, negMarking: Boolean) -> Unit,
    onViewResult: (MockTestResult) -> Unit,
    onAskTutor: (String) -> Unit
) {
    var exam by remember { mutableStateOf("JEE") }
    var durationMin by remember { mutableIntStateOf(180) }
    var negMarking by remember { mutableStateOf(true) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Resume card (inspired by Motion's ResumePracticeModal)
        if (activeSession != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = ClaudeTerracotta.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, ClaudeTerracotta.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.PlayCircle, null, tint = ClaudeTerracotta)
                        Column(Modifier.weight(1f)) {
                            Text("Paused Attempt: ${activeSession.title}", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(
                                "Remaining: ${formatHms(activeSession.remainingSeconds)} • ${activeSession.questions.size} questions",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onResume, modifier = Modifier.weight(1f)) { Text("Resume") }
                        OutlinedButton(onClick = onSubmitPaused) { Text("Submit") }
                        IconButton(onClick = onDiscardPaused) { Icon(Icons.Outlined.Delete, "Discard", Modifier.size(18.dp)) }
                    }
                }
            }
        }

        // Launch new NTA-style mock test
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("NTA-Style PYQ Mock Test", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    if (mcqBankCount >= 3) "Using $mcqBankCount questions from your MCQ bank (import more from AI Tutor anytime)."
                    else "Using starter Physics / Chemistry / ${if (exam == "NEET") "Biology" else "Maths"} paper (includes MCQ + Integer type).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("JEE", "NEET").forEach { e ->
                        FilterChip(selected = exam == e, onClick = { exam = e }, label = { Text(e) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(180 to "3h Full", 60 to "60m", 30 to "30m").forEach { (m, label) ->
                        FilterChip(selected = durationMin == m, onClick = { durationMin = m }, label = { Text(label, fontSize = 12.sp) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Negative Marking (+4 / -1)", modifier = Modifier.weight(1f), fontSize = 13.sp)
                    Switch(checked = negMarking, onCheckedChange = { negMarking = it })
                }
                Button(
                    onClick = { onStart(exam, durationMin, negMarking) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Outlined.PlayArrow, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Start Mock Test")
                }
                OutlinedButton(
                    onClick = {
                        onAskTutor("Generate a 15-question $exam mock test mix (5 Physics, 5 Chemistry, 5 ${if (exam == "NEET") "Biology" else "Maths"}) as an importable StudyGem JSON array (subject, topic, question, options, correctIndex, explanation). After generating, I'll tap Import right below your message.")
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Generate Paper with Tutor (1-Tap Import)", fontSize = 12.sp)
                }
            }
        }

        if (results.isNotEmpty()) {
            Text("Past Mock Results", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            results.take(6).forEach { r ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth().clickable { onViewResult(r) }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(r.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(
                                "Accuracy ${r.accuracyPercent}%  •  ✓${r.correct} ✗${r.wrong} –${r.skipped}  •  ${formatHms(r.totalTimeSeconds)}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text("${r.score}/${r.maxScore}", fontWeight = FontWeight.Bold, color = ClaudeTerracotta)
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveMockExamView(
    session: ActiveMockSession,
    onExitToLobby: () -> Unit,
    onSubmitted: (MockTestResult) -> Unit
) {
    val q = session.questions.getOrNull(session.currentIndex) ?: return
    val qState = session.states[q.id] ?: return
    val subjects = remember(session.questions) { session.questions.map { it.subject }.distinct() }

    var localOption by remember(q.id) { mutableStateOf(qState.selectedOptionIndex) }
    var localInt by remember(q.id) { mutableStateOf(qState.integerInput) }
    var showPalette by remember { mutableStateOf(false) }
    var showSubmitModal by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        // Header: Back, Timer, Grid Palette, Submit
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onExitToLobby) {
                Icon(Icons.Outlined.Pause, contentDescription = "Pause & Exit")
            }
            Column(Modifier.weight(1f)) {
                Text(session.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1)
                Text(
                    formatHms(session.remainingSeconds),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = if (session.remainingSeconds < 300) MaterialTheme.colorScheme.error else ClaudeTerracotta
                )
            }
            IconButton(onClick = { showPalette = true }) {
                Icon(Icons.Outlined.GridView, contentDescription = "Question Palette")
            }
            Button(
                onClick = { showSubmitModal = true },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Submit", fontSize = 12.sp)
            }
        }

        // Subject Tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            subjects.forEach { subj ->
                val selected = q.subject == subj
                FilterChip(
                    selected = selected,
                    onClick = {
                        val firstIdx = session.questions.indexOfFirst { it.subject == subj }
                        if (firstIdx >= 0) MockTestRepository.selectIndex(firstIdx)
                    },
                    label = { Text(subj, fontSize = 12.sp) }
                )
            }
        }

        // Question Body
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Q.${session.currentIndex + 1} / ${session.questions.size}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        Text(q.type.label, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
                    }
                    Surface(shape = RoundedCornerShape(8.dp), color = ClaudeTerracotta.copy(alpha = 0.14f)) {
                        Text(if (session.negativeMarking) "+4 / -1" else "+1 / 0", fontSize = 10.sp, color = ClaudeTerracotta, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
                    }
                }
            }

            MarkdownContent(content = q.question)

            if (q.type == MockQuestionType.INTEGER) {
                OutlinedTextField(
                    value = localInt,
                    onValueChange = { localInt = it },
                    label = { Text("Enter Your Answer (Integer / Numerical)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                q.options.forEachIndexed { idx, opt ->
                    val chosen = localOption == idx
                    OutlinedCard(
                        modifier = Modifier.fillMaxWidth().clickable { localOption = idx },
                        border = BorderStroke(if (chosen) 2.dp else 1.dp, if (chosen) ClaudeTerracotta else MaterialTheme.colorScheme.outlineVariant),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(if (chosen) ClaudeTerracotta else MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "${'A' + idx}",
                                    color = if (chosen) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                            Text(opt, modifier = Modifier.weight(1f), fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
            }
        }

        // Action Footer (Clear / Mark for Review / Save & Next)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = {
                localOption = null
                localInt = ""
                MockTestRepository.clearResponse(q.id)
            }) { Text("Clear", fontSize = 12.sp) }

            OutlinedButton(
                onClick = {
                    MockTestRepository.saveAnswer(q.id, localOption, localInt, markForReview = true)
                    if (session.currentIndex < session.questions.lastIndex) {
                        MockTestRepository.selectIndex(session.currentIndex + 1)
                    }
                },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 10.dp)
            ) { Text("Mark Review", fontSize = 12.sp) }

            Button(
                onClick = {
                    MockTestRepository.saveAnswer(q.id, localOption, localInt, markForReview = false)
                    if (session.currentIndex < session.questions.lastIndex) {
                        MockTestRepository.selectIndex(session.currentIndex + 1)
                    } else {
                        showSubmitModal = true
                    }
                },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 10.dp)
            ) {
                Text(if (session.currentIndex < session.questions.lastIndex) "Save & Next" else "Finish", fontSize = 12.sp)
            }
        }
    }

    if (showPalette) {
        AlertDialog(
            onDismissRequest = { showPalette = false },
            title = { Text("Question Palette") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LegendDot(Color(0xFF2E7D32), "Answered")
                        LegendDot(Color(0xFFD32F2F), "Not Ans")
                        LegendDot(Color(0xFF6A1B9A), "Marked")
                        LegendDot(Color(0xFF757575), "Unvisited")
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(5),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.heightIn(max = 260.dp)
                    ) {
                        itemsIndexed(session.questions) { idx, mq ->
                            val st = session.states[mq.id]?.status ?: PaletteStatus.NOT_VISITED
                            val bg = when (st) {
                                PaletteStatus.ANSWERED -> Color(0xFF2E7D32)
                                PaletteStatus.NOT_ANSWERED -> Color(0xFFD32F2F)
                                PaletteStatus.MARKED_FOR_REVIEW -> Color(0xFF6A1B9A)
                                PaletteStatus.ANSWERED_AND_MARKED -> Color(0xFF00838F)
                                PaletteStatus.NOT_VISITED -> Color(0xFF757575)
                            }
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(bg)
                                    .clickable {
                                        MockTestRepository.selectIndex(idx)
                                        showPalette = false
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text("${idx + 1}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPalette = false }) { Text("Close") } }
        )
    }

    if (showSubmitModal) {
        val counts = session.states.values.groupingBy { it.status }.eachCount()
        val answered = (counts[PaletteStatus.ANSWERED] ?: 0) + (counts[PaletteStatus.ANSWERED_AND_MARKED] ?: 0)
        val marked = (counts[PaletteStatus.MARKED_FOR_REVIEW] ?: 0) + (counts[PaletteStatus.ANSWERED_AND_MARKED] ?: 0)
        val notVisited = counts[PaletteStatus.NOT_VISITED] ?: 0
        val notAnswered = counts[PaletteStatus.NOT_ANSWERED] ?: 0
        AlertDialog(
            onDismissRequest = { showSubmitModal = false },
            title = { Text("Submit Mock Test?", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Total Questions: ${session.questions.size}")
                    Text("Answered: $answered", color = Color(0xFF2E7D32), fontWeight = FontWeight.SemiBold)
                    Text("Not Answered: $notAnswered", color = Color(0xFFD32F2F))
                    Text("Marked for Review: $marked", color = Color(0xFF6A1B9A))
                    Text("Not Visited: $notVisited")
                }
            },
            confirmButton = {
                Button(onClick = {
                    showSubmitModal = false
                    MockTestRepository.submitActiveSession()?.let(onSubmitted)
                }) { Text("Submit Test") }
            },
            dismissButton = { TextButton(onClick = { showSubmitModal = false }) { Text("Keep Solving") } }
        )
    }
}

@Composable
private fun MockResultView(
    result: MockTestResult,
    onBack: () -> Unit,
    onAskTutor: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back") }
            Text("${result.title} — Results", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
        }

        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${result.score} / ${result.maxScore}", fontSize = 36.sp, fontWeight = FontWeight.Bold, color = ClaudeTerracotta)
                Text("Accuracy: ${result.accuracyPercent}%  •  Time: ${formatHms(result.totalTimeSeconds)}", fontSize = 13.sp)
                Text("✓ ${result.correct} Correct   ✗ ${result.wrong} Wrong   – ${result.skipped} Skipped", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (result.syncedMistakeCount > 0) {
                    Surface(shape = RoundedCornerShape(10.dp), color = ClaudeTerracotta.copy(alpha = 0.14f)) {
                        Text(
                            "${result.syncedMistakeCount} wrong answer(s) auto-synced to Mistakes & Flashcards!",
                            fontSize = 11.sp,
                            color = ClaudeTerracotta,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        Text("Subject Breakdown", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        result.subjectBreakdowns.forEach { b ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(b.subject, fontWeight = FontWeight.SemiBold)
                        Text("✓${b.correct} ✗${b.wrong} –${b.skipped}  •  ${formatHms(b.timeSeconds)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("${b.score}/${b.maxScore}", fontWeight = FontWeight.Bold, color = ClaudeTerracotta)
                }
            }
        }

        if (result.questionResults.isNotEmpty()) {
            Text("Time-per-Question & Solutions", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            result.questionResults.forEachIndexed { idx, d ->
                val accent = when {
                    d.isCorrect -> Color(0xFF2E7D32)
                    d.isSkipped -> Color(0xFF757575)
                    else -> MaterialTheme.colorScheme.error
                }
                Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Q.${idx + 1} • ${d.question.subject}", fontWeight = FontWeight.SemiBold, color = accent, fontSize = 12.sp)
                            Text("${d.timeSpentSeconds}s", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        MarkdownContent(content = d.question.question)
                        Text("Correct: ${d.correctText}${d.chosenText?.let { "  |  Yours: $it" } ?: "  |  Skipped"}", fontSize = 12.sp)
                        if (d.question.explanation.isNotBlank()) {
                            MarkdownContent(content = d.question.explanation)
                        }
                        if (!d.isCorrect) {
                            TextButton(onClick = {
                                onAskTutor("Explain my mistake on this mock test question and give 1 similar practice question:\n${d.question.question}\nMy answer: ${d.chosenText ?: "Skipped"}\nCorrect: ${d.correctText}")
                            }) { Text("Review with Tutor") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(label, fontSize = 10.sp)
    }
}

private fun formatHms(totalSeconds: Int): String {
    val s = totalSeconds.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%02d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}
