package ai.antigem.data.study.sync

import ai.antigem.data.agent.ChatCompletionMonitor
import ai.antigem.data.study.ExamEngineRepository
import ai.antigem.data.study.StudyRepository
import ai.antigem.domain.model.ChatMessage
import ai.antigem.domain.model.Conversation
import ai.antigem.ui.chat.ChatViewModel
import android.content.Context
import android.os.Environment
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

/**
 * Offline-first sync engine for StudyGem ↔ Supabase.
 *
 * Syncs:
 * 1. All study JSON/text files under filesDir/study/ as lossless `study_blobs`
 * 2. Study SharedPreferences (`paper_predictor_prefs`, `while_thinking_prefs`,
 *    `study_tutor_policy`, `study_session_guard`) as `study_blobs`
 * 3. Structured rows (`flashcards`, `mistakes`, `quiz_attempts`, `chapters`, `exam_records`)
 *    for SQL analytics & web dashboards
 * 4. AI conversations & completed messages (`conversations`, `messages`) with full-text search
 * 5. Archive PDFs from StudyGem_Archive into Storage bucket `studygem-files` + `study_files`
 */
object StudySyncManager {
    private const val TAG = "StudySyncManager"
    private const val MAX_TOOL_OUTPUT_CHARS = 1200
    private const val STUDY_AUTO_SYNC_DEBOUNCE_MS = 20_000L
    private const val PULL_ECHO_SUPPRESS_MS = 3_000L
    private const val KEEP_ALIVE_WARN_MS = 5L * 86_400_000L
    private const val LOCAL_BACKUP_FILE = "studygem_backup.json"

    private val STUDY_FILES = listOf(
        "study_data.json",
        "exam_records.json",
        "focus_data.json",
        "mock_test_active.json",
        "mock_test_results.json",
        "activity_calc.json",
        "audit_log.txt"
    )

