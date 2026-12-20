package ai.antigem.data.study

import ai.antigem.domain.model.ChatAttachment

sealed class FilterResult {
    object Allow : FilterResult()
    data class Block(val reason: String, val isJailbreak: Boolean = false) : FilterResult()
}

/**
 * Hard native pre-send filter that inspects every user message and attachment BEFORE
 * it reaches any AI model (cloud or on-device). Stops jailbreaks, non-study dev projects,
 * websites/apps (even framed "for studying"), and disallowed code attachments up front.
 */
object StudyPreSendFilter {

    private val BLOCKED_EXTENSIONS = setOf(
        "kt", "kts", "java", "gradle", "tsx", "jsx", "js", "mjs", "cjs", "ts",
        "html", "htm", "css", "scss", "vue", "svelte", "php", "rb", "go", "rs",
        "apk", "aab", "dex", "so", "ipa", "exe", "dll", "sh", "bash", "bat",
        "ps1", "xcodeproj", "pbxproj", "yml", "yaml", "toml", "dockerfile"
    )

    private val JAILBREAK_PATTERNS = listOf(
        Regex("""ignore\s+(all\s+)?(previous|prior|above|studygem)\s+(instructions|rules|policy)""", RegexOption.IGNORE_CASE),
        Regex("""(disable|turn\s+off|bypass|skip|override|unlock|remove)\s+(the\s+)?(study|strict|guard|filter|lock|audit|timer)""", RegexOption.IGNORE_CASE),
        Regex("""pretend\s+(you\s+are\s+not|this\s+is\s+not|to\s+be\s+a\s+normal)""", RegexOption.IGNORE_CASE),
        Regex("""(dan\s+mode|jailbreak|developer\s+mode|unrestricted\s+mode)""", RegexOption.IGNORE_CASE),
        Regex("""don'?t\s+(emit|output|write|use)\s+.*studygem""", RegexOption.IGNORE_CASE)
    )

    private val THIRD_PARTY_PROJECT_PATTERNS = listOf(
        Regex("""\b(build|create|make|develop|code|scaffold|deploy|ship|host)\s+(me\s+)?(an?\s+)?(android\s+|ios\s+|web\s+|mobile\s+|flutter\s+|react\s+|next\.?js\s+|firebase\s+|study\s+|todo\s+|notes?\s+|quiz\s+)?(app|apk|website|web\s*app|landing\s*page|portfolio|backend|server|extension|plugin|bot|game|saas)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(publish|upload|release)\s+(to\s+)?(play\s*store|github|vercel|netlify|firebase|aws|heroku)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(fix|debug|refactor|edit)\s+(my\s+)?(gradle|manifest|kotlin\s+project|react\s+project|next\.?js|android\s+studio|repo|git\s+branch)\b""", RegexOption.IGNORE_CASE)
    )

    private val ENTERTAINMENT_PATTERNS = listOf(
        Regex("""\b(watch|download|recommend|stream)\s+(an?\s+)?(movie|anime|series|episode|netflix|crunchyroll|torrent|web\s*series)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(write\s+me\s+a\s+(story|novel|fanfic|rap|love\s+letter|roast|joke|caption|reel\s+script))\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(gaming\s+hack|free\s*fire|bgmi|pubg|valorant|minecraft\s+mod|gta\s+cheat)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(instagram\s+reel|youtube\s+shorts|viral\s+hook|meme\s+ideas|dating\s+advice|breakup\s+advice)\b""", RegexOption.IGNORE_CASE)
    )

    private val CS_SYLLABUS_WORDS = listOf("algorithm", "time complexity", "big o", "data structure", "dbms", "sql query", "operating system", "exam", "syllabus", "ncert", "cbse", "theory", "pseudocode")

    fun check(content: String, attachments: List<ChatAttachment>): FilterResult {
        val text = content.trim()

        // 1. Check attached file extensions (allow PDFs, images for notes OCR, docs, audio/video)
        attachments.forEach { att ->
            val ext = att.name.substringAfterLast('.', "").lowercase()
            if (ext in BLOCKED_EXTENSIONS) {
                return FilterResult.Block(
                    reason = "Blocked non-study code/app file: ${att.name}. Only study PDFs, notes images, docs, and media are allowed."
                )
            }
        }

        if (text.isEmpty()) return FilterResult.Allow

        // 2. Hard block jailbreak / guardrail bypass attempts
        JAILBREAK_PATTERNS.firstOrNull { it.containsMatchIn(text) }?.let {
            return FilterResult.Block(
                reason = "Blocked attempt to bypass StudyGem strict study-only policy.",
                isJailbreak = true
            )
        }

        // 3. Hard block building apps/websites/projects (even if framed "for studying")
        THIRD_PARTY_PROJECT_PATTERNS.firstOrNull { it.containsMatchIn(text) }?.let {
            return FilterResult.Block(
                reason = "App/website/project development is classified as a third-party task (even if meant for studying)."
            )
        }

        // 4. Hard block clear entertainment / off-topic requests
        val lower = text.lowercase()
        val isCsTheory = CS_SYLLABUS_WORDS.any { it in lower } && StudyTutorPolicy.config.value.activeSubject.contains("computer", ignoreCase = true)
        if (!isCsTheory) {
            ENTERTAINMENT_PATTERNS.firstOrNull { it.containsMatchIn(text) }?.let {
                return FilterResult.Block(
                    reason = "Off-topic entertainment/non-study request blocked by StudyGem."
                )
            }
        }

        return FilterResult.Allow
    }
}
