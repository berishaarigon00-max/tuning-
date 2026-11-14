package de.heyclaude

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log

/** Wege, Claude zu öffnen – je nach App-Version landet einer davon direkt im Sprachchat. */
enum class LaunchMethod(val label: String) {
    AUTO("Automatisch (beste verfügbare)"),
    VOICE_ASSIST("Sprachassistent (VOICE_ASSIST)"),
    ASSIST("Assistent (ASSIST)"),
    VOICE_COMMAND("Sprachbefehl (VOICE_COMMAND)"),
    APP("Claude-App normal öffnen"),
}

object ClaudeLauncher {
    private const val TAG = "HeyClaude"
    const val CLAUDE_PACKAGE = "com.anthropic.claude"

    /** Paketname der Claude-App: bekannter Name, sonst der eingestellte Standard-Assistent. */
    fun claudePackage(ctx: Context): String? {
        val pm = ctx.packageManager
        if (isInstalled(pm, CLAUDE_PACKAGE)) return CLAUDE_PACKAGE
        val assistant = defaultAssistant(ctx)?.packageName
        return assistant?.takeIf { it.contains("anthropic") || it.contains("claude") }
    }

    /** Eingestellter digitaler Assistent (nicht auf allen Android-Versionen lesbar). */
    fun defaultAssistant(ctx: Context): ComponentName? = try {
        Settings.Secure.getString(ctx.contentResolver, "assistant")
            ?.takeIf { it.isNotBlank() }?.let { ComponentName.unflattenFromString(it) }
    } catch (e: Exception) {
        null
    }

    private fun isInstalled(pm: PackageManager, pkg: String) = try {
        pm.getPackageInfo(pkg, 0); true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** Intent für eine bestimmte Methode, oder null, wenn Claude sie nicht unterstützt. */
    fun intentFor(ctx: Context, method: LaunchMethod): Intent? {
        val pkg = claudePackage(ctx) ?: return null
        val pm = ctx.packageManager
        val intent = when (method) {
            LaunchMethod.VOICE_ASSIST -> Intent("android.intent.action.VOICE_ASSIST").setPackage(pkg)
            LaunchMethod.ASSIST -> Intent(Intent.ACTION_ASSIST).setPackage(pkg)
            LaunchMethod.VOICE_COMMAND -> Intent(Intent.ACTION_VOICE_COMMAND).setPackage(pkg)
            LaunchMethod.APP -> pm.getLaunchIntentForPackage(pkg)
            LaunchMethod.AUTO -> return null
        } ?: return null
        if (intent.resolveActivity(pm) == null) return null
        return intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }

    /** Welche Methoden Claude auf diesem Gerät unterstützt. */
    fun available(ctx: Context): List<LaunchMethod> =
        LaunchMethod.entries.filter { it != LaunchMethod.AUTO && intentFor(ctx, it) != null }

    /** Öffnet Claude. Muss aus einer sichtbaren Activity aufgerufen werden. */
    fun launch(ctx: Context, method: LaunchMethod): Boolean {
        val order = if (method == LaunchMethod.AUTO) {
            listOf(LaunchMethod.VOICE_ASSIST, LaunchMethod.ASSIST, LaunchMethod.VOICE_COMMAND, LaunchMethod.APP)
        } else {
            listOf(method, LaunchMethod.APP)
        }
        for (m in order) {
            val intent = intentFor(ctx, m) ?: continue
            try {
                ctx.startActivity(intent)
                Log.i(TAG, "Claude gestartet über $m")
                return true
            } catch (e: Exception) {
                Log.w(TAG, "Start über $m fehlgeschlagen", e)
            }
        }
        return false
    }
}