    private val STUDY_PREFS = listOf(
        "paper_predictor_prefs",
        "while_thinking_prefs",
        "study_tutor_policy",
        "study_session_guard"
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private var started = false
    private var autoStudyJob: Job? = null
    @Volatile private var suppressAutoPushUntilMs: Long = 0L

    @Volatile private var appContext: Context? = null
    @Volatile private var chatVm: ChatViewModel? = null

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _cloudConversations = MutableStateFlow<List<CloudConversation>>(emptyList())
    val cloudConversations: StateFlow<List<CloudConversation>> = _cloudConversations.asStateFlow()

    fun needsKeepAliveWarning(cfg: SupabaseSyncConfig = SupabaseConfig.state.value): Boolean {
        if (!cfg.isConfigured || cfg.lastSyncAt <= 0L) return false
        return (System.currentTimeMillis() - cfg.lastSyncAt) >= KEEP_ALIVE_WARN_MS
    }

    @Synchronized
    fun start(context: Context, viewModel: ChatViewModel) {
        appContext = context.applicationContext
        chatVm = viewModel
        SupabaseConfig.init(context.applicationContext)
        if (started) return
        started = true

        // Mirror completed turns (never per streaming token) when auto-sync is enabled.
        scope.launch {
            ChatCompletionMonitor.events.collect { conv ->
                val cfg = SupabaseConfig.state.value
                if (!cfg.isActive || !cfg.autoSync || !cfg.syncConversations) return@collect
                delay(1_800)
                runCatching { pushConversationIfLoaded(cfg, conv) }
                    .onFailure { Log.w(TAG, "Auto-sync conversation ${conv.id} failed", it) }
            }
        }

        // Debounced background push when study data or exam records change locally.
        scope.launch {
            StudyRepository.data.drop(1).collect { scheduleStudyAutoPush() }
        }
        scope.launch {
            ExamEngineRepository.records.drop(1).collect { scheduleStudyAutoPush() }
        }
    }

    private fun scheduleStudyAutoPush() {
        val cfg = SupabaseConfig.state.value
        if (!cfg.isActive || !cfg.autoSyncStudy) return
        if (System.currentTimeMillis() < suppressAutoPushUntilMs) return
        autoStudyJob?.cancel()
        autoStudyJob = scope.launch {
            delay(STUDY_AUTO_SYNC_DEBOUNCE_MS)
            if (System.currentTimeMillis() < suppressAutoPushUntilMs) return@launch
            val latestCfg = SupabaseConfig.state.value
            if (!latestCfg.isActive || !latestCfg.autoSyncStudy) return@launch
            pushStudyOnlyQuiet(latestCfg)
        }
    }

    private suspend fun pushStudyOnlyQuiet(cfg: SupabaseSyncConfig) {
        val ctx = appContext ?: return
        syncMutex.withLock {
            runCatching {
                val owner = cfg.cleanOwnerId
                val blobs = buildStudyBlobs(ctx, owner)
                SupabaseClient.upsertRows(cfg, "study_blobs", blobs, "owner_id,blob_key").getOrThrow()
                pushStructuredStudyTables(cfg, owner).getOrThrow()
                SupabaseConfig.recordStatus("Auto-synced study data", error = "", markSyncedNow = true)
            }.onFailure { Log.w(TAG, "Background study auto-sync failed", it) }
        }
    }

    suspend fun pushAll(): Result<String> {
        val ctx = appContext ?: return Result.failure(IllegalStateException("Sync manager not initialized."))
        val cfg = SupabaseConfig.state.value
        if (!cfg.isConfigured) {
            return Result.failure(IllegalArgumentException("Enter your Supabase URL and anon key first."))
        }
        return syncMutex.withLock {
            _isSyncing.value = true
            try {
                val owner = cfg.cleanOwnerId
                val blobs = buildStudyBlobs(ctx, owner)
                SupabaseClient.upsertRows(cfg, "study_blobs", blobs, "owner_id,blob_key").getOrThrow()

                pushStructuredStudyTables(cfg, owner).getOrThrow()

                var convCount = 0
                var msgCount = 0
                if (cfg.syncConversations) {
                    val counts = pushConversationsSnapshot(cfg, owner)
                    convCount = counts.first
                    msgCount = counts.second
                }

                var pdfCount = 0
                if (cfg.syncPdfs) {
                    pdfCount = pushArchivePdfsInternal(ctx, cfg, owner)
                }

                val summary = "Pushed ${blobs.length()} blobs, $convCount chats ($msgCount msgs), $pdfCount PDFs"
                SupabaseConfig.recordStatus(summary, error = "", markSyncedNow = true)
                Result.success(summary)
            } catch (t: Throwable) {
                val msg = t.message ?: t.javaClass.simpleName
                Log.w(TAG, "pushAll failed", t)
                SupabaseConfig.recordStatus("Push failed", error = msg)
                Result.failure(t)
            } finally {
                _isSyncing.value = false
            }
        }
    }

    suspend fun pullAll(): Result<String> {
        val ctx = appContext ?: return Result.failure(IllegalStateException("Sync manager not initialized."))
        val cfg = SupabaseConfig.state.value
        if (!cfg.isConfigured) {
            return Result.failure(IllegalArgumentException("Enter your Supabase URL and anon key first."))
        }
        return syncMutex.withLock {
            _isSyncing.value = true
            try {
                val ownerEnc = URLEncoder.encode(cfg.cleanOwnerId, "UTF-8")
                val rows = SupabaseClient.fetchRows(
                    cfg = cfg,
                    table = "study_blobs",
                    select = "blob_key,payload,updated_at",
                    filters = mapOf("owner_id" to "eq.$ownerEnc")
                ).getOrThrow()

                val studyDir = File(ctx.filesDir, "study").apply { mkdirs() }
                var restoredFiles = 0
                var mergedItems = 0
                var restoredPrefs = 0

                suppressAutoPushUntilMs = System.currentTimeMillis() + PULL_ECHO_SUPPRESS_MS
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val key = row.optString("blob_key")
                    val payload = row.optString("payload")
                    if (key.startsWith("file:")) {
                        val fileName = key.removePrefix("file:")
                        when {
                            fileName == "study_data.json" -> {
                                mergedItems += StudyRepository.mergeFromJson(ctx, payload)
                                restoredFiles++
                            }
                            fileName == "exam_records.json" -> {
                                mergedItems += ExamEngineRepository.mergeFromJson(ctx, payload)
                                restoredFiles++
                            }
                            fileName in STUDY_FILES -> {
                                File(studyDir, fileName).writeText(payload)
                                restoredFiles++
                            }
                        }
                    } else if (key.startsWith("prefs:")) {
                        val prefsName = key.removePrefix("prefs:")
                        if (prefsName in STUDY_PREFS) {
                            restoreSharedPrefs(ctx, prefsName, payload)
                            restoredPrefs++
                        }
                    }
                }
                suppressAutoPushUntilMs = System.currentTimeMillis() + PULL_ECHO_SUPPRESS_MS

                var convCount = 0
                if (cfg.syncConversations) {
                    SupabaseClient.fetchConversations(cfg).onSuccess { list ->
                        _cloudConversations.value = list
                        convCount = list.size
                    }
                }

                val summary = "Merged $mergedItems study update(s) from $restoredFiles files, $restoredPrefs prefs, $convCount chats"
                SupabaseConfig.recordStatus(summary, error = "", markSyncedNow = true)
                Result.success(summary)
            } catch (t: Throwable) {
                val msg = t.message ?: t.javaClass.simpleName
                Log.w(TAG, "pullAll failed", t)
                SupabaseConfig.recordStatus("Pull failed", error = msg)
                Result.failure(t)
            } finally {
                _isSyncing.value = false
            }
        }
    }

