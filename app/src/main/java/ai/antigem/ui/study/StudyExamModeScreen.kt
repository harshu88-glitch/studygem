package ai.antigem.ui.study

import ai.antigem.data.study.ExamEngineRepository
import ai.antigem.data.study.ExamModeKind
import ai.antigem.data.study.ExamProctorMonitor
import ai.antigem.data.study.ExamRecord
import ai.antigem.data.study.MockTestRepository
import ai.antigem.data.study.ProctorEvent
import ai.antigem.theme.ClaudeTerracotta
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * 3-Mode Exam Engine screen:
 * 1. AI Adaptive Mode (checks each answer & adapts the next question dynamically)
 * 2. AI Standard Mode (AI sets timer, pattern & full paper; grades all + proctor log after submit)
 * 3. Strict Proctored Mode (mandatory timer, full proctoring, 3 app-switches auto-submit)
 *
 * Includes live Proctoring Trust Score, per-event student excuse input, and saved Exam History.
 */
@Composable
fun StudyExamModeScreen(
    onOpenTutorChat: (String) -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        ExamEngineRepository.init(context)
        MockTestRepository.init(context)
    }

    val records by ExamEngineRepository.records.collectAsState()
    val proctorActive by ExamProctorMonitor.active.collectAsState()
    val proctorEvents by ExamProctorMonitor.events.collectAsState()

    var selectedMode by remember { mutableStateOf(ExamModeKind.AI_ADAPTIVE) }
    var subject by remember { mutableStateOf("Physics") }
    var chapter by remember { mutableStateOf("") }
    var durationMin by remember { mutableIntStateOf(45) }
    var questionCount by remember { mutableIntStateOf(10) }
    var showStandardRunner by remember { mutableStateOf(false) }
    var activeAnswerSheet by remember { mutableStateOf("") }
    var remainingSec by remember { mutableIntStateOf(0) }
    var overallExcuse by remember { mutableStateOf("") }
    var viewingRecord by remember { mutableStateOf<ExamRecord?>(null) }
    var autoSubmitNotice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(showStandardRunner) {
        if (!showStandardRunner) return@LaunchedEffect
        remainingSec = durationMin * 60
        ExamProctorMonitor.startMonitoring(
            strict = selectedMode == ExamModeKind.STRICT_PROCTORED,
            onStrictLimitHit = {
                autoSubmitNotice = "Strict Mode auto-submitted after 3 app switches!"
                showStandardRunner = false
                val evs = ExamProctorMonitor.stopMonitoring()
                val trust = ExamProctorMonitor.trustScore(evs)
                val report = ExamProctorMonitor.formatReportForAi(evs, overallExcuse)
                val rec = ExamRecord(
                    title = "$subject ${selectedMode.label} Exam (Auto-Submitted)",
                    subject = subject,
                    mode = selectedMode,
                    durationMinutes = durationMin,
                    score = 0,
                    maxScore = questionCount * 4,
                    correct = 0,
                    wrong = 0,
                    skipped = questionCount,
                    trustScore = trust,
                    studentExcuse = overallExcuse,
                    proctorEvents = evs,
                    conversationTranscript = activeAnswerSheet
                )
                ExamEngineRepository.saveRecord(rec)
                onOpenTutorChat("Grade my AUTO-SUBMITTED Strict Proctored Exam on $subject ${chapter.ifBlank { "" }}.\n\n**Student Answers:**\n$activeAnswerSheet\n\n$report")
            }
        )
        while (showStandardRunner && remainingSec > 0) {
            delay(1000L)
            remainingSec--
        }
    }

    if (viewingRecord != null) {
        ExamRecordDetailView(
            record = viewingRecord!!,
            onBack = { viewingRecord = null },
            onSendRegradeWithExcuse = { r, exc ->
                ExamEngineRepository.updateExcuseAndFeedback(r.id, exc)
                val report = ExamProctorMonitor.formatReportForAi(r.proctorEvents, exc)
                onOpenTutorChat("Re-evaluate my saved exam integrity & grading with my excuse.\n**Exam:** ${r.title}\n**Score:** ${r.score}/${r.maxScore}\n**Answers/Notes:** ${r.conversationTranscript}\n\n$report")
                viewingRecord = null
            }
        )
        return
    }

    if (showStandardRunner) {
        val trust = ExamProctorMonitor.trustScore(proctorEvents)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (trust < 70) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                else ClaudeTerracotta.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(selectedMode.label, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            "Trust Score: $trust/100 • Switches: ${proctorEvents.size}",
                            fontSize = 12.sp,
                            color = if (trust < 70) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        "%02d:%02d".format(remainingSec / 60, remainingSec % 60),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = ClaudeTerracotta
                    )
                }
            }

            OutlinedTextField(
                value = activeAnswerSheet,
                onValueChange = { activeAnswerSheet = it },
                label = { Text("Your Exam Answers (Q1..., Q2..., workings)") },
                placeholder = { Text("Write your answers clearly for AI grading...") },
                minLines = 7,
                maxLines = 14,
                modifier = Modifier.fillMaxWidth()
            )

            if (proctorEvents.isNotEmpty()) {
                Text("Flagged Proctoring Events (Add Excuse)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                proctorEvents.forEach { ev ->
                    ProctorEventExcuseCard(ev) { exc -> ExamProctorMonitor.setExcuse(ev.id, exc) }
                }
            }

            OutlinedTextField(
                value = overallExcuse,
                onValueChange = { overallExcuse = it },
                label = { Text("Optional overall excuse / reason for any exit") },
                singleLine = false,
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        ExamProctorMonitor.stopMonitoring()
                        showStandardRunner = false
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Cancel") }
                Button(
                    onClick = {
                        val evs = ExamProctorMonitor.stopMonitoring()
                        showStandardRunner = false
                        val finalTrust = ExamProctorMonitor.trustScore(evs)
                        val report = ExamProctorMonitor.formatReportForAi(evs, overallExcuse)
                        val rec = ExamRecord(
                            title = "$subject — ${selectedMode.label}",
                            subject = subject,
                            mode = selectedMode,
                            durationMinutes = durationMin,
                            score = 0,
                            maxScore = questionCount * 4,
                            correct = 0,
                            wrong = 0,
                            skipped = 0,
                            trustScore = finalTrust,
                            studentExcuse = overallExcuse,
                            proctorEvents = evs,
                            conversationTranscript = activeAnswerSheet
                        )
                        ExamEngineRepository.saveRecord(rec)
                        onOpenTutorChat(
                            "Grade my **${selectedMode.label}** exam on **$subject** ${chapter.ifBlank { "" }} ($questionCount questions, ${durationMin}m).\n\n" +
                                "**Student Answer Sheet:**\n${activeAnswerSheet.ifBlank { "(Attached or answered in chat)" }}\n\n" +
                                "**Integrity Report:**\n$report\n\n" +
                                "Give me: (1) Score out of ${questionCount * 4}, (2) Question-by-question corrections, (3) Honest evaluation of my excuse/integrity, and (4) Weak concepts to fix."
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Submit for AI Grading") }
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        autoSubmitNotice?.let {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Text(it, modifier = Modifier.padding(12.dp), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Text("Choose Exam Mode", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
                        contentDescription = null,
                        tint = if (selected) ClaudeTerracotta else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column(Modifier.weight(1f)) {
                        Text(mode.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(mode.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // Exam configuration
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Physics", "Chemistry", "Mathematics", "Biology", "Full Syllabus").forEach { s ->
                FilterChip(selected = subject == s, onClick = { subject = s }, label = { Text(s, fontSize = 12.sp) })
            }
        }
        OutlinedTextField(
            value = chapter,
            onValueChange = { chapter = it },
            label = { Text("Chapter / Topic (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15, 30, 45, 90, 180).forEach { m ->
                FilterChip(selected = durationMin == m, onClick = { durationMin = m }, label = { Text("${m}m", fontSize = 11.sp) })
            }
        }

        Button(
            onClick = {
                if (selectedMode == ExamModeKind.AI_ADAPTIVE) {
                    ExamProctorMonitor.startMonitoring(strict = false)
                    val prompt = "Start **StudyGem Exam Mode 1: AI Adaptive Exam** on **$subject** ${chapter.ifBlank { "" }} ($questionCount questions, ${durationMin}m target). " +
                        "Rules: Send **Question 1 ONLY** (no hints, no answer). Wait for my answer. After I reply, grade it strictly, record my mistake pattern, and dynamically set the **next question** targeting my exact weak spot. " +
                        "When all $questionCount questions finish, ask for my Proctoring summary & give a final Report Card breakdown."
                    onOpenTutorChat(prompt)
                } else {
                    activeAnswerSheet = ""
                    overallExcuse = ""
                    autoSubmitNotice = null
                    showStandardRunner = true
                }
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Outlined.PlayArrow, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                when (selectedMode) {
                    ExamModeKind.AI_ADAPTIVE -> "Start AI Adaptive Exam"
                    ExamModeKind.AI_STANDARD -> "Start Proctored Standard Exam"
                    ExamModeKind.STRICT_PROCTORED -> "Start Strict Proctored Exam"
                }
            )
        }

        if (proctorActive) {
            TextButton(onClick = {
                val evs = ExamProctorMonitor.stopMonitoring()
                val report = ExamProctorMonitor.formatReportForAi(evs)
                onOpenTutorChat("Finish my active AI Adaptive Exam and evaluate my work + integrity:\n\n$report")
            }) {
                Text("End Active Adaptive Exam & Send Proctor Report")
            }
        }

        if (records.isNotEmpty()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            Text("Saved Exam History & Conversations", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            records.take(10).forEach { r ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth().clickable { viewingRecord = r }
                ) {
                    Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text("${r.mode.label} • Trust ${r.trustScore}/100 • Events: ${r.proctorEvents.size}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Outlined.ChevronRight, null, tint = ClaudeTerracotta)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProctorEventExcuseCard(ev: ProctorEvent, onSaveExcuse: (String) -> Unit) {
    var excuse by remember(ev.id) { mutableStateOf(ev.studentExcuse) }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.28f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("[${ev.formattedTime()}] ${ev.type.label}${if (ev.durationAwaySeconds > 0) " (${ev.durationAwaySeconds}s away)" else ""}", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            if (ev.detail.isNotBlank()) Text(ev.detail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = excuse,
                onValueChange = {
                    excuse = it
                    onSaveExcuse(it)
                },
                label = { Text("Your excuse / reason for AI review") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ExamRecordDetailView(
    record: ExamRecord,
    onBack: () -> Unit,
    onSendRegradeWithExcuse: (ExamRecord, String) -> Unit
) {
    var excuse by remember(record.id) { mutableStateOf(record.studentExcuse) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back") }
            Text(record.title, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
        }
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Mode: ${record.mode.label}  •  Trust Score: ${record.trustScore}/100", fontWeight = FontWeight.SemiBold)
                Text("Proctoring events: ${record.proctorEvents.size}  •  Duration: ${record.durationMinutes}m", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (record.conversationTranscript.isNotBlank()) {
            Text("Saved Answers / Transcript", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), modifier = Modifier.fillMaxWidth()) {
                Text(record.conversationTranscript, modifier = Modifier.padding(12.dp), fontSize = 12.sp)
            }
        }
        if (record.proctorEvents.isNotEmpty()) {
            Text("Proctoring Log", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            record.proctorEvents.forEach { ev ->
                Text("• [${ev.formattedTime()}] ${ev.type.label} (${ev.durationAwaySeconds}s away) ${ev.studentExcuse.ifBlank { "" }}", fontSize = 12.sp)
            }
        }
        OutlinedTextField(
            value = excuse,
            onValueChange = { excuse = it },
            label = { Text("Add / update excuse for AI grading review") },
            minLines = 2,
            modifier = Modifier.fillMaxWidth()
        )
        Button(onClick = { onSendRegradeWithExcuse(record, excuse) }, modifier = Modifier.fillMaxWidth()) {
            Text("Re-Evaluate with Tutor AI")
        }
    }
}
