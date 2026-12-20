package ai.antigem.ui.study

import ai.antigem.data.study.WhileThinkingStore
import ai.antigem.theme.ClaudeTerracotta
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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

/**
 * Zero-distraction micro-revision card shown while the AI is thinking/generating.
 * Pulls formulas, JEE/NEET traps, posture/breathing cues, or the student's own SM-2 flashcards.
 */
@Composable
fun WhileThinkingCard(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { WhileThinkingStore.init(context) }

    val mode by WhileThinkingStore.mode.collectAsState()
    var shuffleSeed by remember { mutableIntStateOf((System.currentTimeMillis() % 10000L).toInt()) }
    val item = remember(mode, shuffleSeed) { WhileThinkingStore.pickCard(shuffleSeed) } ?: return

    val (badgeColor, badgeIcon, badgeLabel) = when (item.category.lowercase()) {
        "trap" -> Triple(Color(0xFFD32F2F), Icons.Outlined.WarningAmber, "TRAP")
        "cue" -> Triple(Color(0xFF2E7D32), Icons.Outlined.SelfImprovement, "RESET")
        "flashcard" -> Triple(Color(0xFF1565C0), Icons.Outlined.Style, "RECALL")
        else -> Triple(ClaudeTerracotta, Icons.Outlined.Functions, "FORMULA")
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clickable { shuffleSeed++ },
        shape = RoundedCornerShape(14.dp),
        color = badgeColor.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.28f))
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(badgeIcon, contentDescription = badgeLabel, tint = badgeColor, modifier = Modifier.size(18.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(item.title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = badgeColor)
                    Text("tap next", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    item.body,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