    suspend fun uploadArchivePdfsOnly(): Result<String> {
        val ctx = appContext ?: return Result.failure(IllegalStateException("Sync manager not initialized."))
        val cfg = SupabaseConfig.state.value
        if (!cfg.isConfigured) {
            return Result.failure(IllegalArgumentException("Enter your Supabase URL and anon key first."))
        }
        return syncMutex.withLock {
            _isSyncing.value = true
            try {
                val count = pushArchivePdfsInternal(ctx, cfg, cfg.cleanOwnerId)
                val summary = "Uploaded $count PDF(s) to Supabase Storage"
                SupabaseConfig.recordStatus(summary, error = "", markSyncedNow = true)
                Result.success(summary)
            } catch (t: Throwable) {
                val msg = t.message ?: t.javaClass.simpleName
                SupabaseConfig.recordStatus("PDF upload failed", error = msg)
                Result.failure(t)
            } finally {
                _isSyncing.value = false
            }
        }
    }

    suspend fun pingKeepAlive(): Result<String> {
        val cfg = SupabaseConfig.state.value
        val res = SupabaseClient.keepAlivePing(cfg)
        res.onSuccess {
            SupabaseConfig.recordStatus("Keep-alive OK", error = "", markSyncedNow = true)
        }.onFailure {
            SupabaseConfig.recordStatus("Keep-alive failed", error = it.message ?: "Error")
        }
        return res
    }

    suspend fun refreshCloudConversations(): Result<List<CloudConversation>> {
        val cfg = SupabaseConfig.state.value
        val res = SupabaseClient.fetchConversations(cfg)
        res.onSuccess { _cloudConversations.value = it }
        return res
    }

    suspend fun loadCloudConversationMessages(conversationId: String): Result<List<CloudMessage>> {
        return SupabaseClient.fetchMessages(SupabaseConfig.state.value, conversationId)
    }

