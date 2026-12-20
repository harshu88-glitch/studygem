package ai.antigem.data.study

import android.content.Context
import android.os.Environment
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Append-only accountability log for StudyGem.
 * Writes every violation, pre-send block, clock tamper check, independent audit verdict,
 * probation start, archive path, lockdown, and unlock attempt to BOTH internal storage
 * and Downloads/StudyGem_Archive/audit_log.txt so records survive chat deletion.
 */
object StudyAuditLog {
    private const val TAG = "StudyAuditLog"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    private val _recent = MutableStateFlow<List<String>>(emptyList())
    val recent: StateFlow<List<String>> = _recent.asStateFlow()

    @Volatile
    private var internalFile: File? = null

    fun init(context: Context) {
        if (internalFile != null) return
        synchronized(this) {
            if (internalFile != null) return
            val dir = File(context.applicationContext.filesDir, "study").apply { mkdirs() }
            val f = File(dir, "audit_log.txt")
            internalFile = f
            if (f.exists()) {
                runCatching {
                    _recent.value = f.readLines().takeLast(60).reversed()
                }
            }
        }
    }

    fun record(event: String, detail: String) {
        val ts = fmt.format(Date())
        val cleanDetail = detail.replace('\n', ' ').trim().take(280)
        val line = "[$ts] $event | $cleanDetail"
        _recent.value = (listOf(line) + _recent.value).take(60)
        scope.launch {
            runCatching {
                internalFile?.let { f ->
                    f.parentFile?.mkdirs()
                    f.appendText(line + "\n")
                }
            }.onFailure { Log.w(TAG, "Internal audit log write failed", it) }

            runCatching {
                val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val dir = File(downloads, "StudyGem_Archive").apply { mkdirs() }
                File(dir, "audit_log.txt").appendText(line + "\n")
            }.onFailure { Log.w(TAG, "Downloads audit log mirror failed", it) }
        }
    }
}
