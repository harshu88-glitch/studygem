package ai.antigem.data.study

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class ThinkingCardMode(val id: String, val label: String) {
    AUTO("auto", "Auto (Random Mix)"),
    FLASHCARD("flashcard", "Flashcard Recall"),
    FORMULA("formula", "Key Formula"),
    TRAP("trap", "JEE/NEET Trap"),
    CUE("cue", "Breathing / Posture"),
    OFF("off", "Off");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

data class ThinkingCardItem(
    val id: String = UUID.randomUUID().toString().replace("-", "").take(8),
    val category: String, // "formula", "trap", "cue", "flashcard"
    val title: String,
    val body: String
)

/**
 * Zero-distraction "While AI Thinks" micro-revision store.
 * Mode can be chosen in Settings or set to AUTO (randomized across formulas, traps, cues,
 * and the student's own SM-2 flashcards). The AI can also append new items via JSON blocks.
 */
object WhileThinkingStore {
    private const val PREFS = "while_thinking_prefs"
    private const val KEY_MODE = "mode"
    private const val KEY_ITEMS = "items_json"
    private const val MAX_ITEMS = 120

    val THINK_CARDS_REGEX = Regex(
        """\[\[STUDYGEM_THINK_CARDS:\s*(\[[\s\S]*?\])\s*\]\]""",
        RegexOption.IGNORE_CASE
    )

    private var sp: SharedPreferences? = null

    private val _mode = MutableStateFlow(ThinkingCardMode.AUTO)
    val mode: StateFlow<ThinkingCardMode> = _mode.asStateFlow()

    private val _items = MutableStateFlow<List<ThinkingCardItem>>(defaultItems())
    val items: StateFlow<List<ThinkingCardItem>> = _items.asStateFlow()

    fun init(context: Context) {
        if (sp != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _mode.value = ThinkingCardMode.fromId(p.getString(KEY_MODE, ThinkingCardMode.AUTO.id))
        val raw = p.getString(KEY_ITEMS, null)
        if (!raw.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                val loaded = (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    ThinkingCardItem(
                        id = o.optString("id", UUID.randomUUID().toString().take(8)),
                        category = o.optString("category", "formula"),
                        title = o.optString("title"),
                        body = o.optString("body")
                    )
                }.filter { it.title.isNotBlank() && it.body.isNotBlank() }
                if (loaded.isNotEmpty()) _items.value = loaded
            }
        }
        sp = p
    }

    fun setMode(mode: ThinkingCardMode) {
        _mode.value = mode
        sp?.edit()?.putString(KEY_MODE, mode.id)?.apply()
    }

    fun addItem(category: String, title: String, body: String) {
        if (title.isBlank() || body.isBlank()) return
        val cat = category.lowercase().let { if (it in setOf("formula", "trap", "cue", "flashcard")) it else "formula" }
        val cleanTitle = title.trim().take(80)
        val cleanBody = body.trim().take(240)
        if (_items.value.any { it.title.equals(cleanTitle, ignoreCase = true) && it.body.equals(cleanBody, ignoreCase = true) }) return
        val next = (listOf(ThinkingCardItem(category = cat, title = cleanTitle, body = cleanBody)) + _items.value).take(MAX_ITEMS)
        saveItems(next)
    }

    /** Automatically learns a mistake trap card so it resurfaces while AI thinks. */
    fun addMistakeTrap(subject: String, topic: String, question: String, correctAnswer: String) {
        val shortQ = question.replace(Regex("""\s+"""), " ").trim().take(90)
        val shortA = correctAnswer.replace(Regex("""\s+"""), " ").trim().take(90)
        addItem(
            category = "trap",
            title = "Mistake • $subject ($topic)".take(60),
            body = "Don't miss: $shortQ → $shortA"
        )
    }

    /** Extracts & auto-saves any `[[STUDYGEM_THINK_CARDS: [...]]]` emitted by the AI Tutor. */
    fun ingestFromAssistantReply(content: String): Int {
        val match = THINK_CARDS_REGEX.find(content) ?: return 0
        val arrStr = match.groupValues.getOrNull(1) ?: return 0
        var added = 0
        runCatching {
            val arr = JSONArray(arrStr)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val cat = o.optString("category", "formula")
                val title = o.optString("title")
                val body = o.optString("body")
                if (title.isNotBlank() && body.isNotBlank()) {
                    val before = _items.value.size
                    addItem(cat, title, body)
                    if (_items.value.size > before || _items.value.any { it.title.equals(title.trim(), true) }) {
                        if (_items.value.size > before) added++
                    }
                }
            }
        }
        return added
    }

    fun stripMarker(content: String): String = THINK_CARDS_REGEX.replace(content, "").trim()

    fun deleteItem(id: String) {
        saveItems(_items.value.filterNot { it.id == id })
    }

    fun resetDefaults() = saveItems(defaultItems())

    /** Picks a fresh zero-distraction card obeying the selected mode (pulls live SM-2 flashcards too). */
    fun pickCard(seed: Int = 0, excludeId: String? = null): ThinkingCardItem? {
        val m = _mode.value
        if (m == ThinkingCardMode.OFF) return null
        val fcPool = StudyRepository.data.value.flashcards.map { c ->
            ThinkingCardItem(id = "fc_${c.id}", category = "flashcard", title = "Quick Recall • ${c.deck}", body = "${c.front} → ${c.back}".take(220))
        }
        val pool = when (m) {
            ThinkingCardMode.OFF -> emptyList()
            ThinkingCardMode.FLASHCARD -> fcPool.ifEmpty { _items.value.filter { it.category == "formula" } }
            ThinkingCardMode.FORMULA -> _items.value.filter { it.category == "formula" }
            ThinkingCardMode.TRAP -> _items.value.filter { it.category == "trap" }
            ThinkingCardMode.CUE -> _items.value.filter { it.category == "cue" }
            ThinkingCardMode.AUTO -> _items.value + fcPool
        }.ifEmpty { defaultItems() }
        val candidates = if (pool.size > 1 && excludeId != null) pool.filterNot { it.id == excludeId } else pool
        val idx = kotlin.math.abs((seed * 31) + (System.currentTimeMillis() / 1000L).toInt()) % candidates.size
        return candidates[idx]
    }

    private fun saveItems(list: List<ThinkingCardItem>) {
        _items.value = list
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(JSONObject().put("id", item.id).put("category", item.category).put("title", item.title).put("body", item.body))
        }
        sp?.edit()?.putString(KEY_ITEMS, arr.toString())?.apply()
    }

    private fun defaultItems(): List<ThinkingCardItem> = listOf(
        ThinkingCardItem(category = "formula", title = "Kinematics • Work-Energy", body = "W_net = ΔKE = ½m(v² − u²). Always check non-conservative forces (friction)."),
        ThinkingCardItem(category = "formula", title = "Electrostatics • Gauss's Law", body = "Φ = ∮ E·dA = q_enclosed / ε₀. Remember: q_outside contributes to E, NOT net flux."),
        ThinkingCardItem(category = "formula", title = "Chemistry • Gibbs Free Energy", body = "ΔG = ΔH − TΔS = −RT ln K. At equilibrium ΔG = 0 (NOT ΔG° = 0)."),
        ThinkingCardItem(category = "formula", title = "Calculus • Integration by Parts", body = "∫ u dv = uv − ∫ v du. Pick u using ILATE (Inverse, Log, Algebraic, Trig, Exp)."),
        ThinkingCardItem(category = "formula", title = "Optics • Mirror / Lens Sign", body = "Mirror: 1/v + 1/u = 1/f. Lens: 1/v − 1/u = 1/f. Always take light direction as +."),
        ThinkingCardItem(category = "trap", title = "JEE Trap • Wedge Normal Force", body = "N = mg cos θ is FALSE on a moving smooth wedge! Switch to non-inertial frame or use constraint equations."),
        ThinkingCardItem(category = "trap", title = "Organic Trap • Anti-Markovnikov", body = "Peroxide effect (ROOR) works ONLY for HBr — NOT for HCl or HI."),
        ThinkingCardItem(category = "trap", title = "Maths Trap • Dividing by x", body = "Never cancel a variable like (x − 2) from both sides without checking x = 2 as a valid root first."),
        ThinkingCardItem(category = "trap", title = "NEET/Chem Trap • s-p Mixing", body = "For B₂, C₂, N₂: π2p is LOWER than σ2p. For O₂, F₂: σ2p is LOWER than π2p."),
        ThinkingCardItem(category = "trap", title = "Physics Trap • Pure Rolling Friction", body = "Static friction in pure rolling does ZERO work on the rigid body (point of contact has v = 0)."),
        ThinkingCardItem(category = "cue", title = "Posture Check", body = "Drop your shoulders, unclench your jaw, keep eyes ~45 cm from the screen, and grab paper."),
        ThinkingCardItem(category = "cue", title = "4-4-6 Reset Breath", body = "Inhale slowly for 4s → hold 4s → exhale 6s. Resets focus before the next hard problem.")
    )
}