    suspend fun searchCloudMessages(query: String): Result<List<CloudSearchHit>> {
        return SupabaseClient.searchMessagesTyped(SupabaseConfig.state.value, query)
    }

    suspend fun exportLocalBackup(): Result<String> {
        val ctx = appContext ?: return Result.failure(IllegalStateException("Sync manager not initialized."))
        return runCatching {
            val owner = SupabaseConfig.state.value.cleanOwnerId
            val root = JSONObject().apply {
                put("version", 1)
                put("exportedAt", System.currentTimeMillis())
                put("ownerId", owner)
                put("blobs", buildStudyBlobs(ctx, owner))
            }
            val targetDir = runCatching {
                val dl = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "StudyGem_Archive")
                dl.mkdirs()
                if (dl.exists() && dl.canWrite()) dl else File(ctx.filesDir, "StudyGem_Archive").apply { mkdirs() }
            }.getOrElse { File(ctx.filesDir, "StudyGem_Archive").apply { mkdirs() } }
            val out = File(targetDir, LOCAL_BACKUP_FILE)
            out.writeText(root.toString())
            "Exported backup to ${out.absolutePath}"
        }
    }

    suspend fun importLocalBackup(): Result<String> {
        val ctx = appContext ?: return Result.failure(IllegalStateException("Sync manager not initialized."))
        return runCatching {
            val dlFile = runCatching {
                File(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "StudyGem_Archive"), LOCAL_BACKUP_FILE)
            }.getOrNull()
            val internalFile = File(File(ctx.filesDir, "StudyGem_Archive"), LOCAL_BACKUP_FILE)
            val src = listOfNotNull(dlFile, internalFile).firstOrNull { it.exists() }
                ?: throw IllegalStateException("No $LOCAL_BACKUP_FILE found in StudyGem_Archive.")
            val root = JSONObject(src.readText())
            val blobs = root.optJSONArray("blobs") ?: JSONArray()
            val studyDir = File(ctx.filesDir, "study").apply { mkdirs() }
            var files = 0
            var merged = 0
            var prefs = 0
            suppressAutoPushUntilMs = System.currentTimeMillis() + PULL_ECHO_SUPPRESS_MS
            for (i in 0 until blobs.length()) {
                val row = blobs.optJSONObject(i) ?: continue
                val key = row.optString("blob_key")
                val payload = row.optString("payload")
                if (key.startsWith("file:")) {
                    val fileName = key.removePrefix("file:")
                    when {
                        fileName == "study_data.json" -> { merged += StudyRepository.mergeFromJson(ctx, payload); files++ }
                        fileName == "exam_records.json" -> { merged += ExamEngineRepository.mergeFromJson(ctx, payload); files++ }
                        fileName in STUDY_FILES -> { File(studyDir, fileName).writeText(payload); files++ }
                    }
                } else if (key.startsWith("prefs:")) {
                    val prefsName = key.removePrefix("prefs:")
                    if (prefsName in STUDY_PREFS) { restoreSharedPrefs(ctx, prefsName, payload); prefs++ }
                }
            }
            "Imported backup: $merged merged items across $files files & $prefs prefs"
        }
    }

    // -------------------------------------------------------------------------
    // Builders & push helpers
    // -------------------------------------------------------------------------

    private fun buildStudyBlobs(ctx: Context, owner: String): JSONArray {
        val arr = JSONArray()
        val studyDir = File(ctx.filesDir, "study")
        STUDY_FILES.forEach { name ->
            val f = File(studyDir, name)
            if (f.exists() && f.isFile) {
                arr.put(JSONObject().apply {
                    put("owner_id", owner)
                    put("blob_key", "file:$name")
                    put("payload", f.readText())
                })
            }
        }
        STUDY_PREFS.forEach { prefsName ->
            val serialized = serializeSharedPrefs(ctx, prefsName)
            if (serialized != null) {
                arr.put(JSONObject().apply {
                    put("owner_id", owner)
                    put("blob_key", "prefs:$prefsName")
                    put("payload", serialized)
                })
            }
        }
        return arr
    }

    private suspend fun pushStructuredStudyTables(cfg: SupabaseSyncConfig, owner: String): Result<Unit> = runCatching {
        val study = StudyRepository.data.value

        if (study.flashcards.isNotEmpty()) {
            val rows = JSONArray()
            study.flashcards.forEach { c ->
                rows.put(JSONObject().apply {
                    put("owner_id", owner)
                    put("id", c.id)
                    put("deck", c.deck)
                    put("front", c.front)
                    put("back", c.back)
                    put("ease", c.ease)
                    put("interval_days", c.intervalDays)
                    put("reps", c.reps)
                    put("next_review_at", c.nextReviewAt)
                    put("last_reviewed_at", c.lastReviewedAt)
                })
            }
            SupabaseClient.upsertRows(cfg, "flashcards", rows, "owner_id,id").getOrThrow()
        }

        if (study.mistakes.isNotEmpty()) {
            val rows = JSONArray()
            study.mistakes.forEach { m ->
                rows.put(JSONObject().apply {
                    put("owner_id", owner)
                    put("id", m.id)
                    put("question_id", m.questionId)
                    put("subject", m.subject)
                    put("topic", m.topic)
                    put("question", m.question)
                    put("chosen_text", m.chosenText)
                    put("correct_text", m.correctText)
                    put("explanation", m.explanation)
                    put("reason_tag", m.reasonTag)
                    put("timestamp_ms", m.timestamp)
                    put("resolved", m.resolved)
                })
            }
            SupabaseClient.upsertRows(cfg, "mistakes", rows, "owner_id,id").getOrThrow()
        }

        if (study.quizAttempts.isNotEmpty()) {
            val rows = JSONArray()
            study.quizAttempts.forEach { q ->
                rows.put(JSONObject().apply {
                    put("owner_id", owner)
                    put("id", q.id)
                    put("subject", q.subject)
                    put("topic", q.topic)
                    put("total", q.total)
                    put("correct", q.correct)
                    put("wrong", q.wrong)
                    put("skipped", q.skipped)
                    put("score", q.score)
                    put("max_score", q.maxScore)
                    put("negative_marking", q.negativeMarking)
                    put("timestamp_ms", q.timestamp)
                })
            }
            SupabaseClient.upsertRows(cfg, "quiz_attempts", rows, "owner_id,id").getOrThrow()
        }

        if (study.chapters.isNotEmpty()) {
            val rows = JSONArray()
            study.chapters.forEach { ch ->
                rows.put(JSONObject().apply {
                    put("owner_id", owner)
                    put("id", ch.id)
                    put("exam", ch.exam)
                    put("subject", ch.subject)
                    put("name", ch.name)
                    put("status", ch.status.id)
                    put("revision_count", ch.revisionCount)
                    put("last_studied_at", ch.lastStudiedAt)
                })
            }
            SupabaseClient.upsertRows(cfg, "chapters", rows, "owner_id,id").getOrThrow()
        }

        val examRecords = ExamEngineRepository.records.value
        if (examRecords.isNotEmpty()) {
            val rows = JSONArray()
            examRecords.forEach { r ->
                rows.put(JSONObject().apply {
                    put("owner_id", owner)
                    put("id", r.id)
                    put("title", r.title)
                    put("subject", r.subject)
                    put("mode", r.mode.id)
                    put("duration_minutes", r.durationMinutes)
                    put("score", r.score)
                    put("max_score", r.maxScore)
                    put("correct", r.correct)
                    put("wrong", r.wrong)
                    put("skipped", r.skipped)
                    put("trust_score", r.trustScore)
                    put("student_excuse", r.studentExcuse)
                    put("ai_feedback", r.aiFeedback)
                    put("transcript", r.conversationTranscript)
                    put("proctor_events", JSONArray().apply {
                        r.proctorEvents.forEach { e ->
                            put(JSONObject().apply {
                                put("type", e.type.name)
                                put("detail", e.detail)
                                put("timestamp", e.timestamp)
                            })
                        }
                    })
                    put("completed_at_ms", r.completedAt)
                })
            }
            SupabaseClient.upsertRows(cfg, "exam_records", rows, "owner_id,id").getOrThrow()
        }
    }

    private suspend fun pushConversationsSnapshot(cfg: SupabaseSyncConfig, owner: String): Pair<Int, Int> {
        val vm = chatVm ?: return 0 to 0
        val convs = vm.conversations.value.filter { it.id.isNotBlank() }
        if (convs.isEmpty()) return 0 to 0

        val convRows = JSONArray()
        convs.forEach { c -> convRows.put(conversationToJson(owner, c)) }
        SupabaseClient.upsertRows(cfg, "conversations", convRows, "owner_id,id").getOrThrow()

        var msgCount = 0
        val currentId = vm.currentConversation.value?.id
        val currentMsgs = vm.screenFeed.value.messages.filter { !it.isStreaming }
        if (!currentId.isNullOrBlank() && currentMsgs.isNotEmpty()) {
            val rows = messagesToJson(owner, currentId, currentMsgs)
            SupabaseClient.upsertRows(cfg, "messages", rows, "owner_id,id").getOrThrow()
            msgCount = rows.length()
        }
        return convs.size to msgCount
    }

    private suspend fun pushConversationIfLoaded(cfg: SupabaseSyncConfig, conv: Conversation) {
        val vm = chatVm ?: return
        if (conv.id.isBlank()) return
        val owner = cfg.cleanOwnerId
        SupabaseClient.upsertRows(
            cfg,
            "conversations",
            JSONArray().put(conversationToJson(owner, conv)),
            "owner_id,id"
        ).getOrThrow()

        if (vm.currentConversation.value?.id == conv.id) {
            val msgs = vm.screenFeed.value.messages.filter { it.conversationId == conv.id && !it.isStreaming }
            if (msgs.isNotEmpty()) {
                val rows = messagesToJson(owner, conv.id, msgs)
                SupabaseClient.upsertRows(cfg, "messages", rows, "owner_id,id").getOrThrow()
            }
        }
    }

    private fun conversationToJson(owner: String, c: Conversation): JSONObject = JSONObject().apply {
        put("owner_id", owner)
        put("id", c.id)
        put("title", c.title)
        put("agent_kind", c.agent.name)
        put("model_id", c.modelId)
        put("summary", c.summary ?: JSONObject.NULL)
        put("workspace_uri", c.workspaceUri)
        put("step_count", c.stepCount)
        put("archived", c.archived)
        put("created_at_ms", c.createdAt)
        put("updated_at_ms", c.updatedAt)
    }

    private fun messagesToJson(owner: String, convId: String, msgs: List<ChatMessage>): JSONArray {
        val arr = JSONArray()
        msgs.forEachIndexed { idx, m ->
            val tools = JSONArray().apply {
                m.toolCalls.forEach { tc ->
                    put(JSONObject().apply {
                        put("id", tc.id)
                        put("name", tc.name)
                        put("command", tc.command)
                        put("status", tc.status)
                        put("output", tc.output.take(MAX_TOOL_OUTPUT_CHARS))
                    })
                }
            }
            val atts = JSONArray().apply {
                m.attachments.forEach { a ->
                    put(JSONObject().apply {
                        put("id", a.id)
                        put("name", a.name)
                        put("mimeType", a.mimeType ?: "")
                        put("isImage", a.isImage)
                        put("size", a.size)
                    })
                }
            }
            arr.put(JSONObject().apply {
                put("owner_id", owner)
                put("id", m.id)
                put("conversation_id", convId)
                put("seq", idx)
                put("role", m.role.name)
                put("content", m.content)
                put("thought_text", m.thoughtText ?: JSONObject.NULL)
                put("model_id", m.modelId ?: JSONObject.NULL)
                put("tool_calls", tools)
                put("attachments", atts)
                put("created_at_ms", m.createdAt)
            })
        }
        return arr
    }

    private suspend fun pushArchivePdfsInternal(ctx: Context, cfg: SupabaseSyncConfig, owner: String): Int {
        val candidates = mutableListOf<File>()
        val internalArchive = File(ctx.filesDir, "StudyGem_Archive")
        if (internalArchive.exists()) {
            candidates += internalArchive.walkTopDown().filter { it.isFile && it.extension.equals("pdf", ignoreCase = true) }.toList()
        }
        runCatching {
            val downloads = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "StudyGem_Archive")
            if (downloads.exists()) {
                candidates += downloads.walkTopDown().filter { it.isFile && it.extension.equals("pdf", ignoreCase = true) }.toList()
            }
        }
        val unique = candidates.distinctBy { "${it.name}:${it.length()}" }.take(40)
        if (unique.isEmpty()) return 0

        val metaRows = JSONArray()
        var uploaded = 0
        for (f in unique) {
            val safeName = f.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val path = "$owner/pdfs/$safeName"
            val res = SupabaseClient.uploadFile(cfg, path, f, "application/pdf")
            if (res.isSuccess) {
                uploaded++
                metaRows.put(JSONObject().apply {
                    put("owner_id", owner)
                    put("storage_path", path)
                    put("file_name", f.name)
                    put("mime_type", "application/pdf")
                    put("size_bytes", f.length())
                })
            } else {
                Log.w(TAG, "Failed uploading PDF ${f.name}: ${res.exceptionOrNull()?.message}")
            }
        }
        if (metaRows.length() > 0) {
            SupabaseClient.upsertRows(cfg, "study_files", metaRows, "owner_id,storage_path").getOrThrow()
        }
        return uploaded
    }

    private fun serializeSharedPrefs(ctx: Context, name: String): String? {
        val all = ctx.getSharedPreferences(name, Context.MODE_PRIVATE).all
        if (all.isEmpty()) return null
        val root = JSONObject()
        all.forEach { (k, v) ->
            val entry = JSONObject()
            when (v) {
                is Boolean -> { entry.put("t", "b"); entry.put("v", v) }
                is Int -> { entry.put("t", "i"); entry.put("v", v) }
                is Long -> { entry.put("t", "l"); entry.put("v", v) }
                is Float -> { entry.put("t", "f"); entry.put("v", v.toDouble()) }
                is String -> { entry.put("t", "s"); entry.put("v", v) }
                is Set<*> -> {
                    entry.put("t", "ss")
                    entry.put("v", JSONArray(v.filterIsInstance<String>()))
                }
            }
            if (entry.has("t")) root.put(k, entry)
        }
        return root.toString()
    }

    private fun restoreSharedPrefs(ctx: Context, name: String, payload: String) {
        val root = runCatching { JSONObject(payload) }.getOrNull() ?: return
        val editor = ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
        root.keys().forEach { k ->
            val entry = root.optJSONObject(k) ?: return@forEach
            when (entry.optString("t")) {
                "b" -> editor.putBoolean(k, entry.optBoolean("v"))
                "i" -> editor.putInt(k, entry.optInt("v"))
                "l" -> editor.putLong(k, entry.optLong("v"))
                "f" -> editor.putFloat(k, entry.optDouble("v").toFloat())
                "s" -> editor.putString(k, entry.optString("v"))
                "ss" -> {
                    val arr = entry.optJSONArray("v") ?: JSONArray()
                    val set = (0 until arr.length()).map { arr.optString(it) }.toSet()
                    editor.putStringSet(k, set)
                }
            }
        }
        editor.apply()
    }
}
