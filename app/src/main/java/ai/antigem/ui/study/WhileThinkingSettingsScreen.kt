package ai.antigem.ui.study

import ai.antigem.data.study.ThinkingCardMode
import ai.antigem.data.study.WhileThinkingStore
import ai.antigem.theme.ClaudeTerracotta
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Settings screen for the zero-distraction "While AI Thinks" card:
 * Pick a fixed mode (Flashcard, Formula, Trap, Breathing/Posture) or AUTO (randomized mix),
 * and inspect/manage the full list shown while the AI thinks.
 */
@Composable
fun WhileThinkingSettingsScreen() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { WhileThinkingStore.init(context) }

    val mode by WhileThinkingStore.mode.collectAsState()
    val items by WhileThinkingStore.items.collectAsState()
    var showAdd by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("While AI Thinks Card", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "Instead of ads or idle waiting, StudyGem shows a quick zero-distraction revision card whenever the AI is thinking. Choose one category or Auto (randomized).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ThinkingCardMode.entries.forEach { m ->
                FilterChip(
                    selected = mode == m,
                    onClick = { WhileThinkingStore.setMode(m) },
                    label = { Text(m.label, fontSize = 12.sp) }
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Card Pool (${items.size} items + SM-2 cards)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            FilledTonalButton(onClick = { showAdd = true }) {
                Icon(Icons.Outlined.Add, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add", fontSize = 12.sp)
            }
        }

        items.forEach { item ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${item.category.uppercase()} • ${item.title}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ClaudeTerracotta)
                        Text(item.body, fontSize = 12.sp)
                    }
                    IconButton(onClick = { WhileThinkingStore.deleteItem(item.id) }) {
                        Icon(Icons.Outlined.Delete, null, Modifier.size(16.dp))
                    }
                }
            }
        }

        TextButton(onClick = { WhileThinkingStore.resetDefaults() }) {
            Text("Reset Default JEE/NEET Pool")
        }
    }

    if (showAdd) {
        var category by remember { mutableStateOf("formula") }
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Add Thinking Card") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("formula", "trap", "cue").forEach { c ->
                            FilterChip(selected = category == c, onClick = { category = c }, label = { Text(c.uppercase(), fontSize = 11.sp) })
                        }
                    }
                    OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true)
                    OutlinedTextField(body, { body = it }, label = { Text("Formula / Trap / Cue text") }, minLines = 2)
                }
            },
            confirmButton = {
                TextButton(enabled = title.isNotBlank() && body.isNotBlank(), onClick = {
                    WhileThinkingStore.addItem(category, title, body)
                    showAdd = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Cancel") } }
        )
    }
}
