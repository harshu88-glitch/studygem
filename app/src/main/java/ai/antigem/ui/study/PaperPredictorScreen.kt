package ai.antigem.ui.study

import ai.antigem.data.study.PaperPredictorRepository
import ai.antigem.data.study.StudyPdfExporter
import ai.antigem.theme.ClaudeTerracotta
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import java.io.File

/**
 * Paper Prediction Screen (available in Settings -> Paper Prediction AND Study Hub):
 * (1) Upload PYQs / previous papers
 * (2) Upload study notes
 * (3) Optional text field for student clues / teacher hints
 * Shows Smart Confidence & Weightage Table, sends prediction prompt to AI Tutor,
 * and exports TRUE Android PDFs (Predicted Question Paper + Answer Key) to Downloads/StudyGem_Archive/.
 */
@Composable
fun PaperPredictorScreen(
    onOpenTutorWithPrediction: ((prompt: String, attachments: List<String>) -> Unit)? = null
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { PaperPredictorRepository.init(context) }

    val sources by PaperPredictorRepository.sources.collectAsState()
    val hint by PaperPredictorRepository.studentHint.collectAsState()
    val targetExam by PaperPredictorRepository.targetExam.collectAsState()
    val lastPaper by PaperPredictorRepository.lastPaper.collectAsState()
    val weightage = remember(targetExam, hint) { PaperPredictorRepository.computeWeightageTable() }

    var feedback by remember { mutableStateOf<String?>(null) }
    var pasteJson by remember { mutableStateOf("") }
    var showImportDialog by remember { mutableStateOf(false) }

    var pendingKind by remember { mutableStateOf("pyq") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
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
                feedback = "Added ${if (pendingKind == "pyq") "PYQ paper" else "notes"}: $rawName"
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
        Text("Exam Paper Predictor", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "Upload reference PYQs + notes + optional hints. StudyGem builds a Confidence & Weightage Table and exports a printable Predicted Paper & Answer Key PDF.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        feedback?.let { msg ->
            Surface(shape = RoundedCornerShape(10.dp), color = ClaudeTerracotta.copy(alpha = 0.14f), modifier = Modifier.fillMaxWidth()) {
                Text(msg, modifier = Modifier.padding(10.dp), fontSize = 12.sp, color = ClaudeTerracotta, fontWeight = FontWeight.Medium)
            }
        }

        // Target exam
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

        // (3) Optional clue / hint field
        OutlinedTextField(
            value = hint,
            onValueChange = { PaperPredictorRepository.setHint(it) },
            label = { Text("3. Optional clues / hints (teacher tips, deleted syllabus)") },
            placeholder = { Text("e.g. Focus on Rotational Motion & GOC; skip Solid State") },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth()
        )

        // Smart Confidence & Weightage Table
        Text("Smart Confidence & Weightage Table", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                weightage.take(8).forEach { w ->
                    val badgeColor = when (w.confidence) {
                        "High" -> Color(0xFFD32F2F)
                        "Medium" -> Color(0xFFEF6C00)
                        else -> Color(0xFF2E7D32)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(shape = RoundedCornerShape(6.dp), color = badgeColor.copy(alpha = 0.14f)) {
                            Text(w.confidence.uppercase(), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = badgeColor, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text("${w.subject} • ${w.topic}", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Text(w.reason, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("~${w.predictedMarks}m", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ClaudeTerracotta)
                    }
                }
            }
        }

        // Actions: Predict with AI + Parse JSON + Export PDFs
        Button(
            onClick = {
                val prompt = PaperPredictorRepository.buildPredictionPrompt()
                val paths = sources.map { it.path }
                if (onOpenTutorWithPrediction != null) {
                    onOpenTutorWithPrediction(prompt, paths)
                } else {
                    val draft = PaperPredictorRepository.buildFallbackDraftPaper()
                    StudyPdfExporter.exportPredictedPaper(context, draft, includeAnswerKey = false)
                        .onSuccess { feedback = "Saved draft PDF to ${it.displayPath}" }
                        .onFailure { feedback = "PDF failed: ${it.message}" }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (onOpenTutorWithPrediction != null) "Predict Next Paper with AI" else "Generate Draft Predicted PDF")
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { showImportDialog = true },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) { Text("Paste AI JSON", fontSize = 12.sp) }
            OutlinedButton(
                onClick = {
                    val paper = lastPaper ?: PaperPredictorRepository.buildFallbackDraftPaper()
                    StudyPdfExporter.exportPredictedPaper(context, paper, includeAnswerKey = false)
                        .onSuccess { feedback = "Exported Question Paper PDF:\n${it.displayPath}" }
                        .onFailure { feedback = "Export failed: ${it.message}" }
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) { Text("Paper PDF", fontSize = 12.sp) }
            OutlinedButton(
                onClick = {
                    val paper = lastPaper ?: PaperPredictorRepository.buildFallbackDraftPaper()
                    StudyPdfExporter.exportPredictedPaper(context, paper, includeAnswerKey = true)
                        .onSuccess { feedback = "Exported Answer Key PDF:\n${it.displayPath}" }
                        .onFailure { feedback = "Export failed: ${it.message}" }
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) { Text("Key PDF", fontSize = 12.sp) }
        }
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Import Predicted Paper JSON") },
            text = {
                OutlinedTextField(
                    value = pasteJson,
                    onValueChange = { pasteJson = it },
                    label = { Text("Paste AI ```json paper object") },
                    minLines = 5,
                    maxLines = 9,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    PaperPredictorRepository.importPredictedPaperJson(pasteJson)
                        .onSuccess { p ->
                            feedback = "Loaded predicted paper: ${p.title} (${p.questions.size} questions). Ready to export PDFs!"
                            showImportDialog = false
                            pasteJson = ""
                        }
                        .onFailure { feedback = "Import failed: ${it.message}" }
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { showImportDialog = false }) { Text("Cancel") } }
        )
    }
}
