package ai.antigem.ui.study

import ai.antigem.data.study.FocusTracker
import ai.antigem.theme.ClaudeTerracotta
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Focus tab: persistent Pomodoro timer ring, presets (25/5, 50/10, 90/15), subject tag,
 * daily goal progress, current & best streaks, and 7-day study bar chart.
 */
@Composable
fun StudyFocusTab() {
    val state by FocusTracker.state.collectAsState()
    val todayMin = remember(state.sessions) { FocusTracker.todayMinutes(state.sessions) }
    val streak = remember(state.sessions) { FocusTracker.currentStreak(state.sessions) }
    val best = remember(state.sessions) { FocusTracker.bestStreak(state.sessions) }
    val last7 = remember(state.sessions) { FocusTracker.last7Days(state.sessions) }
    val maxDayMin = remember(last7) { (last7.maxOfOrNull { it.second } ?: 60).coerceAtLeast(30) }

    var showManual by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        state.lastCompletedBanner?.let { banner ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = ClaudeTerracotta.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(banner, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { FocusTracker.dismissBanner() }) { Text("OK") }
                }
            }
        }

        // Phase label + circular countdown ring
        val trackColor = MaterialTheme.colorScheme.surfaceVariant
        val ringColor = if (state.isBreak) Color(0xFF2E7D32) else ClaudeTerracotta
        Box(modifier = Modifier.size(210.dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize().padding(10.dp)) {
                drawArc(
                    color = trackColor,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Round)
                )
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * state.progress,
                    useCenter = false,
                    style = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (state.isBreak) "BREAK" else "FOCUS",
                    style = MaterialTheme.typography.labelMedium,
                    color = ringColor,
                    fontWeight = FontWeight.Bold
                )
                val mm = state.remainingSeconds / 60
                val ss = state.remainingSeconds % 60
                Text(
                    "%02d:%02d".format(mm, ss),
                    fontSize = 44.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    state.selectedSubject,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Controls
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedIconButton(onClick = { FocusTracker.reset() }) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Reset")
            }
            Button(
                onClick = { FocusTracker.toggleStartPause() },
                shape = RoundedCornerShape(28.dp),
                contentPadding = PaddingValues(horizontal = 32.dp, vertical = 14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ringColor)
            ) {
                Icon(
                    if (state.running) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    contentDescription = null
                )
                Spacer(Modifier.width(8.dp))
                Text(if (state.running) "Pause" else "Start", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            OutlinedIconButton(onClick = { FocusTracker.skipToNextPhase() }) {
                Icon(Icons.Outlined.SkipNext, contentDescription = "Skip phase")
            }
        }

        // Presets
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(25 to 5, 50 to 10, 90 to 15).forEach { (w, b) ->
                FilterChip(
                    selected = state.workMinutes == w && state.breakMinutes == b,
                    onClick = { FocusTracker.setPreset(w, b) },
                    label = { Text("$w / $b", fontSize = 12.sp) }
                )
            }
        }

        // Subject tags
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("Physics", "Chemistry", "Mathematics", "Biology", "Revision", "Mock Test").forEach { subj ->
                FilterChip(
                    selected = state.selectedSubject.equals(subj, ignoreCase = true),
                    onClick = { FocusTracker.setSubject(subj) },
                    label = { Text(subj, fontSize = 12.sp) }
                )
            }
        }

        // Daily goal + streak tiles
        val goalPct = (todayMin.toFloat() / state.dailyGoalMinutes.coerceAtLeast(1)).coerceIn(0f, 1f)
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Daily Goal", fontWeight = FontWeight.SemiBold)
                    Text("$todayMin / ${state.dailyGoalMinutes} min", color = ClaudeTerracotta, fontWeight = FontWeight.SemiBold)
                }
                LinearProgressIndicator(
                    progress = { goalPct },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = ClaudeTerracotta
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Current Streak", "${streak}d", Icons.Outlined.LocalFireDepartment, Modifier.weight(1f))
            StatTile("Best Streak", "${best}d", Icons.Outlined.EmojiEvents, Modifier.weight(1f))
            StatTile("Sessions", "${state.sessions.size}", Icons.Outlined.History, Modifier.weight(1f))
        }

        // 7-day bar chart
        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Last 7 Days", fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { showManual = true }) { Text("+ Log Session") }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().height(110.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.Bottom
                ) {
                    last7.forEach { (label, mins) ->
                        val frac = (mins.toFloat() / maxDayMin.toFloat()).coerceIn(0.05f, 1f)
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (mins > 0) {
                                Text("${mins}m", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.height(2.dp))
                            Box(
                                modifier = Modifier
                                    .width(20.dp)
                                    .height((70f * frac).dp)
                                    .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                    .background(if (mins > 0) ClaudeTerracotta else MaterialTheme.colorScheme.surfaceVariant)
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(label, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }

    if (showManual) {
        var mins by remember { mutableStateOf("45") }
        AlertDialog(
            onDismissRequest = { showManual = false },
            title = { Text("Log Offline Study Session") },
            text = {
                OutlinedTextField(
                    value = mins,
                    onValueChange = { mins = it.filter(Char::isDigit) },
                    label = { Text("Minutes studied (${state.selectedSubject})") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    mins.toIntOrNull()?.takeIf { it > 0 }?.let {
                        FocusTracker.logManualMinutes(state.selectedSubject, it)
                    }
                    showManual = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showManual = false }) { Text("Cancel") } }
        )
    }
}
