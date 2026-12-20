package ai.antigem.data.study

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * Bundles `jee-study-tutor` as StudyGem's default built-in skill:
 * 1. Installs `assets/default-skills/jee-study-tutor/` into `$HOME/.gemini/config/skills/jee-study-tutor/`
 *    so CLI agents (Antigravity, Claude, etc.) auto-discover it.
 * 2. Exposes its SKILL.md body directly to StudyTutorPolicy so even on-device/cloud chats without
 *    skill-file tools obey the exact struggle-first workflow and 7 active-study drills.
 */
object DefaultStudySkill {
    private const val TAG = "DefaultStudySkill"
    private const val ASSET_ROOT = "default-skills/jee-study-tutor"
    private const val SKILL_NAME = "jee-study-tutor"

    @Volatile
    private var cachedSkillBody: String = ""

    fun init(context: Context) {
        val appCtx = context.applicationContext
        // Read SKILL.md body once for StudyTutorPolicy injection
        if (cachedSkillBody.isBlank()) {
            runCatching {
                val raw = appCtx.assets.open("$ASSET_ROOT/SKILL.md").bufferedReader().use { it.readText() }
                // Strip YAML frontmatter so system prompt stays clean
                cachedSkillBody = raw.replace(Regex("""^---[\s\S]*?---\s*"""), "").trim()
            }.onFailure { Log.w(TAG, "Could not read default SKILL.md from assets", it) }
        }
        // Mirror bundled skill folder into home/.gemini/config/skills/jee-study-tutor/ on IO thread
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val destDir = File(appCtx.filesDir, "home/.gemini/config/skills/$SKILL_NAME")
                copyAssetDir(appCtx, ASSET_ROOT, destDir)
            }.onFailure { Log.w(TAG, "Could not install default jee-study-tutor skill", it) }
        }
    }

    /** Returns the embedded SKILL.md body (without YAML frontmatter) for prompt injection. */
    fun skillPromptBody(): String = cachedSkillBody

    /** Reads one of the 7 bundled drill prompt markdown files by filename. */
    fun readDrillPrompt(context: Context, fileName: String): String? = runCatching {
        context.applicationContext.assets
            .open("$ASSET_ROOT/references/prompts/$fileName")
            .bufferedReader()
            .use { it.readText().trim() }
    }.getOrNull()

    data class DrillEntry(val id: String, val title: String, val fileName: String, val starterPrompt: String)

    val drills: List<DrillEntry> = listOf(
        DrillEntry("01", "Confusing 2 Topics", "01-confusing-two-topics.md", "Run Drill 01 (Confusing two similar topics) from jee-study-tutor. Ask me which two topics I keep mixing up, then quiz me turn by turn until I get 5 in a row (reset to 0 on any mistake)."),
        DrillEntry("07", "Real-World Roleplay", "07-course-real-world-problem.md", "Run Drill 07 (Real-world problem roleplay) from jee-study-tutor on my active chapter. Give me a realistic Indian scenario and start with the first question only."),
        DrillEntry("09", "Stuck on a Topic", "09-stuck-on-a-topic.md", "Run Drill 09 (Why am I stuck on a topic) from jee-study-tutor. Ask me 4 diagnostic questions one by one to find my missing basic, then teach it and test me out of 5."),
        DrillEntry("11", "Learn from a Master", "11-learn-from-a-master.md", "Run Drill 11 (Learn from a master) from jee-study-tutor on a specific prerequisite concept I name—no made-up quotes, end with a check question."),
        DrillEntry("17", "Exam Memory Story", "17-exam-memory-story.md", "Run Drill 17 (Exam memory story) from jee-study-tutor. Ask me to paste the ordered process/list I need to memorize, then turn it into a vivid memory story and test my recall."),
        DrillEntry("19", "Understand Formulas", "19-understand-formulas.md", "Run Drill 19 (Understand formulas) from jee-study-tutor. Ask me for my chapter formulas (photo/PDF/text), then break down meaning, why, 2 question types, and 20 importable StudyGem flashcards."),
        DrillEntry("20", "5-Min Mind Map", "20-mind-map-revision.md", "Run Drill 20 (5-minute mind map revision) from jee-study-tutor on my notes or active syllabus unit for last-minute revision.")
    )

    private fun copyAssetDir(context: Context, assetPath: String, destDir: File) {
        val entries = context.assets.list(assetPath).orEmpty()
        if (entries.isEmpty()) {
            destDir.parentFile?.mkdirs()
            // Always refresh SKILL.md and reference prompts if missing or size differs
            val bytes = context.assets.open(assetPath).use { it.readBytes() }
            if (!destDir.exists() || destDir.length() != bytes.size.toLong()) {
                destDir.writeBytes(bytes)
            }
            return
        }
        destDir.mkdirs()
        entries.forEach { name ->
            copyAssetDir(context, "$assetPath/$name", File(destDir, name))
        }
    }
}
