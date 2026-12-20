package ai.antigem.ui.study

import ai.antigem.data.study.ReviewRating
import ai.antigem.data.study.StudyRepository
import ai.antigem.theme.ClaudeTerracotta
import ai.antigem.ui.components.MarkdownContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Practice tab: SM-2 spaced-repetition Flashcards, timed MCQ Quiz runner with optional +4/-1
 * negative marking (JEE/NEET), Mistake Log, and JSON import for AI Tutor generated sets.
 */
@Composable
fun StudyPracticeTab(
    onAskTutor: (String) -> Unit
) {
    var subTab by remember { mutableIntStateOf(0) } // 0 = Flashcards, 1 = MCQ Quiz, 2 = Mock Test, 3 = Mistakes
    var showImport by remember { mutableStateOf(false) }
    var importFeedback by remember { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(selected = subTab == 0, onClick = { subTab = 0 }, label = { Text("Cards", fontSize = 12.sp) })
            FilterChip(selected = subTab == 1, onClick = { subTab = 1 }, label = { Text("MCQ Quiz", fontSize = 12.sp) })
            FilterChip(selected = subTab == 2, onClick = { subTab = 2 }, label = { Text("Mock Test", fontSize = 12.sp) })
            FilterChip(selected = subTab == 3, onClick = { subTab = 3 }, label = { Text("Mistakes", fontSize = 12.sp) })
            IconButton(onClick = { showImport = true }) {
                Icon(Icons.Outlined.Download, contentDescription = "Import JSON")
            }
        }
        importFeedback?.let { msg ->
            Surface(
                color = ClaudeTerracotta.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(msg, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { importFeedback = null }) { Text("OK") }
                }
            }
        }
        when (subTab) {
            0 -> FlashcardsSection(onAskTutor)
            1 -> McqQuizSection(onAskTutor)
            2 -> StudyMockTestScreen(onAskTutor)
            3 -> MistakesSection(onAskTutor)
        }
    }

    if (showImport) {
        JsonImportDialog(
            onDismiss = { showImport = false },
            onImported = { msg ->
                importFeedback = msg
                showImport = false
            }
        )
    }
}

