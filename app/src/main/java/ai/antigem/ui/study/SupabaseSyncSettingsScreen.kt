package ai.antigem.ui.study

import ai.antigem.data.study.sync.StudySyncManager
import ai.antigem.data.study.sync.SupabaseClient
import ai.antigem.data.study.sync.SupabaseConfig
import ai.antigem.theme.ClaudeTerracotta
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Settings screen for optional offline-first Supabase Cloud Sync.
 * Credentials are stored strictly in local device SharedPreferences (never in Git).
 */
@Composable
fun SupabaseSyncSettingsScreen(onOpenCloudChatSearch: (() -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { SupabaseConfig.init(context) }

    val cfg by SupabaseConfig.state.collectAsState()
    val isSyncing by StudySyncManager.isSyncing.collectAsState()

    var url by remember(cfg.url) { mutableStateOf(cfg.url) }
    var anonKey by remember(cfg.anonKey) { mutableStateOf(cfg.anonKey) }
    var ownerId by remember(cfg.ownerId) { mutableStateOf(cfg.ownerId) }
    var showKey by remember { mutableStateOf(false) }
    var localFeedback by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val dateFmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    fun saveDraft() {
        SupabaseConfig.saveCredentials(url, anonKey, ownerId)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Cloud Sync (Supabase)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            "Back up flashcards, mistakes, mock tests, report card records, archive PDFs, and AI conversations to your own Supabase project. Keys stay only on this phone.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Keep-alive warning banner (Supabase free tier pauses after 7 days idle)
        if (StudySyncManager.needsKeepAliveWarning(cfg)) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        contentDescription = "Supabase keep-alive warning"
                        testTag = "supabase_keepalive_banner"
                    }
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "5+ days since last sync. Ping Supabase to prevent free-tier pause.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            busy = true
                            scope.launch {
                                val res = StudySyncManager.pingKeepAlive()
                                localFeedback = res.fold({ "Keep-alive ping succeeded." }, { it.message ?: "Ping failed" })
                                busy = false
                            }
                        },
                        modifier = Modifier.semantics {
                            contentDescription = "Ping Supabase keep-alive"
                            testTag = "supabase_ping_btn"
                        }
                    ) { Text("Ping") }
                }
            }
        }

        // Status card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = androidx.compose.foundation.BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = "Supabase sync status card"
                    testTag = "supabase_status_card"
                }
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (cfg.isActive) "Sync Enabled" else if (cfg.isConfigured) "Configured (Paused)" else "Not Configured",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (cfg.isActive) ClaudeTerracotta else MaterialTheme.colorScheme.onSurface
                )
                Text("Status: ${cfg.lastStatus}", style = MaterialTheme.typography.bodySmall)
                if (cfg.lastSyncAt > 0L) {
                    Text(
                        "Last sync: ${dateFmt.format(Date(cfg.lastSyncAt))}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (cfg.lastError.isNotBlank()) {
                    Text(
                        cfg.lastError,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("Supabase Project URL") },
            placeholder = { Text("https://xyzcompany.supabase.co") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = "Supabase Project URL input"
                    testTag = "supabase_url_input"
                }
        )

        OutlinedTextField(
            value = anonKey,
            onValueChange = { anonKey = it },
            label = { Text("Supabase anon (publishable) key") },
            singleLine = true,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showKey = !showKey }) {
                    Icon(
                        if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (showKey) "Hide key" else "Show key"
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = "Supabase anon key input"
                    testTag = "supabase_anon_key_input"
                }
        )

        OutlinedTextField(
            value = ownerId,
            onValueChange = { ownerId = it },
            label = { Text("Owner ID (default: personal)") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = "Owner ID input"
                    testTag = "supabase_owner_input"
                }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = {
                    saveDraft()
                    localFeedback = "Saved credentials locally."
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        contentDescription = "Save Supabase credentials"
                        testTag = "supabase_save_btn"
                    }
            ) { Text("Save") }

            Button(
                enabled = !busy && !isSyncing,
                onClick = {
                    saveDraft()
                    busy = true
                    localFeedback = "Testing connection..."
                    scope.launch {
                        val res = SupabaseClient.testConnection(SupabaseConfig.state.value)
                        localFeedback = res.fold(
                            onSuccess = {
                                SupabaseConfig.recordStatus(it, error = "")
                                it
                            },
                            onFailure = {
                                val err = it.message ?: "Connection failed"
                                SupabaseConfig.recordStatus("Connection failed", error = err)
                                err
                            }
                        )
                        busy = false
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        contentDescription = "Test Supabase connection"
                        testTag = "supabase_test_btn"
                    }
            ) {
                Icon(Icons.Outlined.CloudDone, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Test")
            }
        }

        HorizontalDivider()

        SyncSwitchRow(
            title = "Enable Cloud Sync",
            subtitle = "Master switch for Supabase sync",
            checked = cfg.enabled,
            onCheckedChange = {
                saveDraft()
                SupabaseConfig.setEnabled(it)
            }
        )
        SyncSwitchRow(
            title = "Auto-sync completed AI turns",
            subtitle = "Mirrors each chat turn after the AI finishes (never per token)",
            checked = cfg.autoSync,
            onCheckedChange = { SupabaseConfig.setAutoSync(it) }
        )
        SyncSwitchRow(
            title = "Auto-sync study data",
            subtitle = "Debounced push ~20s after flashcards, mistakes, or exam updates",
            checked = cfg.autoSyncStudy,
            onCheckedChange = { SupabaseConfig.setAutoSyncStudy(it) }
        )
        SyncSwitchRow(
            title = "Sync conversations",
            subtitle = "Includes titles, messages, metadata & full-text search index",
            checked = cfg.syncConversations,
            onCheckedChange = { SupabaseConfig.setSyncConversations(it) }
        )
        SyncSwitchRow(
            title = "Sync Archive PDFs",
            subtitle = "Uploads StudyGem_Archive PDFs to the studygem-files bucket",
            checked = cfg.syncPdfs,
            onCheckedChange = { SupabaseConfig.setSyncPdfs(it) }
        )

        HorizontalDivider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                enabled = !busy && !isSyncing,
                onClick = {
                    saveDraft()
                    localFeedback = "Pushing study data & chats..."
                    scope.launch {
                        val res = StudySyncManager.pushAll()
                        localFeedback = res.fold({ it }, { it.message ?: "Push failed" })
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        contentDescription = "Push all study data and conversations"
                        testTag = "supabase_push_btn"
                    }
            ) {
                Icon(Icons.Outlined.CloudUpload, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Push All")
            }

            OutlinedButton(
                enabled = !busy && !isSyncing,
                onClick = {
                    saveDraft()
                    localFeedback = "Pulling & merging study data..."
                    scope.launch {
                        val res = StudySyncManager.pullAll()
                        localFeedback = res.fold({ it }, { it.message ?: "Pull failed" })
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        contentDescription = "Pull and merge study data"
                        testTag = "supabase_pull_btn"
                    }
            ) {
                Icon(Icons.Outlined.CloudDownload, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Pull & Merge")
            }
        }

        if (onOpenCloudChatSearch != null) {
            FilledTonalButton(
                onClick = onOpenCloudChatSearch,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        contentDescription = "Open Cloud Chat Search and History"
                        testTag = "supabase_open_chat_search_btn"
                    }
            ) {
                Icon(Icons.Outlined.Forum, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Cloud Chat History & Search")
            }
        }

        OutlinedButton(
            enabled = !busy && !isSyncing,
            onClick = {
                saveDraft()
                localFeedback = "Uploading PDFs..."
                scope.launch {
                    val res = StudySyncManager.uploadArchivePdfsOnly()
                    localFeedback = res.fold({ it }, { it.message ?: "PDF upload failed" })
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = "Upload Archive PDFs Only"
                    testTag = "supabase_upload_pdfs_btn"
                }
        ) {
            Icon(Icons.Outlined.PictureAsPdf, null, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Upload Archive PDFs Only")
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                enabled = !busy && !isSyncing,
                onClick = {
                    scope.launch {
                        val res = StudySyncManager.exportLocalBackup()
                        localFeedback = res.fold({ it }, { it.message ?: "Export failed" })
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        contentDescription = "Export local JSON backup"
                        testTag = "supabase_export_backup_btn"
                    }
            ) {
                Icon(Icons.Outlined.Save, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Export JSON")
            }
            OutlinedButton(
                enabled = !busy && !isSyncing,
                onClick = {
                    scope.launch {
                        val res = StudySyncManager.importLocalBackup()
                        localFeedback = res.fold({ it }, { it.message ?: "Import failed" })
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        contentDescription = "Import local JSON backup"
                        testTag = "supabase_import_backup_btn"
                    }
            ) {
                Icon(Icons.Outlined.FolderOpen, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import JSON")
            }
        }

        if (isSyncing || busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        localFeedback?.let { msg ->
            Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                "First-time setup: Run docs/supabase_schema.sql in your Supabase SQL Editor, then paste your Project URL and anon key above. Never paste your service_role key into the app.",
                modifier = Modifier.padding(12.dp),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

@Composable
private fun SyncSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
