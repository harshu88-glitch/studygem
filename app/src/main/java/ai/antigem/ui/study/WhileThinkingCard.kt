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
import kotlinx.coroutines.delay

/**
 * Zero-distraction micro-revision card shown whenever the AI is thinking/streaming/running tools.
 * - Auto-rotates cleanly every 8 seconds (tap to shuffle immediately).
 * - Pulls live from the AI-updated card pool, mistake traps, and student SM-2 flashcards.
 */
@Composable
fun WhileThinkingCard(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { WhileThinkingStore.init(context) }

    val mode by WhileThinkingStore.mode.collectAsState()
    val pool by WhileThinkingStore.items.collectAsState()
    var shuffleSeed by remember { mutableIntStateOf((System.currentTimeMillis() % 10000L).toInt()) }
    var lastId by remember { mutableStateOf<String?>(null) }

    // Auto-rotate every 8 seconds while AI thinks
    LaunchedEffect(mode) {
        while (true) {
            delay(8_000L)
            shuffleSeed++
        }
    }

    val item = remember(mode, shuffleSeed, pool.size) {
        WhileThinkingStore.pickCard(shuffleSeed, excludeId = lastId)?.also { lastId = it.id }
    } ?: return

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
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.75.dp, badgeColor.copy(alpha = 0.28f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(badgeIcon, contentDescription = badgeLabel, tint = badgeColor, modifier = Modifier.size(18.dp).padding(top = 1.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = badgeColor,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "$badgeLabel • ${pool.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    item.body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
