package ai.antigem.ui.study

import ai.antigem.data.study.ExamEngineRepository
import ai.antigem.data.study.StudyActivityKind
import ai.antigem.data.study.StudyActivityTracker
import ai.antigem.data.study.StudyPdfExporter
import ai.antigem.theme.ClaudeTerracotta
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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

/**
 * Student Report Card + Activity-Aware Background Study Calculator:
 * - Overall Grade, Percentile band, Integrity Trust Score
 * - Subject Accuracy vs Speed Quadrant breakdown
 * - Weak-Topic Heatmap (tap to launch Tutor drill)
 * - True Android PDF Export & Parent / Accountability Share Export
 * - Full daily background time tracker + 1-tap AI Daily Report
 */
@Composable
fun StudyReportCardScreen(
    onOpenTutorChat: (String) -> Unit
) {
    val context = LocalContext.current
    val activity by StudyActivityTracker.today.collectAsState()
    val card = remember(activity.totalSeconds) { ExamEngineRepository.computeReportCard() }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        statusMessage?.let { msg ->
            Surface(shape = RoundedCornerShape(12.dp), color = ClaudeTerracotta.copy(alpha = 0.14f), modifier = Modifier.fillMaxWidth()) {
                Text(msg, modifier = Modifier.padding(12.dp), fontSize = 12.sp, color = ClaudeTerracotta, fontWeight = FontWeight.Medium)
            }
        }

        // Overall Report Card hero
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
            Row(
                modifier = Modifier.padding(18.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(ClaudeTerracotta),
                    contentAlignment = Alignment.Center
                ) {
                    Text(card.overallGrade, fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Student Report Card", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(card.estimatedPercentileBand, fontSize = 12.sp, color = ClaudeTerracotta, fontWeight = FontWeight.SemiBold)
                    Text("Accuracy ${card.overallAccuracy}% • Integrity ${card.integrityScore}/100 • Streak ${card.currentStreakDays}d", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // PDF Export & Parent / Accountability Share
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    StudyPdfExporter.exportReportCard(context, card)
                        .onSuccess { statusMessage = "Saved PDF to ${it.displayPath}" }
                        .onFailure { statusMessage = "PDF export failed: ${it.message}" }
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Outlined.PictureAsPdf, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Export PDF", fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = {
                    val exported = StudyPdfExporter.exportReportCard(context, card).getOrNull()
                    val summary = "StudyGem Report Card: Grade ${card.overallGrade} (${card.estimatedPercentileBand}), " +
                        "Accuracy ${card.overallAccuracy}%, Integrity ${card.integrityScore}/100, " +
                        "Studied today: ${StudyActivityTracker.formatDuration(activity.totalSeconds)}."
                    StudyPdfExporter.shareReport(context, "StudyGem Student Report Card", summary, exported?.shareUri)
                    statusMessage = "Opened Parent / Accountability Share sheet"
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Outlined.Share, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Parent Share", fontSize = 12.sp)
            }
        }

        // Background Study Calculator
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Today's Study Calculator", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        StudyActivityTracker.formatDuration(activity.totalSeconds),
                        color = ClaudeTerracotta,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
                if (activity.idlePaused) {
                    Text("Paused (idle 3m+ — touch screen to resume)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val totalSec = activity.totalSeconds.coerceAtLeast(1L)
                StudyActivityKind.entries.forEach { k ->
                    val sec = activity.secondsByActivity[k] ?: 0L
                    if (sec > 0L) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(k.label, fontSize = 12.sp)
                                Text(StudyActivityTracker.formatDuration(sec), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                            LinearProgressIndicator(
                                progress = { (sec.toFloat() / totalSec.toFloat()).coerceIn(0.03f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                color = ClaudeTerracotta
                            )
                        }
                    }
                }
                FilledTonalButton(
                    onClick = { onOpenTutorChat(StudyActivityTracker.buildAiDailyReportPrompt()) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Generate Full AI Daily Study Report", fontSize = 12.sp)
                }
            }
        }

        // Subject Accuracy vs Speed Quadrant
        Text("Subjects & Accuracy/Speed Quadrant", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        card.subjects.forEach { row ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(shape = RoundedCornerShape(8.dp), color = ClaudeTerracotta.copy(alpha = 0.16f)) {
                        Text(row.grade, color = ClaudeTerracotta, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(row.subject, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("${row.quadrant} • Acc ${row.accuracyPercent}% • Syllabus ${row.chaptersMastered}/${row.chaptersTotal}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (row.weakTopics.isNotEmpty()) {
                            Text("Weak: ${row.weakTopics.joinToString(", ")}", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }

        // Weak-Topic Heatmap
        if (card.weakTopicHeatmap.isNotEmpty()) {
            Text("Weak-Topic Priority Heatmap", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            card.weakTopicHeatmap.forEach { (topic, sev) ->
                val heatColor = when {
                    sev >= 75 -> Color(0xFFD32F2F)
                    sev >= 50 -> Color(0xFFEF6C00)
                    else -> Color(0xFFF9A825)
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = heatColor.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth().clickable {
                        onOpenTutorChat("I keep making mistakes in **$topic** (priority $sev/100). Run a targeted diagnostic drill and fix my core gap.")
                    }
                ) {
                    Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(topic, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Text("Drill ($sev)", color = heatColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
