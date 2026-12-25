package ai.antigem.data.study.sync

import ai.antigem.BuildConfig
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SupabaseSyncConfig(
    val url: String = "",
    val anonKey: String = "",
    val ownerId: String = "personal",
    val enabled: Boolean = false,
    val autoSync: Boolean = true,
    val autoSyncStudy: Boolean = true,
    val syncConversations: Boolean = true,
    val syncPdfs: Boolean = true,
    val lastSyncAt: Long = 0L,
    val lastStatus: String = "Not configured",
    val lastError: String = ""
) {
    val normalizedUrl: String
        get() = url.trim().trimEnd('/')

    val isConfigured: Boolean
        get() = normalizedUrl.startsWith("https://") && anonKey.trim().isNotEmpty()

    val isActive: Boolean
        get() = enabled && isConfigured

    val cleanOwnerId: String
        get() = ownerId.trim().ifBlank { "personal" }
}

/**
 * Local-only configuration store for Supabase Cloud Sync.
 * Keys live strictly inside the device's private SharedPreferences and are never committed to Git.
 */
object SupabaseConfig {
    private const val PREFS = "studygem_supabase_sync"
    private const val KEY_URL = "url"
    private const val KEY_ANON = "anon_key"
    private const val KEY_OWNER = "owner_id"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_AUTO = "auto_sync"
    private const val KEY_AUTO_STUDY = "auto_sync_study"
    private const val KEY_CONVS = "sync_conversations"
    private const val KEY_PDFS = "sync_pdfs"
    private const val KEY_LAST_AT = "last_sync_at"
    private const val KEY_LAST_STATUS = "last_status"
    private const val KEY_LAST_ERROR = "last_error"

    private val _state = MutableStateFlow(SupabaseSyncConfig())
    val state: StateFlow<SupabaseSyncConfig> = _state.asStateFlow()

    @Volatile
    private var sp: SharedPreferences? = null

    fun init(context: Context) {
        if (sp != null) return
        synchronized(this) {
            if (sp != null) return
            val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            sp = p
            val defaultUrl = BuildConfig.SUPABASE_URL_DEFAULT.trim().trimEnd('/')
            val defaultKey = BuildConfig.SUPABASE_ANON_KEY_DEFAULT.trim()
            val hasDefaults = defaultUrl.startsWith("https://") && defaultKey.isNotEmpty()
            val savedUrl = p.getString(KEY_URL, null)
            val savedKey = p.getString(KEY_ANON, null)
            val effectiveUrl = if (!savedUrl.isNullOrBlank()) savedUrl else defaultUrl
            val effectiveKey = if (!savedKey.isNullOrBlank()) savedKey else defaultKey
            val defaultEnabled = if (p.contains(KEY_ENABLED)) p.getBoolean(KEY_ENABLED, false) else hasDefaults
            _state.value = SupabaseSyncConfig(
                url = effectiveUrl,
                anonKey = effectiveKey,
                ownerId = p.getString(KEY_OWNER, "personal") ?: "personal",
                enabled = defaultEnabled,
                autoSync = p.getBoolean(KEY_AUTO, true),
                autoSyncStudy = p.getBoolean(KEY_AUTO_STUDY, true),
                syncConversations = p.getBoolean(KEY_CONVS, true),
                syncPdfs = p.getBoolean(KEY_PDFS, true),
                lastSyncAt = p.getLong(KEY_LAST_AT, 0L),
                lastStatus = p.getString(KEY_LAST_STATUS, if (hasDefaults) "Pre-configured (ready)" else "Not configured")
                    ?: "Not configured",
                lastError = p.getString(KEY_LAST_ERROR, "") ?: ""
            )
        }
    }

    fun saveCredentials(url: String, anonKey: String, ownerId: String) {
        val cleanUrl = url.trim().trimEnd('/')
        val cleanKey = anonKey.trim()
        val cleanOwner = ownerId.trim().ifBlank { "personal" }
        update {
            it.copy(
                url = cleanUrl,
                anonKey = cleanKey,
                ownerId = cleanOwner,
                lastError = ""
            )
        }
    }

    fun setEnabled(enabled: Boolean) = update { it.copy(enabled = enabled) }
    fun setAutoSync(autoSync: Boolean) = update { it.copy(autoSync = autoSync) }
    fun setAutoSyncStudy(autoSyncStudy: Boolean) = update { it.copy(autoSyncStudy = autoSyncStudy) }
    fun setSyncConversations(value: Boolean) = update { it.copy(syncConversations = value) }
    fun setSyncPdfs(value: Boolean) = update { it.copy(syncPdfs = value) }

    fun recordStatus(status: String, error: String = "", markSyncedNow: Boolean = false) {
        update {
            it.copy(
                lastStatus = status,
                lastError = error,
                lastSyncAt = if (markSyncedNow) System.currentTimeMillis() else it.lastSyncAt
            )
        }
    }

    private fun update(transform: (SupabaseSyncConfig) -> SupabaseSyncConfig) {
        val next = transform(_state.value)
        _state.value = next
        sp?.edit()
            ?.putString(KEY_URL, next.url)
            ?.putString(KEY_ANON, next.anonKey)
            ?.putString(KEY_OWNER, next.ownerId)
            ?.putBoolean(KEY_ENABLED, next.enabled)
            ?.putBoolean(KEY_AUTO, next.autoSync)
            ?.putBoolean(KEY_AUTO_STUDY, next.autoSyncStudy)
            ?.putBoolean(KEY_CONVS, next.syncConversations)
            ?.putBoolean(KEY_PDFS, next.syncPdfs)
            ?.putLong(KEY_LAST_AT, next.lastSyncAt)
            ?.putString(KEY_LAST_STATUS, next.lastStatus)
            ?.putString(KEY_LAST_ERROR, next.lastError)
            ?.apply()
    }
}
