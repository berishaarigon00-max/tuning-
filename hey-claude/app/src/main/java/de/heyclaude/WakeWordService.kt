package de.heyclaude

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

/**
 * Vordergrund-Dienst: hört offline (Vosk) auf "Hey Claude" und öffnet dann Claude.
 * Es verlässt kein Ton das Gerät.
 */
class WakeWordService : Service(), RecognitionListener {

    private val main = Handler(Looper.getMainLooper())
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var speech: SpeechService? = null
    private var lastTrigger = 0L
    private lateinit var prefs: Prefs

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        createChannels(this)
        try {
            startForeground(NOTIF_ID, buildNotification("Lade Spracherkennung …"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            // Android erlaubt den Mikrofon-Dienst nur, wenn er aus der sichtbaren App startet
            Log.w(TAG, "Start aus dem Hintergrund nicht erlaubt", e)
            showResumeNotification(this)
            stopSelf()
            return
        }
        running = true
        setStatus("Lade Spracherkennung …")
        StorageService.unpack(this, "model-en-us", "model",
            { m -> model = m; startListening() },
            { e -> setStatus("Fehler beim Laden des Modells: ${e.message}") })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            prefs.enabled = false
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun startListening() {
        val m = model ?: return
        try {
            stopListening()
            recognizer = Recognizer(m, SAMPLE_RATE, WakeWord.GRAMMAR).apply { setWords(true) }
            speech = SpeechService(recognizer, SAMPLE_RATE).also { it.startListening(this) }
            setStatus("Hört zu – sag „Hey Claude“")
        } catch (e: Exception) {
            Log.e(TAG, "Mikrofon-Start fehlgeschlagen", e)
            setStatus("Mikrofon nicht verfügbar – neuer Versuch …")
            main.postDelayed({ startListening() }, 5000)
        }
    }

    private fun stopListening() {
        speech?.stop()
        speech?.shutdown()
        speech = null
        recognizer?.close()
        recognizer = null
    }

    // ---------- Vosk-Callbacks ----------
    override fun onResult(hypothesis: String) = handle(hypothesis)
    override fun onFinalResult(hypothesis: String) = handle(hypothesis)
    override fun onPartialResult(hypothesis: String) {}
    override fun onTimeout() {}
    override fun onError(e: Exception) {
        Log.e(TAG, "Erkennungsfehler", e)
        setStatus("Fehler: ${e.message} – neuer Versuch …")
        main.postDelayed({ startListening() }, 3000)
    }

    private fun handle(json: String) {
        val text = WakeWord.text(json)
        if (text.isNotBlank() && text != "[unk]") lastHeard = text
        val conf = WakeWord.detect(json, prefs.sensitivity.minConf) ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - lastTrigger < 3000) return
        lastTrigger = now
        Log.i(TAG, "Aktivierungswort erkannt (Konfidenz $conf)")
        trigger()
    }

    private fun trigger() {
        triggerCount++
        // Mikrofon freigeben, damit Claude es sofort nutzen kann
        stopListening()
        val pause = prefs.pauseSeconds
        setStatus("Claude geöffnet – höre in $pause s wieder zu")
        openClaude(this)
        main.postDelayed({ if (running) startListening() }, pause * 1000L)
    }

    override fun onDestroy() {
        if (!running) return super.onDestroy()
        running = false
        main.removeCallbacksAndMessages(null)
        stopListening()
        model?.close()
        setStatus("Aus")
        super.onDestroy()
    }

    private fun setStatus(s: String) {
        status = s
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(s))
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1,
            Intent(this, WakeWordService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Hey Claude")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stopp", stop).build())
            .build()
    }

    companion object {
        private const val TAG = "HeyClaude"
        private const val SAMPLE_RATE = 16000f
        private const val NOTIF_ID = 1
        private const val LAUNCH_NOTIF_ID = 2
        private const val RESUME_NOTIF_ID = 3
        const val CHANNEL_SERVICE = "service"
        const val CHANNEL_LAUNCH = "launch"
        const val ACTION_STOP = "de.heyclaude.STOP"

        @Volatile var running = false
        @Volatile var status = "Aus"
        @Volatile var lastHeard = ""
        @Volatile var triggerCount = 0

        fun start(ctx: Context) {
            Prefs(ctx).enabled = true
            ctx.startForegroundService(Intent(ctx, WakeWordService::class.java))
        }

        fun stop(ctx: Context) {
            Prefs(ctx).enabled = false
            ctx.stopService(Intent(ctx, WakeWordService::class.java))
        }

        /** Benachrichtigung "pausiert – tippen zum Fortsetzen" (nach Neustart o. Ä.). */
        fun showResumeNotification(ctx: Context) {
            createChannels(ctx)
            val pi = PendingIntent.getActivity(ctx, 3,
                Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_AUTOSTART, true),
                PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(ctx, CHANNEL_SERVICE)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("Hey Claude ist pausiert")
                .setContentText("Tippen, um das Aktivierungswort wieder einzuschalten")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            ctx.getSystemService(NotificationManager::class.java).notify(RESUME_NOTIF_ID, n)
        }

        fun createChannels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_SERVICE, "Aktivierungswort",
                NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            nm.createNotificationChannel(NotificationChannel(CHANNEL_LAUNCH, "Claude starten",
                NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) })
        }

        /**
         * Startet die unsichtbare LaunchActivity (Bildschirm an, entsperren, Claude öffnen).
         * Aus dem Hintergrund klappt das direkt nur mit "Über anderen Apps anzeigen";
         * sonst über eine Vollbild-Benachrichtigung.
         */
        fun openClaude(ctx: Context) {
            val intent = Intent(ctx, LaunchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Settings.canDrawOverlays(ctx)) {
                ctx.startActivity(intent)
                return
            }
            val pi = PendingIntent.getActivity(ctx, 2, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = Notification.Builder(ctx, CHANNEL_LAUNCH)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("Hey Claude")
                .setContentText("Tippen, um Claude zu öffnen")
                .setCategory(Notification.CATEGORY_CALL)
                .setFullScreenIntent(pi, true)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setTimeoutAfter(10_000)
                .build()
            ctx.getSystemService(NotificationManager::class.java).notify(LAUNCH_NOTIF_ID, n)
        }
    }
}
