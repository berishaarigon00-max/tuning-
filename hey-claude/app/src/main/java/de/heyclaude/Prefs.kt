package de.heyclaude

import android.content.Context

/** Einstellungen der App. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("heyclaude", Context.MODE_PRIVATE)

    /** Soll die Erkennung laufen (wird nach Neustart/Update wiederhergestellt). */
    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    var launchMethod: LaunchMethod
        get() = LaunchMethod.entries.getOrElse(sp.getInt("method", 0)) { LaunchMethod.AUTO }
        set(v) = sp.edit().putInt("method", v.ordinal).apply()

    var sensitivity: Sensitivity
        get() = Sensitivity.entries.getOrElse(sp.getInt("sensitivity", 1)) { Sensitivity.NORMAL }
        set(v) = sp.edit().putInt("sensitivity", v.ordinal).apply()

    /** Nach dem Auslösen das Mikrofon so lange freigeben, damit Claude es nutzen kann. */
    var pauseSeconds: Int
        get() = sp.getInt("pause", 15)
        set(v) = sp.edit().putInt("pause", v).apply()

    /** Wörter, nach denen die Bedienungshilfe den Sprachmodus-Knopf in Claude sucht. */
    var voiceButtonLabels: String
        get() = sp.getString("labels", DEFAULT_LABELS)!!
        set(v) = sp.edit().putString("labels", v).apply()

    companion object {
        const val DEFAULT_LABELS = "Sprachmodus, Voice mode, Start voice, Sprache, Voice"
    }
}

enum class Sensitivity(val label: String, val minConf: Double) {
    STRICT("Streng (weniger Fehlalarme)", 0.90),
    NORMAL("Normal", 0.75),
    LOOSE("Locker (reagiert leichter)", 0.55),
}
