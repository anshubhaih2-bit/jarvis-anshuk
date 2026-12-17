package com.anshu.jarvis

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Foreground service that keeps listening for "Hey Jarvis" / "Hello Jarvis" / "Suno Jarvis".
 * When heard, it opens MainActivity (with the rest of the sentence as a command, if any).
 * Wake detection uses Android's SpeechRecognizer in a restart loop (no extra keys / models needed).
 */
class WakeService : Service() {
    companion object {
        @Volatile var instance: WakeService? = null
        private const val CH = "jarvis_wake"
        private const val CH_ALERT = "jarvis_wake_alert"
        private const val NOTIF_ID = 41
        private val WAKE = Regex(
            "(jarvis|jarvish|jarwis|jaarvis|jervis|garvis|जार्विस|जारविस|जर्विस|जार्विश|जारविश|जार्वीस|जर्वीस|जार्विज़|जार्विज)",
            RegexOption.IGNORE_CASE
        )
    }

    private val h = Handler(Looper.getMainLooper())
    private var rec: SpeechRecognizer? = null
    private var paused = false
    private var lang = "en-IN"
    private var errStreak = 0
    private val mutedStreams = mutableListOf<Int>()

    private val restart = Runnable { startRec() }
    private val unmute = Runnable { unmuteBeep() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            getSharedPreferences("jarvis", MODE_PRIVATE).edit().putBoolean("wake", false).putBoolean("live", false).apply()   // notification "Turn off" = user switches Live mode off too
            stopSelf()
            return START_NOT_STICKY
        }
        lang = intent?.getStringExtra("lang") ?: getSharedPreferences("jarvis", MODE_PRIVATE).getString("lang", "en-IN") ?: "en-IN"
        try {
            createChannels()
            val n = buildNotif()
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(NOTIF_ID, n)
        } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        instance = this
        paused = false
        errStreak = 0
        h.removeCallbacks(restart)
        h.postDelayed(restart, 300)
        return START_STICKY   // if Android kills the service, bring it back (it only stops when the user turns it off)
    }

    override fun onDestroy() {
        instance = null
        h.removeCallbacksAndMessages(null)
        killRec()
        unmuteBeep()
        super.onDestroy()
    }

    // ---- called by MainActivity: free the mic while the app itself is on screen ----
    fun pauseListening() { paused = true; h.removeCallbacks(restart); killRec() }
    fun resumeListening() { paused = false; errStreak = 0; h.removeCallbacks(restart); h.postDelayed(restart, 900) }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "JARVIS hands-free", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "JARVIS wake alert", NotificationManager.IMPORTANCE_HIGH))
    }

    @Suppress("DEPRECATION")
    private fun builder(ch: String): Notification.Builder =
        if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, ch) else Notification.Builder(this)

    @Suppress("DEPRECATION")
    private fun buildNotif(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, WakeService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE)
        return builder(CH)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS is listening")
            .setContentText("Say \"Hey Jarvis\" from anywhere")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_delete, "Turn off", stop)
            .build()
    }

    private fun startRec() {
        if (paused || instance == null) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { stopSelf(); return }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { stopSelf(); return }
        killRec()
        muteBeep()
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        r.setRecognitionListener(listener)
        rec = r
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        )
    }

    private fun killRec() {
        rec?.let { try { it.cancel(); it.destroy() } catch (e: Exception) { } }
        rec = null
    }

    private fun again(delay: Long) {
        h.removeCallbacks(restart)
        if (!paused && instance != null) h.postDelayed(restart, delay)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { }
        override fun onBeginningOfSpeech() { }
        override fun onRmsChanged(rmsdB: Float) { }
        override fun onBufferReceived(buffer: ByteArray?) { }
        override fun onEndOfSpeech() { }
        override fun onEvent(eventType: Int, params: Bundle?) { }
        override fun onPartialResults(partialResults: Bundle?) { }

        override fun onError(error: Int) {
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { stopSelf(); return }
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> { errStreak = 0; again(250) }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> again(1500)
                else -> { errStreak++; again(minOf(6000L, 600L * errStreak)) }
            }
        }

        override fun onResults(results: Bundle?) {
            errStreak = 0
            val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
            for (t in list) {
                val m = WAKE.find(t) ?: continue
                val rest = t.substring(m.range.last + 1)
                    .trim { it.isWhitespace() || it in ",.!?-:;" }
                    .replace(Regex("^(suno|sun|सुनो|सुन)\\s+", RegexOption.IGNORE_CASE), "")
                onWake(rest)
                return
            }
            again(150)
        }
    }

    private fun onWake(rest: String) {
        killRec()
        paused = true   // MainActivity.onPause() resumes listening when the user leaves the app again
        val live = getSharedPreferences("jarvis", MODE_PRIVATE).getBoolean("live", false)
        val i = Intent(this, if (live) SheetActivity::class.java else MainActivity::class.java)   // Live mode: small bottom panel
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            .putExtra("wake", true)
            .putExtra("cmd", rest)
        val canLaunch = Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(this)
        var launched = false
        if (canLaunch) {
            try { startActivity(i); launched = true } catch (e: Exception) { }
        }
        if (!launched) {
            // No "Display over other apps" permission: show a tappable alert instead
            try {
                val pi = PendingIntent.getActivity(this, 2, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                @Suppress("DEPRECATION")
                val n = builder(CH_ALERT)
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentTitle("JARVIS heard you")
                    .setContentText("Tap to open JARVIS")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build()
                getSystemService(NotificationManager::class.java).notify(NOTIF_ID + 1, n)
            } catch (e: Exception) { }
            paused = false
            again(4000)
        }
    }

    // ---- try to hide the recognizer start "beep" (only streams that were not already muted) ----
    private fun muteBeep() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            unmuteBeep()
            val want = mutableListOf(AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM)
            if (!am.isMusicActive) want.add(AudioManager.STREAM_MUSIC)
            for (s in want) {
                if (!am.isStreamMute(s)) {
                    try { am.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, 0); mutedStreams.add(s) } catch (e: Exception) { }
                }
            }
            h.removeCallbacks(unmute)
            h.postDelayed(unmute, 900)
        } catch (e: Exception) { }
    }

    private fun unmuteBeep() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            for (s in mutedStreams) { try { am.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, 0) } catch (e: Exception) { } }
        } catch (e: Exception) { }
        mutedStreams.clear()
    }
}
