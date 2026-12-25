package ai.antigem.data.study.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class CloudConversation(
    val id: String,
    val title: String,
    val agentKind: String,
    val modelId: String,
    val summary: String?,
    val stepCount: Int,
    val archived: Boolean,
    val updatedAtMs: Long
)

data class CloudMessage(
    val id: String,
    val conversationId: String,
    val seq: Int,
    val role: String,
    val content: String,
    val modelId: String?,
    val createdAtMs: Long
)

data class CloudSearchHit(
    val messageId: String,
    val conversationId: String,
    val role: String,
    val snippet: String,
    val createdAtMs: Long
)

/**
 * Minimal Supabase REST (PostgREST + Storage) client built on the app's existing OkHttp 4.12 dependency.
 * Adds zero new libraries and keeps APK/dex size unchanged.
 */
object SupabaseClient {
    const val STORAGE_BUCKET = "studygem-files"

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    private fun baseHeaders(builder: Request.Builder, cfg: SupabaseSyncConfig): Request.Builder =
        builder
            .header("apikey", cfg.anonKey.trim())
            .header("Authorization", "Bearer ${cfg.anonKey.trim()}")

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    suspend fun testConnection(cfg: SupabaseSyncConfig): Result<String> = withContext(Dispatchers.IO) {
        if (!cfg.isConfigured) {
            return@withContext Result.failure(IllegalArgumentException("Enter a valid https:// Supabase URL and anon key."))
        }
        runCatching {
            val url = "${cfg.normalizedUrl}/rest/v1/study_blobs?select=blob_key&owner_id=eq.${encode(cfg.cleanOwnerId)}&limit=1"
            val req = baseHeaders(Request.Builder().url(url).get(), cfg).build()
            http.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    throw IllegalStateException("HTTP ${res.code}: ${body.take(240).ifBlank { res.message }}")
                }
                "Connected to Supabase (${cfg.normalizedUrl.removePrefix("https://")})"
            }
        }
    }

    suspend fun upsertRows(
        cfg: SupabaseSyncConfig,
        table: String,
        rows: JSONArray,
        onConflict: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (rows.length() == 0) return@withContext Result.success(Unit)
        if (!cfg.isConfigured) {
            return@withContext Result.failure(IllegalArgumentException("Supabase is not configured."))
        }
        runCatching {
            val url = "${cfg.normalizedUrl}/rest/v1/$table?on_conflict=${encode(onConflict)}"
            val req = baseHeaders(
                Request.Builder()
                    .url(url)
                    .post(rows.toString().toRequestBody(JSON_MEDIA))
                    .header("Prefer", "resolution=merge-duplicates,return=minimal"),
                cfg
            ).build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    val body = res.body?.string().orEmpty()
                    throw IllegalStateException("Upsert $table failed (HTTP ${res.code}): ${body.take(260)}")
                }
            }
        }
    }

    suspend fun fetchRows(
        cfg: SupabaseSyncConfig,
        table: String,
        select: String = "*",
        filters: Map<String, String> = emptyMap(),
        order: String? = null,
        limit: Int? = null
    ): Result<JSONArray> = withContext(Dispatchers.IO) {
        if (!cfg.isConfigured) {
            return@withContext Result.failure(IllegalArgumentException("Supabase is not configured."))
        }
        runCatching {
            val params = buildList {
                add("select=${encode(select)}")
                filters.forEach { (k, v) -> add("$k=$v") }
                if (!order.isNullOrBlank()) add("order=${encode(order)}")
                if (limit != null) add("limit=$limit")
            }.joinToString("&")
            val url = "${cfg.normalizedUrl}/rest/v1/$table?$params"
            val req = baseHeaders(Request.Builder().url(url).get(), cfg).build()
            http.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    throw IllegalStateException("Select $table failed (HTTP ${res.code}): ${body.take(260)}")
                }
                if (body.isBlank()) JSONArray() else JSONArray(body)
            }
        }
    }

    suspend fun searchMessages(
        cfg: SupabaseSyncConfig,
        query: String,
        limit: Int = 30
    ): Result<JSONArray> {
        val clean = query.trim()
        if (clean.isEmpty()) return Result.success(JSONArray())
        return fetchRows(
            cfg = cfg,
            table = "messages",
            select = "id,conversation_id,role,content,created_at_ms",
            filters = mapOf(
                "owner_id" to "eq.${encode(cfg.cleanOwnerId)}",
                "tsv" to "plfts(english).${encode(clean)}"
            ),
            order = "created_at_ms.desc",
            limit = limit
        )
    }

    suspend fun keepAlivePing(cfg: SupabaseSyncConfig): Result<String> = testConnection(cfg)

    suspend fun fetchConversations(
        cfg: SupabaseSyncConfig,
        limit: Int = 80
    ): Result<List<CloudConversation>> = fetchRows(
        cfg = cfg,
        table = "conversations",
        select = "id,title,agent_kind,model_id,summary,step_count,archived,updated_at_ms",
        filters = mapOf("owner_id" to "eq.${encode(cfg.cleanOwnerId)}"),
        order = "updated_at_ms.desc",
        limit = limit
    ).map { arr ->
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id")
            if (id.isBlank()) return@mapNotNull null
            CloudConversation(
                id = id,
                title = o.optString("title", "Untitled Chat"),
                agentKind = o.optString("agent_kind", "AGY"),
                modelId = o.optString("model_id", ""),
                summary = if (o.isNull("summary")) null else o.optString("summary"),
                stepCount = o.optInt("step_count", 0),
                archived = o.optBoolean("archived", false),
                updatedAtMs = o.optLong("updated_at_ms", 0L)
            )
        }
    }

    suspend fun fetchMessages(
        cfg: SupabaseSyncConfig,
        conversationId: String,
        limit: Int = 200
    ): Result<List<CloudMessage>> = fetchRows(
        cfg = cfg,
        table = "messages",
        select = "id,conversation_id,seq,role,content,model_id,created_at_ms",
        filters = mapOf(
            "owner_id" to "eq.${encode(cfg.cleanOwnerId)}",
            "conversation_id" to "eq.${encode(conversationId)}"
        ),
        order = "seq.asc",
        limit = limit
    ).map { arr ->
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id")
            if (id.isBlank()) return@mapNotNull null
            CloudMessage(
                id = id,
                conversationId = o.optString("conversation_id", conversationId),
                seq = o.optInt("seq", i),
                role = o.optString("role", "USER"),
                content = o.optString("content", ""),
                modelId = if (o.isNull("model_id")) null else o.optString("model_id"),
                createdAtMs = o.optLong("created_at_ms", 0L)
            )
        }
    }

    suspend fun searchMessagesTyped(
        cfg: SupabaseSyncConfig,
        query: String,
        limit: Int = 30
    ): Result<List<CloudSearchHit>> = searchMessages(cfg, query, limit).map { arr ->
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val msgId = o.optString("id")
            val convId = o.optString("conversation_id")
            if (msgId.isBlank() || convId.isBlank()) return@mapNotNull null
            val text = o.optString("content", "").replace('\n', ' ').trim()
            CloudSearchHit(
                messageId = msgId,
                conversationId = convId,
                role = o.optString("role", "USER"),
                snippet = if (text.length > 180) text.take(180) + "…" else text,
                createdAtMs = o.optLong("created_at_ms", 0L)
            )
        }
    }

    suspend fun uploadFile(
        cfg: SupabaseSyncConfig,
        storagePath: String,
        file: File,
        mimeType: String = "application/pdf"
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!cfg.isConfigured) {
            return@withContext Result.failure(IllegalArgumentException("Supabase is not configured."))
        }
        runCatching {
            val cleanPath = storagePath.trimStart('/')
            val url = "${cfg.normalizedUrl}/storage/v1/object/$STORAGE_BUCKET/$cleanPath"
            val body = file.asRequestBody(mimeType.toMediaType())
            val req = baseHeaders(
                Request.Builder()
                    .url(url)
                    .post(body)
                    .header("x-upsert", "true"),
                cfg
            ).build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    val err = res.body?.string().orEmpty()
                    throw IllegalStateException("Upload $cleanPath failed (HTTP ${res.code}): ${err.take(260)}")
                }
            }
        }
    }
}
