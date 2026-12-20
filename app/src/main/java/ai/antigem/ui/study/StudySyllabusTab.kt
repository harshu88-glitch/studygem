package ai.antigem.ui.study

import ai.antigem.data.study.ChapterStatus
import ai.antigem.data.study.ExamMode
import ai.antigem.data.study.StudyRepository
import ai.antigem.data.study.StudyTutorPolicy
import ai.antigem.theme.ClaudeTerracotta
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Editable exam syllabus tracker (JEE / NEET / Boards / Custom).
 * Tap a chapter status badge to cycle progress; tap the Tutor icon to open AI chat scoped to it.
 */
@Composable
fun StudySyllabusTab(
    onAskTutorForChapter: (subject: String, chapter: String) -> Unit
) {
    val tutorConfig by StudyTutorPolicy.config.collectAsState()
    val data by StudyRepository.data.collectAsState()

    var selectedExam by remember(tutorConfig.examMode) {
        mutableStateOf(
            when (tutorConfig.examMode) {
                ExamMode.NEET -> "neet"
                ExamMode.BOARDS -> "boards"
                ExamMode.CUSTOM -> "custom"
                else -> "jee"
            }
        )
    }

    val examChapters = remember(data.chapters, selectedExam) {
        data.chapters.filter { it.exam.equals(selectedExam, ignoreCase = true) }
    }
    val subjects = remember(examChapters) { listOf("All") + examChapters.map { it.subject }.distinct() }
    var selectedSubject by remember(selectedExam) { mutableStateOf("All") }
    val visible = remember(examChapters, selectedSubject) {
        if (selectedSubject == "All") examChapters else examChapters.filter { it.subject == selectedSubject }
    }

    val masteredCount = examChapters.count { it.status == ChapterStatus.MASTERED }
    val pct = if (examChapters.isEmpty()) 0f else masteredCount.toFloat() / examChapters.size.toFloat()

    var showAdd by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Exam switcher
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf("jee" to "JEE", "neet" to "NEET", "boards" to "Boards", "custom" to "Custom").forEach { (id, label) ->
                FilterChip(
                    selected = selectedExam == id,
                    onClick = { selectedExam = id },
                    label = { Text(label, fontSize = 12.sp) }
                )
            }
        }

        // Progress overview
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${selectedExam.uppercase()} Syllabus Mastery", fontWeight = FontWeight.SemiBold)
                    Text("$masteredCount / ${examChapters.size}", color = ClaudeTerracotta, fontWeight = FontWeight.Bold)
                }
                LinearProgressIndicator(
                    progress = { pct },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = ClaudeTerracotta
                )
            }
        }

        // Subject filter + Add button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                subjects.forEach { subj ->
                    FilterChip(
                        selected = selectedSubject == subj,
                        onClick = { selectedSubject = subj },
                        label = { Text(subj, fontSize = 12.sp) }
                    )
                }
            }
            IconButton(onClick = { showAdd = true }) {
                Icon(Icons.Outlined.AddCircleOutline, contentDescription = "Add chapter", tint = ClaudeTerracotta)
            }
        }

        if (visible.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                Text("No chapters yet. Tap + to add your syllabus.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            visible.forEach { ch ->
                val statusColor = when (ch.status) {
                    ChapterStatus.NOT_STARTED -> MaterialTheme.colorScheme.onSurfaceVariant
                    ChapterStatus.LEARNING -> Color(0xFF1565C0)
                    ChapterStatus.PRACTICED -> Color(0xFFEF6C00)
                    ChapterStatus.MASTERED -> Color(0xFF2E7D32)
                    ChapterStatus.REVISION_DUE -> Color(0xFFD32F2F)
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(ch.name, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                            Text(
                                "${ch.subject}  •  Rev: ${ch.revisionCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = statusColor.copy(alpha = 0.14f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { StudyRepository.cycleChapterStatus(ch.id) }
                        ) {
                            Text(
                                ch.status.label,
                                color = statusColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        IconButton(
                            onClick = { onAskTutorForChapter(ch.subject, ch.name) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Outlined.Psychology, contentDescription = "Study with Tutor", tint = ClaudeTerracotta, modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { StudyRepository.deleteChapter(ch.id) },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Delete", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        var subject by remember { mutableStateOf(if (selectedSubject == "All") "Physics" else selectedSubject) }
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Add Chapter (${selectedExam.uppercase()})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(subject, { subject = it }, label = { Text("Subject") }, singleLine = true)
                    OutlinedTextField(name, { name = it }, label = { Text("Chapter Name") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(enabled = subject.isNotBlank() && name.isNotBlank(), onClick = {
                    StudyRepository.addChapter(selectedExam, subject, name)
                    showAdd = false
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Cancel") } }
        )
    }
}
