package ai.antigem.ui.study

import ai.antigem.data.study.ExamMode
import ai.antigem.data.study.FocusTracker
import ai.antigem.data.study.StudyRepository
import ai.antigem.data.study.StudyTutorPolicy
import ai.antigem.data.study.TutorStyle
import ai.antigem.theme.ClaudeTerracotta
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class StudyTab(val label: String, val icon: ImageVector) {
    TUTOR("Tutor", Icons.Outlined.Psychology),
    EXAM("Exam", Icons.Outlined.Assignment),
    READER("Reader", Icons.Outlined.MenuBook),
    PRACTICE("Practice", Icons.Outlined.Quiz),
    REPORT("Report", Icons.Outlined.Assessment),
    PREDICT("Predict", Icons.Outlined.AutoAwesome),
    FOCUS("Focus", Icons.Outlined.Timer),
    SYLLABUS("Syllabus", Icons.Outlined.Checklist)
}

/**
 * StudyGem's unified Study Hub screen containing Tutor setup, PDF + Markdown/LaTeX Reader,
 * Spaced-Repetition Flashcards & MCQ Quiz runner, Pomodoro Focus Timer & Streak tracker,
 * and Exam Syllabus checklist.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyHubScreen(
    isVisible: Boolean,
    initialTab: StudyTab = StudyTab.TUTOR,
    onClose: () -> Unit,
    onOpenTutorChat: (prefillPrompt: String?) -> Unit,
    onOpenNotes: () -> Unit = {},
    onSendOcrToTutor: ((imagePath: String, prompt: String) -> Unit)? = null,
    onOpenTutorWithPrediction: ((prompt: String, attachmentPaths: List<String>) -> Unit)? = null
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        StudyTutorPolicy.init(context)
        StudyRepository.init(context)
        FocusTracker.init(context)
    }

    var activeTab by remember { mutableStateOf(initialTab) }
    LaunchedEffect(isVisible, activeTab) {
        if (!isVisible) return@LaunchedEffect
        val kind = when (activeTab) {
            StudyTab.TUTOR -> ai.antigem.data.study.StudyActivityKind.TUTOR_CHAT
            StudyTab.EXAM -> ai.antigem.data.study.StudyActivityKind.EXAM_MODE
            StudyTab.READER -> ai.antigem.data.study.StudyActivityKind.READER
            StudyTab.PRACTICE -> ai.antigem.data.study.StudyActivityKind.PRACTICE
            StudyTab.REPORT -> ai.antigem.data.study.StudyActivityKind.SYLLABUS
            StudyTab.PREDICT -> ai.antigem.data.study.StudyActivityKind.PAPER_PREDICTOR
            StudyTab.FOCUS -> ai.antigem.data.study.StudyActivityKind.FOCUS_TIMER
            StudyTab.SYLLABUS -> ai.antigem.data.study.StudyActivityKind.SYLLABUS
        }
        ai.antigem.data.study.StudyActivityTracker.setActiveActivity(kind)
    }
    val tutorConfig by StudyTutorPolicy.config.collectAsState()
    val focusState by FocusTracker.state.collectAsState()
    val studyData by StudyRepository.data.collectAsState()
    val dueCards = remember(studyData.flashcards) { studyData.flashcards.count { it.isDue() } }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to Tutor Chat"
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "StudyGem Hub",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = buildString {
                            append(tutorConfig.examMode.label)
                            if (focusState.running) {
                                val m = focusState.remainingSeconds / 60
                                val s = focusState.remainingSeconds % 60
                                append("  •  %02d:%02d".format(m, s))
                            } else if (dueCards > 0) {
                                append("  •  $dueCards card${if (dueCards == 1) "" else "s"} due")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (focusState.running) ClaudeTerracotta else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FilledTonalButton(
                    onClick = { onOpenTutorChat(null) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Ask Tutor", fontSize = 12.sp)
                }
            }

            // Tab strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StudyTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = if (selected) ClaudeTerracotta else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { activeTab = tab }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                tab.icon,
                                contentDescription = tab.label,
                                tint = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                tab.label,
                                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                            if (tab == StudyTab.PRACTICE && dueCards > 0) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) Color.White.copy(alpha = 0.25f) else ClaudeTerracotta
                                ) {
                                    Text(
                                        "$dueCards",
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (activeTab) {
                    StudyTab.TUTOR -> StudyTutorConfigTab(
                        onOpenTutorChat = onOpenTutorChat,
                        onOpenPractice = { activeTab = StudyTab.PRACTICE },
                        onOpenFocus = { activeTab = StudyTab.FOCUS },
                        onOpenNotes = onOpenNotes
                    )
                    StudyTab.EXAM -> StudyExamModeScreen(
                        onOpenTutorChat = { prompt -> onOpenTutorChat(prompt) }
                    )
                    StudyTab.READER -> StudyReaderTab(
                        onAskTutorAbout = { prompt -> onOpenTutorChat(prompt) },
                        onSendOcrToTutor = onSendOcrToTutor
                    )
                    StudyTab.PRACTICE -> StudyPracticeTab(
                        onAskTutor = { prompt -> onOpenTutorChat(prompt) }
                    )
                    StudyTab.REPORT -> StudyReportCardScreen(
                        onOpenTutorChat = { prompt -> onOpenTutorChat(prompt) }
                    )
                    StudyTab.PREDICT -> PaperPredictorScreen(
                        onOpenTutorWithPrediction = onOpenTutorWithPrediction ?: { prompt, _ -> onOpenTutorChat(prompt) }
                    )
                    StudyTab.FOCUS -> StudyFocusTab()
                    StudyTab.SYLLABUS -> StudySyllabusTab(
                        onAskTutorForChapter = { subject, chapter ->
                            StudyTutorPolicy.setFocus(subject, chapter)
                            onOpenTutorChat("Teach me $chapter ($subject) for ${tutorConfig.examMode.label}: start with core concepts, key formulas, and 1 quick check question.")
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun StudyTutorConfigTab(
    onOpenTutorChat: (String?) -> Unit,
    onOpenPractice: () -> Unit,
    onOpenFocus: () -> Unit,
    onOpenNotes: () -> Unit
) {
    val config by StudyTutorPolicy.config.collectAsState()
    val data by StudyRepository.data.collectAsState()
    val focus by FocusTracker.state.collectAsState()

    var subject by remember(config.activeSubject) { mutableStateOf(config.activeSubject) }
    var chapter by remember(config.activeChapter) { mutableStateOf(config.activeChapter) }
    var customNote by remember(config.customSyllabusNote) { mutableStateOf(config.customSyllabusNote) }

    val todayMin = remember(focus.sessions) { FocusTracker.todayMinutes(focus.sessions) }
    val streak = remember(focus.sessions) { FocusTracker.currentStreak(focus.sessions) }
    val dueCards = remember(data.flashcards) { data.flashcards.count { it.isDue() } }
    val unresolvedMistakes = remember(data.mistakes) { data.mistakes.count { !it.resolved } }
    val activeSessionMin by ai.antigem.data.study.StudySessionGuard.sessionElapsedMinutes.collectAsState()
    val guardStatus by ai.antigem.data.study.StudySessionGuard.status.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Locked guardrail status card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = ClaudeTerracotta.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, ClaudeTerracotta.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Outlined.VerifiedUser, contentDescription = null, tint = ClaudeTerracotta)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Strict Study-Only Guardrail: LOCKED ON",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "Every AI chat (cloud & on-device) refuses off-topic requests and stays focused on your exam and syllabus.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 1-Hour activity & third-party audit card
        val overHour = activeSessionMin >= 60
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (overHour) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            border = BorderStroke(
                1.dp,
                if (overHour) MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                else MaterialTheme.colorScheme.outlineVariant
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    Icons.Outlined.HourglassBottom,
                    contentDescription = null,
                    tint = if (overHour) MaterialTheme.colorScheme.error else ClaudeTerracotta
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        when {
                            guardStatus.chatsLocked -> "ALL CHATS LOCKED (Backed up to Downloads)"
                            guardStatus.probationActive -> "5-Min Strict Timer Active (Strike ${guardStatus.violationCount}/3)"
                            overHour -> "1-Hour Audit ACTIVE (${activeSessionMin}m elapsed)"
                            else -> "1-Hour Audit Guard (${activeSessionMin}m / 60m • Strikes: ${guardStatus.violationCount}/3)"
                        },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                    Text(
                        when {
                            guardStatus.chatsLocked -> "Repeated third-party tasks triggered lockdown. Backup saved to ${guardStatus.lockBackupLocation}. Offline Study Hub remains available."
                            guardStatus.probationActive -> "You repeatedly attempted third-party tasks. You are on a 5-minute strict timer — one more attempt backs up files to Downloads and LOCKS ALL CHATS."
                            else -> "Past 1 hour, only real study continues. Repeated third-party tasks trigger a 5-minute strict timer, then back up files to Downloads and LOCK ALL CHATS."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Snapshot stats
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Today", "${todayMin}m", Icons.Outlined.Timer, Modifier.weight(1f).clickable { onOpenFocus() })
            StatTile("Streak", "${streak}d", Icons.Outlined.LocalFireDepartment, Modifier.weight(1f).clickable { onOpenFocus() })
            StatTile("Due", "$dueCards", Icons.Outlined.Style, Modifier.weight(1f).clickable { onOpenPractice() })
            StatTile("Mistakes", "$unresolvedMistakes", Icons.Outlined.ErrorOutline, Modifier.weight(1f).clickable { onOpenPractice() })
        }

        // Exam mode picker
        Text("Exam Mode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ExamMode.entries.forEach { mode ->
                FilterChip(
                    selected = config.examMode == mode,
                    onClick = { StudyTutorPolicy.update { it.copy(examMode = mode) } },
                    label = { Text(mode.label, fontSize = 12.sp) }
                )
            }
        }

        // Tutor style picker
        Text("Tutor Teaching Style", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TutorStyle.entries.forEach { style ->
                FilterChip(
                    selected = config.tutorStyle == style,
                    onClick = { StudyTutorPolicy.update { it.copy(tutorStyle = style) } },
                    label = { Text(style.label, fontSize = 12.sp) }
                )
            }
        }

        // Active focus scope
        Text("Active Subject & Chapter", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = subject,
                onValueChange = { subject = it },
                label = { Text("Subject") },
                placeholder = { Text("e.g. Organic Chemistry") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = chapter,
                onValueChange = { chapter = it },
                label = { Text("Chapter") },
                placeholder = { Text("e.g. Isomerism") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }
        if (config.examMode == ExamMode.CUSTOM) {
            OutlinedTextField(
                value = customNote,
                onValueChange = { customNote = it },
                label = { Text("Custom syllabus / exam notes") },
                placeholder = { Text("Topics, exam date, marking scheme...") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Button(
            onClick = {
                StudyTutorPolicy.update {
                    it.copy(activeSubject = subject, activeChapter = chapter, customSyllabusNote = customNote)
                }
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Save Tutor Focus")
        }

        // 7 Built-in Study Drills from default skill (jee-study-tutor)
        val skillContext = LocalContext.current
        Text("Default Skill Drills (jee-study-tutor)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ai.antigem.data.study.DefaultStudySkill.drills.forEach { drill ->
                AssistChip(
                    onClick = {
                        val refBody = ai.antigem.data.study.DefaultStudySkill.readDrillPrompt(skillContext, drill.fileName)
                        val prompt = if (!refBody.isNullOrBlank()) {
                            "${drill.starterPrompt}\n\n[Drill ${drill.id} instructions]\n$refBody"
                        } else {
                            drill.starterPrompt
                        }
                        onOpenTutorChat(prompt)
                    },
                    label = { Text("${drill.id} • ${drill.title}", fontSize = 12.sp) }
                )
            }
        }

        // Quick AI Tutor starters
        Text("Quick Study Actions", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        val scopeLabel = listOf(subject, chapter).filter { it.isNotBlank() }.joinToString(" — ").ifBlank { "this topic" }
        val starters = listOf(
            "Generate 5 MCQs (importable JSON)" to "Create 5 ${config.examMode.label}-level MCQs on $scopeLabel as an importable StudyGem JSON array (subject, topic, question, options, correctIndex, explanation).",
            "Generate 6 Flashcards (importable JSON)" to "Create 6 high-yield flashcards for $scopeLabel as an importable StudyGem JSON array (deck, front, back) using LaTeX/mhchem where helpful.",
            "Give me a 1-page Formula Sheet" to "Write a concise high-yield revision & formula sheet for $scopeLabel formatted with clean Markdown and LaTeX.",
            "Quiz me step-by-step" to "Quiz me one question at a time on $scopeLabel. Wait for my answer before revealing the solution or hint."
        )
        starters.forEach { (title, prompt) ->
            OutlinedCard(
                modifier = Modifier.fillMaxWidth().clickable { onOpenTutorChat(prompt) },
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(title, fontWeight = FontWeight.Medium, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Icon(Icons.Outlined.ArrowForward, contentDescription = null, tint = ClaudeTerracotta, modifier = Modifier.size(18.dp))
                }
            }
        }

        OutlinedButton(
            onClick = onOpenNotes,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Outlined.EditNote, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Open Study Notes & To-Dos")
        }

        // Security controls: Accountability PIN, Independent LLM Auditor, Permanent Audit Log
        var showPinDialog by remember { mutableStateOf(false) }
        var showAuditorDialog by remember { mutableStateOf(false) }
        var showAuditLog by remember { mutableStateOf(false) }
        val auditLines by ai.antigem.data.study.StudyAuditLog.recent.collectAsState()

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showPinDialog = true }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Outlined.Pin, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (config.hasPin) "PIN: ON" else "Set PIN", fontSize = 12.sp)
            }
            OutlinedButton(onClick = { showAuditorDialog = true }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Outlined.Policy, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Auditor", fontSize = 12.sp)
            }
            OutlinedButton(onClick = { showAuditLog = true }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Outlined.History, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Log", fontSize = 12.sp)
            }
        }

        if (showPinDialog) {
            var currentPin by remember { mutableStateOf("") }
            var newPin by remember { mutableStateOf("") }
            var pinErr by remember { mutableStateOf<String?>(null) }
            AlertDialog(
                onDismissRequest = { showPinDialog = false },
                title = { Text(if (config.hasPin) "Change / Clear Accountability PIN" else "Set Accountability PIN") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (config.hasPin) {
                            OutlinedTextField(currentPin, { currentPin = it.filter(Char::isDigit).take(8) }, label = { Text("Current PIN") }, singleLine = true)
                        }
                        OutlinedTextField(newPin, { newPin = it.filter(Char::isDigit).take(8) }, label = { Text("New PIN (4–8 digits, blank clears)") }, singleLine = true)
                        pinErr?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (config.hasPin && !StudyTutorPolicy.verifyPin(currentPin)) {
                            pinErr = "Wrong current PIN"
                        } else if (newPin.isNotEmpty() && newPin.length < 4) {
                            pinErr = "Use 4–8 digits"
                        } else {
                            StudyTutorPolicy.setPin(newPin)
                            showPinDialog = false
                        }
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { showPinDialog = false }) { Text("Cancel") } }
            )
        }

        if (showAuditorDialog) {
            var url by remember { mutableStateOf(config.auditorEndpoint) }
            var key by remember { mutableStateOf(config.auditorApiKey) }
            var model by remember { mutableStateOf(config.auditorModel) }
            AlertDialog(
                onDismissRequest = { showAuditorDialog = false },
                title = { Text("Independent LLM Auditor (Optional)") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Offline rubric audit always runs. Optionally connect a separate OpenAI-compatible API so another model verifies study sessions independently.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(url, { url = it }, label = { Text("Base URL (e.g. https://api.openai.com/v1)") }, singleLine = true)
                        OutlinedTextField(key, { key = it }, label = { Text("API Key") }, singleLine = true)
                        OutlinedTextField(model, { model = it }, label = { Text("Model (e.g. gpt-4o-mini)") }, singleLine = true)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        StudyTutorPolicy.update { it.copy(auditorEndpoint = url, auditorApiKey = key, auditorModel = model) }
                        showAuditorDialog = false
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { showAuditorDialog = false }) { Text("Cancel") } }
            )
        }

        if (showAuditLog) {
            AlertDialog(
                onDismissRequest = { showAuditLog = false },
                title = { Text("Accountability Log (Read-Only)") },
                text = {
                    Column(modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Mirrored to Downloads/StudyGem_Archive/audit_log.txt", style = MaterialTheme.typography.labelSmall, color = ClaudeTerracotta)
                        if (auditLines.isEmpty()) {
                            Text("No events logged yet.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            auditLines.forEach { line ->
                                Text(line, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showAuditLog = false }) { Text("Close") } }
            )
        }
    }
}

@Composable
internal fun StatTile(label: String, value: String, icon: ImageVector, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(icon, contentDescription = label, tint = ClaudeTerracotta, modifier = Modifier.size(18.dp))
            Text(value, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
