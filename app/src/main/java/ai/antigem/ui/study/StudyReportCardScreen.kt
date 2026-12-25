package ai.antigem.ui.study

import ai.antigem.data.study.ExamEngineRepository
import ai.antigem.data.study.MockTestRepository
import ai.antigem.data.study.StudyActivityKind
import ai.antigem.data.study.StudyActivityTracker
import ai.antigem.data.study.StudyPdfExporter
import ai.antigem.data.study.StudyRepository
import ai.antigem.theme.ClaudeTerracotta
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Rich visual Student Report Card dashboard (StudyGem v4):
 * - Circular Grade / Accuracy gauge ring + Integrity & Streak badges
 * - Color-coded Subject Performance Bar Chart (Physics/Chemistry/Maths/Biology)
 * - 2D Accuracy vs. Speed Scatter Quadrant Plot (Compose Canvas)
 * - Exam Score Trend Sparkline
 * - Visual Weak-Topic Heatmap tile grid (tap to drill)
 * - Stacked Activity Donut + bars for Today's Background Study Calculator
 * - Styled True Android PDF Export & Parent / Accountability Share
 *
 * Bug #4 FIXED: Reactively recomputes whenever exams, mock tests, mistakes, OR study time change.
 */
@Composable
fun StudyReportCardScreen(
    onOpenTutorChat: (String) -> Unit
) {
    val context = LocalContext.current
    val activity by StudyActivityTracker.today.collectAsState()
    val examRecords by ExamEngineRepository.records.collectAsState()
    val mockResults by MockTestRepository.results.collectAsState()
    val studyData by StudyRepository.data.collectAsState()

    val card = remember(activity.totalSeconds, examRecords, mockResults, studyData) {
        ExamEngineRepository.computeReportCard()
    }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        statusMessage?.let { msg ->
            Surface(shape = RoundedCornerShape(12.dp), color = ClaudeTerracotta.copy(alpha = 0.14f), modifier = Modifier.fillMaxWidth()) {
                Text(msg, modifier = Modifier.padding(12.dp), fontSize = 12.sp, color = ClaudeTerracotta, fontWeight = FontWeight.Medium)
            }
        }

        // HERO: Circular Grade & Accuracy Gauge
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        ) {
            Row(
                modifier = Modifier.padding(18.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                val track = MaterialTheme.colorScheme.surfaceVariant
                Box(modifier = Modifier.size(104.dp), contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawArc(track, -90f, 360f, false, style = Stroke(12.dp.toPx(), cap = StrokeCap.Round))
                        drawArc(ClaudeTerracotta, -90f, 360f * (card.overallAccuracy / 100f).coerceIn(0.03f, 1f), false, style = Stroke(12.dp.toPx(), cap = StrokeCap.Round))
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(card.overallGrade, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = ClaudeTerracotta)
                        Text(
                            "${card.overallAccuracy}%",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Student Report Card", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text(card.estimatedPercentileBand, fontSize = 12.sp, color = ClaudeTerracotta, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MiniBadge("Trust ${card.integrityScore}", Color(0xFF16A34A))
                        MiniBadge("${card.currentStreakDays}d Streak", Color(0xFF2979FF))
                    }
                }
            }
        }

        // PDF & Share Actions
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    StudyPdfExporter.exportReportCard(context, card)
                        .onSuccess { statusMessage = "Saved styled PDF to ${it.displayPath}" }
                        .onFailure { statusMessage = "PDF failed: ${it.message}" }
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

        // SUBJECT BAR CHART
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Subject Mastery Chart", style = MaterialTheme.typography.titleMedium)
                card.subjects.forEach { s ->
                    val col = subjectColor(s.subject)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${s.subject}  (${s.grade})", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${s.accuracyPercent}%  •  ${s.quadrant}",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = col,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Box(
                            modifier = Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Box(
                                modifier = Modifier.fillMaxHeight().fillMaxWidth((s.accuracyPercent / 100f).coerceIn(0.03f, 1f))
                                    .clip(RoundedCornerShape(6.dp)).background(col)
                            )
                        }
                    }
                }
            }
        }

        // 2D ACCURACY vs SPEED QUADRANT SCATTER PLOT
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Accuracy vs. Speed Quadrant", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                val gridLine = MaterialTheme.colorScheme.outlineVariant
                Box(modifier = Modifier.fillMaxWidth().height(180.dp)) {
                    Canvas(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                        val w = size.width
                        val h = size.height
                        drawLine(gridLine, Offset(0f, h / 2f), Offset(w, h / 2f), strokeWidth = 2f)
                        drawLine(gridLine, Offset(w / 2f, 0f), Offset(w / 2f, h), strokeWidth = 2f)
                        card.subjects.forEach { s ->
                            val x = if (s.avgSecondsPerQ <= 0) w * 0.5f else (s.avgSecondsPerQ / 220f).coerceIn(0.08f, 0.92f) * w
                            val y = (1f - (s.accuracyPercent / 100f).coerceIn(0.08f, 0.92f)) * h
                            val col = subjectColor(s.subject)
                            drawCircle(col.copy(alpha = 0.25f), radius = 16.dp.toPx(), center = Offset(x, y))
                            drawCircle(col, radius = 7.dp.toPx(), center = Offset(x, y))
                        }
                    }
                    Text("Fast & Accurate", fontSize = 9.sp, color = Color(0xFF16A34A), modifier = Modifier.align(Alignment.TopStart).padding(6.dp))
                    Text("Slow & Accurate", fontSize = 9.sp, color = Color(0xFF2979FF), modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
                    Text("Fast & Careless", fontSize = 9.sp, color = Color(0xFFEA580C), modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
                    Text("Slow & Stuck", fontSize = 9.sp, color = Color(0xFFDC2626), modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    card.subjects.forEach { s ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(subjectColor(s.subject)))
                            Text(s.subject.take(4), fontSize = 10.sp)
                        }
                    }
                }
            }
        }

        // EXAM TREND SPARKLINE
        val trendPoints = examRecords.take(8).reversed().map { it.accuracyPercent }
        if (trendPoints.size >= 2) {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Exam Accuracy Trend (${trendPoints.size} attempts)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Canvas(modifier = Modifier.fillMaxWidth().height(90.dp)) {
                        val stepX = size.width / (trendPoints.size - 1).coerceAtLeast(1)
                        val path = Path()
                        trendPoints.forEachIndexed { idx, pct ->
                            val x = idx * stepX
                            val y = size.height * (1f - (pct / 100f).coerceIn(0f, 1f))
                            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            drawCircle(ClaudeTerracotta, radius = 4.dp.toPx(), center = Offset(x, y))
                        }
                        drawPath(path, ClaudeTerracotta, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
                    }
                }
            }
        }

        // TODAY'S STUDY CALCULATOR (Visual Donut + Activity Breakdown)
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Today's Study Calculator", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(StudyActivityTracker.formatDuration(activity.totalSeconds), color = ClaudeTerracotta, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                }
                val entries = StudyActivityKind.entries.map { it to (activity.secondsByActivity[it] ?: 0L) }.filter { it.second > 0L }
                val totalSec = activity.totalSeconds.coerceAtLeast(1L).toFloat()
                val palette = listOf(Color(0xFF2979FF), Color(0xFF00A854), Color(0xFFF59E0B), Color(0xFF9333EA), ClaudeTerracotta, Color(0xFF00838F))
                if (entries.isNotEmpty()) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Canvas(modifier = Modifier.size(92.dp)) {
                            var start = -90f
                            entries.forEachIndexed { idx, (_, sec) ->
                                val sweep = (sec / totalSec) * 360f
                                drawArc(palette[idx % palette.size], start, sweep, false, topLeft = Offset(8f, 8f), size = Size(size.width - 16f, size.height - 16f), style = Stroke(14.dp.toPx()))
                                start += sweep
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            entries.take(5).forEachIndexed { idx, (kind, sec) ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(palette[idx % palette.size]))
                                    Text(kind.label, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                    Text(StudyActivityTracker.formatDuration(sec), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                } else {
                    Text("Keep studying — background time across all StudyGem screens appears here automatically.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (activity.idlePaused) {
                    Text("Paused (idle 3m+ — touch screen to resume)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

        // WEAK-TOPIC HEATMAP TILE GRID
        if (card.weakTopicHeatmap.isNotEmpty()) {
            Text("Weak-Topic Priority Heatmap (Tap to Drill)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            val pairs = card.weakTopicHeatmap.chunked(2)
            pairs.forEach { rowItems ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowItems.forEach { (topic, sev) ->
                        val hc = if (sev >= 75) Color(0xFFDC2626) else if (sev >= 50) Color(0xFFEA580C) else Color(0xFFD97706)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = hc.copy(alpha = 0.16f),
                            modifier = Modifier.weight(1f).clickable {
                                onOpenTutorChat("I keep making mistakes in **$topic** (priority $sev/100). Run a targeted diagnostic drill and fix my core gap.")
                            }
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(topic, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                                Text("Urgency $sev/100 → Drill", fontSize = 10.sp, color = hc, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun MiniBadge(label: String, color: Color) {
    Surface(shape = RoundedCornerShape(8.dp), color = color.copy(alpha = 0.14f)) {
        Text(label, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = color, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}
