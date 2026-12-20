package ai.antigem.ui.study

import ai.antigem.data.study.ExamProctorMonitor
import ai.antigem.data.study.PaperPredictorRepository
import ai.antigem.data.study.StudyPdfExporter
import ai.antigem.theme.ClaudeTerracotta
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.io.File

/**
 * Automated Paper Prediction Screen (StudyGem v4):
 * (1) Upload PYQs / previous papers
 * (2) Upload study notes
 * (3) Optional clue / hint text field
 * Tap ONE button -> automatically predicts next paper (via configured AI API OR smart offline
 * weightage engine) AND exports BOTH Question Paper PDF + Answer Key PDF to Downloads/StudyGem_Archive/.
 * ZERO manual chat sending or JSON copy-pasting required!
 */
@Composable
fun PaperPredictorScreen(
    onOpenTutorWithPrediction: ((prompt: String, attachments: List<String>) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { PaperPredictorRepository.init(context) }

    val sources by PaperPredictorRepository.sources.collectAsState()
    val hint by PaperPredictorRepository.studentHint.collectAsState()
    val targetExam by PaperPredictorRepository.targetExam.collectAsState()
    val lastPaper by PaperPredictorRepository.lastPaper.collectAsState()
    val weightage = remember(targetExam, hint, sources) { PaperPredictorRepository.computeWeightageTable() }

    var feedback by remember { mutableStateOf<String?>(null) }
    var isGenerating by remember { mutableStateOf(false) }
    var lastQuestionPdfUri by remember { mutableStateOf<Uri?>(null) }
    var lastKeyPdfUri by remember { mutableStateOf<Uri?>(null) }

    var pendingKind by remember { mutableStateOf("pyq") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        ExamProctorMonitor.suspendForSystemPicker(false)
        if (uri != null) {
            runCatching {
                val dir = File(context.filesDir, "study/predictor").apply { mkdirs() }
                val rawName = uri.lastPathSegment?.substringAfterLast('/')?.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    ?: "${pendingKind}_${System.currentTimeMillis()}"
                val dest = File(dir, "${System.currentTimeMillis()}_$rawName")
                context.contentResolver.openInputStream(uri)?.use { inp ->
                    dest.outputStream().use { out -> inp.copyTo(out) }
                }
                PaperPredictorRepository.addSource(rawName, dest.absolutePath, pendingKind)
                feedback = "Uploaded ${if (pendingKind == "pyq") "PYQ paper" else "notes"}: $rawName"
            }.onFailure { feedback = "Upload failed: ${it.message}" }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Automated Paper Predictor", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "One-tap prediction & PDF export — NO copying JSON. Uses your uploaded PYQs, notes, hints, and weak-topic mistakes automatically.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        feedback?.let { msg ->
            Surface(shape = RoundedCornerShape(12.dp), color = ClaudeTerracotta.copy(alpha = 0.14f), modifier = Modifier.fillMaxWidth()) {
                Text(msg, modifier = Modifier.padding(12.dp), fontSize = 12.sp, color = ClaudeTerracotta, fontWeight = FontWeight.Medium)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("JEE", "NEET", "BOARDS").forEach { ex ->
                FilterChip(
                    selected = targetExam.equals(ex, true),
                    onClick = { PaperPredictorRepository.setTargetExam(ex) },
                    label = { Text(ex, fontSize = 12.sp) }
                )
            }
        }

        // (1) Upload PYQs + (2) Upload Notes
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = {
                    pendingKind = "pyq"
                    ExamProctorMonitor.suspendForSystemPicker(true)
                    picker.launch(arrayOf("application/pdf", "image/*", "text/*"))
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Outlined.UploadFile, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("1. Upload PYQs", fontSize = 12.sp)
            }
            FilledTonalButton(
                onClick = {
                    pendingKind = "note"
                    ExamProctorMonitor.suspendForSystemPicker(true)
                    picker.launch(arrayOf("application/pdf", "image/*", "text/*"))
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Outlined.NoteAdd, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("2. Upload Notes", fontSize = 12.sp)
            }
        }

        if (sources.isNotEmpty()) {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    sources.forEach { src ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (src.kind == "pyq") "[PYQ]" else "[NOTE]", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = ClaudeTerracotta)
                            Spacer(Modifier.width(6.dp))
                            Text(src.name, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                            IconButton(onClick = { PaperPredictorRepository.removeSource(src.id) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Outlined.Close, null, Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        // (3) Optional clue / hint
        OutlinedTextField(
            value = hint,
            onValueChange = { PaperPredictorRepository.setHint(it) },
            label = { Text("3. Optional clues / hints (teacher tips, deleted syllabus)") },
            placeholder = { Text("e.g. Heavy weight on Rotational Motion & GOC") },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth()
        )

        // Visual Confidence & Weightage Table
        Text("Smart Confidence & Weightage Table", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                weightage.take(8).forEach { w ->
                    val badgeColor = when (w.confidence) {
                        "High" -> Color(0xFFD32F2F)
                        "Medium" -> Color(0xFFEF6C00)
                        else -> Color(0xFF2E7D32)
                    }
                    val fillFrac = when (w.confidence) { "High" -> 0.92f; "Medium" -> 0.6f; else -> 0.32f }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(shape = RoundedCornerShape(6.dp), color = badgeColor.copy(alpha = 0.14f)) {
                                Text(w.confidence.uppercase(), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = badgeColor, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                            Text("${w.subject} • ${w.topic}", fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Text("~${w.predictedMarks}m", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ClaudeTerracotta)
                        }
                        Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(fillFrac).clip(RoundedCornerShape(3.dp)).background(badgeColor))
                        }
                    }
                }
            }
        }

        // PRIMARY 1-TAP AUTOMATED ACTION
        Button(
            enabled = !isGenerating,
            onClick = {
                isGenerating = true
                feedback = "Generating predicted paper & exporting both PDFs..."
                scope.launch {
                    val res = PaperPredictorRepository.predictAndExportAutomatically(context)
                    isGenerating = false
                    res.onSuccess { out ->
                        lastQuestionPdfUri = out.questionPaperPdf.shareUri
                        lastKeyPdfUri = out.answerKeyPdf.shareUri
                        val modeStr = if (out.usedAiApi) "AI API" else "Smart Offline Weightage Engine"
                        feedback = "Done! ($modeStr, ${out.paper.questions.size} questions)\n" +
                            "• Paper: ${out.questionPaperPdf.displayPath}\n" +
                            "• Key: ${out.answerKeyPdf.displayPath}"
                    }.onFailure {
                        feedback = "Generation failed: ${it.message}"
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(vertical = 14.dp)
        ) {
            if (isGenerating) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
            } else {
                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(if (isGenerating) "Predicting & Exporting PDFs..." else "Predict & Export Both PDFs (1-Tap)", fontWeight = FontWeight.SemiBold)
        }

        if (lastQuestionPdfUri != null || lastKeyPdfUri != null) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                lastQuestionPdfUri?.let { uri ->
                    OutlinedButton(
                        onClick = { StudyPdfExporter.shareReport(context, "Predicted Question Paper", lastPaper?.title ?: "Predicted Paper", uri) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Share Paper PDF", fontSize = 12.sp) }
                }
                lastKeyPdfUri?.let { uri ->
                    OutlinedButton(
                        onClick = { StudyPdfExporter.shareReport(context, "Predicted Answer Key", "Answer Key & Solutions", uri) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Share Key PDF", fontSize = 12.sp) }
                }
            }
        }
    }
}
