package ai.antigem.ui.study

import ai.antigem.data.study.sync.CloudConversation
import ai.antigem.data.study.sync.CloudMessage
import ai.antigem.data.study.sync.CloudSearchHit
import ai.antigem.data.study.sync.StudySyncManager
import ai.antigem.data.study.sync.SupabaseConfig
import ai.antigem.theme.ClaudeTerracotta
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-app viewer and full-text search across AI conversations synced to Supabase.
 * Uses Postgres GIN `tsv` search via StudySyncManager.searchCloudMessages().
 */
@Composable
fun CloudChatSearchScreen() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        SupabaseConfig.init(context)
        if (SupabaseConfig.state.value.isConfigured) {
            StudySyncManager.refreshCloudConversations()
        }
    }

    val cfg by SupabaseConfig.state.collectAsState()
    val cloudConvs by StudySyncManager.cloudConversations.collectAsState()

    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var loadingConvs by remember { mutableStateOf(false) }
    var searchHits by remember { mutableStateOf<List<CloudSearchHit>>(emptyList()) }
    var hasSearched by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var activeConvId by remember { mutableStateOf<String?>(null) }
    var activeTitle by remember { mutableStateOf("") }
    var activeMessages by remember { mutableStateOf<List<CloudMessage>>(emptyList()) }
    var loadingMessages by remember { mutableStateOf(false) }

    val dateFmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    fun openConversation(id: String, title: String) {
        activeConvId = id
        activeTitle = title
        activeMessages = emptyList()
        loadingMessages = true
        errorMsg = null
        scope.launch {
            StudySyncManager.loadCloudConversationMessages(id)
                .onSuccess { activeMessages = it }
                .onFailure { errorMsg = it.message ?: "Failed loading messages" }
            loadingMessages = false
        }
    }

    fun runSearch() {
        val clean = query.trim()
        if (clean.isEmpty()) {
            searchHits = emptyList()
            hasSearched = false
            return
        }
        searching = true
        hasSearched = true
        errorMsg = null
        scope.launch {
            StudySyncManager.searchCloudMessages(clean)
                .onSuccess { searchHits = it }
                .onFailure { errorMsg = it.message ?: "Search failed" }
            searching = false
        }
    }

    if (activeConvId != null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                IconButton(
                    onClick = { activeConvId = null; activeMessages = emptyList() },
                    modifier = Modifier.semantics {
                        contentDescription = "Back to cloud chats"
                        testTag = "cloud_chat_back_btn"
                    }
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        activeTitle.ifBlank { "Cloud Conversation" },
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${activeMessages.size} synced message(s)",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    enabled = activeMessages.isNotEmpty(),
                    onClick = {
                        val transcript = activeMessages.joinToString("\n\n") { "[${it.role}]\n${it.content}" }
                        clipboard.setText(AnnotatedString(transcript))
                        Toast.makeText(context, "Conversation copied", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.semantics {
                        contentDescription = "Copy entire conversation"
                        testTag = "cloud_chat_copy_all_btn"
                    }
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy all")
                }
            }

            if (loadingMessages) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            errorMsg?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(activeMessages, key = { it.id }) { msg ->
                    val isUser = msg.role.equals("USER", ignoreCase = true)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isUser) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    msg.role,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isUser) MaterialTheme.colorScheme.primary else ClaudeTerracotta
                                )
                                if (msg.createdAtMs > 0L) {
                                    Text(
                                        dateFmt.format(Date(msg.createdAtMs)),
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Text(msg.content, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("Cloud Chat History & Search", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Full-text search across every synced AI doubt & explanation.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                enabled = cfg.isConfigured && !loadingConvs,
                onClick = {
                    loadingConvs = true
                    errorMsg = null
                    scope.launch {
                        StudySyncManager.refreshCloudConversations()
                            .onFailure { errorMsg = it.message ?: "Refresh failed" }
                        loadingConvs = false
                    }
                },
                modifier = Modifier.semantics {
                    contentDescription = "Refresh cloud conversations"
                    testTag = "cloud_chat_refresh_btn"
                }
            ) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh")
            }
        }

        if (!cfg.isConfigured) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "Configure Supabase first in Settings → Cloud Sync (Supabase) to search & browse synced conversations.",
                    modifier = Modifier.padding(12.dp),
                    fontSize = 12.sp
                )
            }
            return@Column
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    if (it.isBlank()) {
                        searchHits = emptyList()
                        hasSearched = false
                    }
                },
                label = { Text("Search doubts (e.g. rotational inertia)") },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        contentDescription = "Search cloud messages input"
                        testTag = "cloud_chat_search_input"
                    }
            )
            Button(
                enabled = !searching && query.isNotBlank(),
                onClick = { runSearch() },
                modifier = Modifier.semantics {
                    contentDescription = "Run cloud message search"
                    testTag = "cloud_chat_search_btn"
                }
            ) {
                Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }

        if (searching || loadingConvs) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        errorMsg?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }

        if (hasSearched) {
            Text(
                "${searchHits.size} match(es) for \"${query.trim()}\"",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = ClaudeTerracotta
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(searchHits, key = { it.messageId }) { hit ->
                    val title = cloudConvs.firstOrNull { it.id == hit.conversationId }?.title ?: "Conversation"
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { openConversation(hit.conversationId, title) }
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(hit.role, style = MaterialTheme.typography.labelSmall, color = ClaudeTerracotta)
                            }
                            Text(hit.snippet, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        } else {
            Text(
                "Synced Conversations (${cloudConvs.size})",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(cloudConvs, key = { it.id }) { conv: CloudConversation ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { openConversation(conv.id, conv.title) }
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    conv.title,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    conv.agentKind,
                                    fontSize = 10.sp,
                                    color = ClaudeTerracotta,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            val meta = buildString {
                                if (conv.stepCount > 0) append("${conv.stepCount} steps")
                                if (conv.updatedAtMs > 0L) {
                                    if (isNotEmpty()) append(" • ")
                                    append(dateFmt.format(Date(conv.updatedAtMs)))
                                }
                            }
                            if (meta.isNotEmpty()) {
                                Text(meta, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}
