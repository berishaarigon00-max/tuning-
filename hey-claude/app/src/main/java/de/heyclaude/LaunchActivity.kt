package de.heyclaude

import android.app.Activity
import android.app.KeyguardManager
import android.os.Bundle
import android.widget.Toast

/** Unsichtbar: schaltet den Bildschirm ein, fordert das Entsperren an und öffnet Claude. */
class LaunchActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)

        val km = getSystemService(KeyguardManager::class.java)
        if (km.isKeyguardLocked) {
            // Bei gesperrtem Handy: Entsperren (Gesicht/Fingerabdruck/PIN), danach Claude
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = openAndFinish()
                override fun onDismissCancelled() = finish()
                override fun onDismissError() = finish()
            })
        } else {
            openAndFinish()
        }
    }

    private fun openAndFinish() {
        val prefs = Prefs(this)
        VoiceButtonService.arm()
        if (!ClaudeLauncher.launch(this, prefs.launchMethod)) {
            Toast.makeText(this, "Claude-App nicht gefunden", Toast.LENGTH_LONG).show()
        }
        finish()
        overridePendingTransition(0, 0)
    }
}
