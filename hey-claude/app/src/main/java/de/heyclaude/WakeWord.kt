package de.heyclaude

import org.json.JSONObject

/** Auswertung der Vosk-Ergebnisse: Wurde "Hey/Hi/Okay Claude" sicher erkannt? */
object WakeWord {
    /** Grammatik: nur diese Sätze, alles andere landet in [unk]. */
    const val GRAMMAR = """["hey claude", "hi claude", "okay claude", "[unk]"]"""
    private val PREFIXES = setOf("hey", "hi", "okay")

    /** Liefert die Konfidenz für "claude", wenn ausgelöst werden soll, sonst null. */
    fun detect(resultJson: String, minConf: Double): Double? {
        val words = JSONObject(resultJson).optJSONArray("result") ?: return null
        for (i in 0 until words.length() - 1) {
            val a = words.getJSONObject(i)
            val b = words.getJSONObject(i + 1)
            if (a.optString("word") in PREFIXES && b.optString("word") == "claude" &&
                a.optDouble("conf", 0.0) >= 0.5 && b.optDouble("conf", 0.0) >= minConf
            ) {
                return b.optDouble("conf")
            }
        }
        return null
    }

    fun text(resultJson: String): String = JSONObject(resultJson).optString("text")
}