@Composable
private fun FlashcardsSection(onAskTutor: (String) -> Unit) {
    val data by StudyRepository.data.collectAsState()
    val dueCards = remember(data.flashcards) { data.flashcards.filter { it.isDue() } }
    var flipped by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "${dueCards.size} due / ${data.flashcards.size} total",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            FilledTonalButton(onClick = { showAdd = true }) {
                Icon(Icons.Outlined.Add, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("New Card", fontSize = 12.sp)
            }
        }

        val current = dueCards.firstOrNull()
        if (current == null) {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(
                    modifier = Modifier.padding(24.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Outlined.CheckCircle, null, Modifier.size(40.dp), tint = ClaudeTerracotta)
                    Text(
                        if (data.flashcards.isEmpty()) "No flashcards yet" else "All caught up for now!",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Add a card manually or ask StudyGem Tutor to generate an importable JSON deck.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(onClick = {
                        onAskTutor("Create 6 high-yield flashcards for my active chapter as an importable StudyGem JSON array (deck, front, back).")
                    }) {
                        Text("Generate with Tutor")
                    }
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 210.dp)
                    .clickable { flipped = !flipped }
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(current.deck, style = MaterialTheme.typography.labelMedium, color = ClaudeTerracotta)
                        Text(if (flipped) "ANSWER" else "QUESTION — tap to flip", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    MarkdownContent(content = if (flipped) current.back else current.front)
                }
            }

            if (flipped) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RatingButton("Again", Color(0xFFD32F2F), Modifier.weight(1f)) {
                        StudyRepository.reviewFlashcard(current.id, ReviewRating.AGAIN); flipped = false
                    }
                    RatingButton("Hard", Color(0xFFEF6C00), Modifier.weight(1f)) {
                        StudyRepository.reviewFlashcard(current.id, ReviewRating.HARD); flipped = false
                    }
                    RatingButton("Good", Color(0xFF2E7D32), Modifier.weight(1f)) {
                        StudyRepository.reviewFlashcard(current.id, ReviewRating.GOOD); flipped = false
                    }
                    RatingButton("Easy", Color(0xFF1565C0), Modifier.weight(1f)) {
                        StudyRepository.reviewFlashcard(current.id, ReviewRating.EASY); flipped = false
                    }
                }
            } else {
                Button(onClick = { flipped = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Text("Show Answer")
                }
            }
        }
    }

    if (showAdd) {
        var deck by remember { mutableStateOf("") }
        var front by remember { mutableStateOf("") }
        var back by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Add Flashcard") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(deck, { deck = it }, label = { Text("Deck / Subject") }, singleLine = true)
                    OutlinedTextField(front, { front = it }, label = { Text("Front (Question)") }, minLines = 2)
                    OutlinedTextField(back, { back = it }, label = { Text("Back (Answer / Formula)") }, minLines = 2)
                }
            },
            confirmButton = {
                TextButton(enabled = front.isNotBlank() && back.isNotBlank(), onClick = {
                    StudyRepository.addFlashcard(deck, front, back)
                    showAdd = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun RatingButton(label: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(containerColor = color),
        contentPadding = PaddingValues(vertical = 10.dp),
        shape = RoundedCornerShape(12.dp)
    ) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
    }
}

@Composable
private fun McqQuizSection(onAskTutor: (String) -> Unit) {
    val data by StudyRepository.data.collectAsState()
    var negativeMarking by remember { mutableStateOf(true) }
    var inQuiz by remember { mutableStateOf(false) }
    var qIndex by remember { mutableIntStateOf(0) }
    var answers by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var elapsedSec by remember { mutableIntStateOf(0) }
    var lastScoreSummary by remember { mutableStateOf<String?>(null) }
    var showAdd by remember { mutableStateOf(false) }

    LaunchedEffect(inQuiz) {
        if (!inQuiz) return@LaunchedEffect
        elapsedSec = 0
        while (inQuiz) {
            delay(1000L)
            elapsedSec++
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!inQuiz) {
            lastScoreSummary?.let { summary ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = ClaudeTerracotta.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(summary, modifier = Modifier.padding(14.dp), fontWeight = FontWeight.SemiBold)
                }
            }
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("MCQ Question Bank (${data.mcqs.size})", fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("JEE/NEET Negative Marking (+4 / -1)", modifier = Modifier.weight(1f), fontSize = 13.sp)
                        Switch(checked = negativeMarking, onCheckedChange = { negativeMarking = it })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = data.mcqs.isNotEmpty(),
                            onClick = {
                                answers = emptyMap()
                                qIndex = 0
                                inQuiz = true
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Start Quiz") }
                        OutlinedButton(onClick = { showAdd = true }) {
                            Icon(Icons.Outlined.Add, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add MCQ")
                        }
                    }
                    if (data.mcqs.isEmpty()) {
                        OutlinedButton(
                            onClick = {
                                onAskTutor("Create 5 MCQs for my active chapter as an importable StudyGem JSON array (subject, topic, question, options, correctIndex, explanation).")
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Generate MCQs with Tutor") }
                    }
                }
            }
            if (data.quizAttempts.isNotEmpty()) {
                Text("Recent Attempts", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                data.quizAttempts.take(5).forEach { a ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(a.topic, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                Text("✓${a.correct}  ✗${a.wrong}  –${a.skipped}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("${a.score}/${a.maxScore}", fontWeight = FontWeight.Bold, color = ClaudeTerracotta)
                        }
                    }
                }
            }
        } else {
            val q = data.mcqs.getOrNull(qIndex)
            if (q != null) {
                val m = elapsedSec / 60
                val s = elapsedSec % 60
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Q ${qIndex + 1} / ${data.mcqs.size}", fontWeight = FontWeight.SemiBold)
                    Text("%02d:%02d".format(m, s), color = ClaudeTerracotta, fontWeight = FontWeight.Medium)
                }
                MarkdownContent(content = q.question)
                val chosen = answers[q.id]
                q.options.forEachIndexed { idx, opt ->
                    val selected = chosen == idx
                    OutlinedCard(
                        modifier = Modifier.fillMaxWidth().clickable { answers = answers + (q.id to idx) },
                        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) ClaudeTerracotta else MaterialTheme.colorScheme.outlineVariant),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            "${('A' + idx)}. $opt",
                            modifier = Modifier.padding(14.dp),
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = qIndex > 0, onClick = { qIndex-- }, modifier = Modifier.weight(1f)) {
                        Text("Prev")
                    }
                    if (qIndex < data.mcqs.lastIndex) {
                        Button(onClick = { qIndex++ }, modifier = Modifier.weight(1f)) { Text("Next") }
                    } else {
                        Button(onClick = {
                            val attempt = StudyRepository.recordQuizAttempt(data.mcqs, answers, negativeMarking)
                            lastScoreSummary = "Scored ${attempt.score}/${attempt.maxScore}  (✓${attempt.correct}  ✗${attempt.wrong}  –${attempt.skipped})"
                            inQuiz = false
                        }, modifier = Modifier.weight(1f)) { Text("Submit") }
                    }
                }
            }
        }
    }

    if (showAdd) {
        var subject by remember { mutableStateOf("") }
        var topic by remember { mutableStateOf("") }
        var question by remember { mutableStateOf("") }
        var optA by remember { mutableStateOf("") }
        var optB by remember { mutableStateOf("") }
        var optC by remember { mutableStateOf("") }
        var optD by remember { mutableStateOf("") }
        var correctIdx by remember { mutableIntStateOf(0) }
        var explanation by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Add MCQ") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(subject, { subject = it }, label = { Text("Subject") }, singleLine = true)
                    OutlinedTextField(topic, { topic = it }, label = { Text("Topic") }, singleLine = true)
                    OutlinedTextField(question, { question = it }, label = { Text("Question") }, minLines = 2)
                    OutlinedTextField(optA, { optA = it }, label = { Text("Option A") }, singleLine = true)
                    OutlinedTextField(optB, { optB = it }, label = { Text("Option B") }, singleLine = true)
                    OutlinedTextField(optC, { optC = it }, label = { Text("Option C") }, singleLine = true)
                    OutlinedTextField(optD, { optD = it }, label = { Text("Option D") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("A", "B", "C", "D").forEachIndexed { idx, l ->
                            FilterChip(selected = correctIdx == idx, onClick = { correctIdx = idx }, label = { Text(l) })
                        }
                    }
                    OutlinedTextField(explanation, { explanation = it }, label = { Text("Explanation") }, minLines = 2)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = question.isNotBlank() && optA.isNotBlank() && optB.isNotBlank(),
                    onClick = {
                        val opts = listOf(optA, optB, optC, optD).filter { it.isNotBlank() }
                        StudyRepository.addMcq(subject, topic, question, opts, correctIdx, explanation)
                        showAdd = false
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun MistakesSection(onAskTutor: (String) -> Unit) {
    val data by StudyRepository.data.collectAsState()
    var syncBanner by remember { mutableStateOf<String?>(null) }
    val reasonTags = listOf("Conceptual", "Silly", "Calculation", "Formula", "Time", "Guessed")
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (data.mistakes.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("${data.mistakes.count { !it.resolved }} active mistake(s)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                FilledTonalButton(
                    onClick = {
                        val added = StudyRepository.syncMistakesToFlashcards()
                        syncBanner = if (added > 0) "Synced $added mistake(s) into SM-2 Flashcards!" else "All active mistakes are already synced as flashcards."
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Outlined.Sync, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Sync → Cards", fontSize = 11.sp)
                }
            }
            syncBanner?.let {
                Surface(shape = RoundedCornerShape(10.dp), color = ClaudeTerracotta.copy(alpha = 0.14f), modifier = Modifier.fillMaxWidth()) {
                    Text(it, fontSize = 12.sp, color = ClaudeTerracotta, fontWeight = FontWeight.Medium, modifier = Modifier.padding(10.dp))
                }
            }
        }
        if (data.mistakes.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                Text("Wrong answers from quizzes & mock tests are auto-logged here AND synced to Flashcards.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            data.mistakes.forEach { m ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (m.resolved) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)
                    )
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${m.subject} • ${m.topic}", style = MaterialTheme.typography.labelSmall, color = ClaudeTerracotta)
                        Text(m.question, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                        Text("Your answer: ${m.chosenText}", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                        Text("Correct: ${m.correctText}", fontSize = 12.sp, color = Color(0xFF2E7D32))
                        // Mistake reason tags (inspired by Motion's MistakeBookTagBottomSheet)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            reasonTags.forEach { tag ->
                                FilterChip(
                                    selected = m.reasonTag.equals(tag, ignoreCase = true),
                                    onClick = { StudyRepository.updateMistakeTag(m.id, tag) },
                                    label = { Text(tag, fontSize = 10.sp) }
                                )
                            }
                        }
                        if (m.explanation.isNotBlank()) {
                            Text(m.explanation, style = MaterialTheme.typography.bodySmall)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { StudyRepository.toggleMistakeResolved(m.id) }) {
                                Text(if (m.resolved) "Reopen" else "Mark Mastered")
                            }
                            TextButton(onClick = {
                                onAskTutor("I got this MCQ wrong (${m.reasonTag}). Explain my misconception and give 1 similar practice question:\nQuestion: ${m.question}\nMy answer: ${m.chosenText}\nCorrect: ${m.correctText}")
                            }) { Text("Review with Tutor") }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { StudyRepository.deleteMistake(m.id) }) {
                                Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JsonImportDialog(onDismiss: () -> Unit, onImported: (String) -> Unit) {
    var raw by remember { mutableStateOf("") }
    var isMcq by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import from AI Tutor JSON") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !isMcq, onClick = { isMcq = false }, label = { Text("Flashcards") })
                    FilterChip(selected = isMcq, onClick = { isMcq = true }, label = { Text("MCQs") })
                }
                OutlinedTextField(
                    value = raw,
                    onValueChange = { raw = it; error = null },
                    label = { Text("Paste JSON array or ```json block") },
                    minLines = 5,
                    maxLines = 9,
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val res = if (isMcq) StudyRepository.importMcqsJson(raw) else StudyRepository.importFlashcardsJson(raw)
                res.onSuccess { count ->
                    onImported("Imported $count ${if (isMcq) "MCQ" else "flashcard"}${if (count == 1) "" else "s"}!")
                }.onFailure {
                    error = it.message ?: "Invalid JSON format"
                }
            }) { Text("Import") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
