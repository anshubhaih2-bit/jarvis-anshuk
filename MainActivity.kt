package com.anshu.jarvis

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.provider.Settings
import android.util.Base64
import java.io.ByteArrayOutputStream
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.provider.ContactsContract
import android.telephony.SmsManager
import java.util.Locale

open class MainActivity : Activity() {
    // true in SheetActivity: the small Gemini-style panel that rises from the bottom
    protected open val sheet: Boolean get() = false
    protected lateinit var web: WebView
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val ui = Handler(Looper.getMainLooper())
    private var pageLoaded = false
    private var pendingWake: String? = null

    private fun emit(kind: String, value: String) {
        val js = "window.onNative&&window.onNative(" + JSONObject.quote(kind) + "," + JSONObject.quote(value) + ")"
        ui.post { web.evaluateJavascript(js, null) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF02060F.toInt()
        window.navigationBarColor = 0xFF040C1A.toInt()
        web = WebView(this)
        setContentView(web)
        web.setBackgroundColor(0xFF02060F.toInt())
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                pageLoaded = true
                pendingWake?.let { emit("wake", it); pendingWake = null }
            }
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                if (url.startsWith("file:")) return false
                if (deviceLocked() && !url.startsWith("tel:")) { emit("locked", ""); return true }
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) { }
                return true
            }
        }
        // The bridge must be registered BEFORE the page loads so window.Native exists when the page's script runs.
        web.addJavascriptInterface(Bridge(), "Native")
        // Lets you inspect the page from chrome://inspect when you install a debug build
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) WebView.setWebContentsDebuggingEnabled(true)
        web.loadUrl("file:///android_asset/index.html")
        handleWake(intent)
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) { emit("speakStart", "") }
                    override fun onDone(utteranceId: String?) { emit("speakEnd", "") }
                    override fun onError(utteranceId: String?) { emit("speakEnd", "") }
                    override fun onStop(utteranceId: String?, interrupted: Boolean) { emit("speakEnd", "") }
                })
            }
        }
    }

    // Phone is locked (lock screen showing). While locked JARVIS may only make calls and send SMS.
    private fun deviceLocked(): Boolean = try {
        (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
    } catch (e: Exception) { false }

    // Live mode: keep the screen on while JARVIS is open
    private fun keepOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun handleWake(i: Intent?) {
        val ii = i ?: return
        if (!ii.getBooleanExtra("wake", false)) return
        val cmd = ii.getStringExtra("cmd") ?: ""
        ii.removeExtra("wake")
        // Live mode: when JARVIS is called by voice, light up the screen and show over the lock screen
        if (getSharedPreferences("jarvis", MODE_PRIVATE).getBoolean("live", false) && Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true); setTurnScreenOn(true)
        }
        if (pageLoaded) emit("wake", cmd) else pendingWake = cmd
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWake(intent)
    }

    override fun onResume() {
        super.onResume()
        emit("resume", "")
        WakeService.instance?.pauseListening()   // app is on screen: give the mic to the app
    }

    override fun onPause() {
        recognizer?.cancel()
        emit("pause", "")
        keepOn(false)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(false); setTurnScreenOn(false) }
        WakeService.instance?.resumeListening()  // app left the screen: listen for "Hey Jarvis" again
        super.onPause()
    }

    override fun onDestroy() {
        recognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }

    // ---- runtime-permission helper for call / sms / contacts / bluetooth ----
    private var pendingAction: (() -> Unit)? = null
    private var pendingPerm = ""

    private fun withPerm(perm: String, action: () -> Unit) {
        if (checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) { action(); return }
        pendingAction = action
        pendingPerm = perm
        requestPermissions(arrayOf(perm), 7)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 10) {
            val p = permissions.firstOrNull()
            val granted = p != null && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            val blocked = p != null && !granted && !shouldShowRequestPermissionRationale(p)
            emit("permResult", JSONObject().put("key", if (p == null) "" else keyOf(p)).put("granted", granted).put("blocked", blocked).toString())
            return
        }
        if (requestCode == 9) {
            val denied = permissions.filterIndexed { i, _ -> grantResults.getOrNull(i) != PackageManager.PERMISSION_GRANTED }
                .joinToString(",") { it.substringAfterLast('.') }
            emit("setup", "done:" + denied)
            return
        }
        if (requestCode != 7) return
        val a = pendingAction
        pendingAction = null
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) a?.invoke()
        else emit("permDenied", pendingPerm.substringAfterLast('.'))
    }

    private fun permOf(key: String): String? = when (key) {
        "mic" -> Manifest.permission.RECORD_AUDIO
        "call" -> Manifest.permission.CALL_PHONE
        "sms" -> Manifest.permission.SEND_SMS
        "contacts" -> Manifest.permission.READ_CONTACTS
        "notifications" -> if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null
        "bluetooth" -> if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_CONNECT else null
        else -> null
    }

    private fun keyOf(perm: String): String = when (perm) {
        Manifest.permission.RECORD_AUDIO -> "mic"
        Manifest.permission.CALL_PHONE -> "call"
        Manifest.permission.SEND_SMS -> "sms"
        Manifest.permission.READ_CONTACTS -> "contacts"
        else -> perm.substringAfterLast('.').lowercase().let { if (it.startsWith("post_notif")) "notifications" else if (it.startsWith("bluetooth")) "bluetooth" else it }
    }

    private fun result(what: String, res: String, extra: String = "") =
        emit("cmd", JSONObject().put("what", what).put("res", res).put("extra", extra).toString())

    private fun a11yEnabled(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.contains("$packageName/")
    }

    private fun newTask(i: Intent) = i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun ensureMic(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        return false
    }

    private fun startListening(lang: String, barge: Boolean = false) {
        if (!ensureMic()) { emit("error", "not-allowed"); return }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { emit("error", "unavailable"); return }
        if (!barge) tts?.stop()   // barge-in: keep JARVIS talking until the user's voice is detected
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { emit("state", "listening") }
            override fun onBeginningOfSpeech() { }
            override fun onRmsChanged(rmsdB: Float) { emit("rms", rmsdB.toString()) }
            override fun onBufferReceived(buffer: ByteArray?) { }
            override fun onEndOfSpeech() { }
            override fun onEvent(eventType: Int, params: Bundle?) { }
            override fun onError(error: Int) {
                val code = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "no-speech"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "not-allowed"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "network"
                    else -> "unavailable"
                }
                emit("error", code)
            }
            override fun onResults(results: Bundle?) {
                val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (t.isNullOrBlank()) emit("error", "no-speech") else emit("final", t)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { emit("partial", it) }
            }
        })
        recognizer = r
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        r.startListening(i)
    }

    private fun launchables() = packageManager.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)

    private fun findByLabel(label: String): String? {
        val q = label.trim().lowercase()
        if (q.isEmpty()) return null
        val all = launchables().map { Pair(it.loadLabel(packageManager).toString().lowercase(), it.activityInfo.packageName) }
        return (all.firstOrNull { it.first == q } ?: all.firstOrNull { it.first.contains(q) })?.second
    }

    private fun launchPkg(pkg: String): Boolean {
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { startActivity(i); true } catch (e: Exception) { false }
    }

    inner class Bridge {
        // ---- Environment handshake: index.html calls this to PROVE it is running inside the JARVIS native app ----
        @JavascriptInterface fun bridgeVersion(): Int = 2
        @JavascriptInterface fun getInfo(): String = JSONObject()
            .put("native", true)
            .put("bridge", 2)
            .put("package", packageName)
            .put("sdk", Build.VERSION.SDK_INT)
            .put("sheet", sheet)
            .toString()
        @JavascriptInterface fun requestMic() { ui.post { ensureMic() } }
        @JavascriptInterface fun listen(lang: String) { ui.post { startListening(lang) } }
        @JavascriptInterface fun listenBarge(lang: String) { ui.post { startListening(lang, true) } }
        @JavascriptInterface fun setLive(on: Boolean) {
            getSharedPreferences("jarvis", MODE_PRIVATE).edit().putBoolean("live", on).apply()
            if (!on) ui.post { keepOn(false) }
        }
        // keep the screen awake only while a live conversation is running
        @JavascriptInterface fun keepScreen(on: Boolean) { ui.post { keepOn(on) } }
        // conversation finished: go back to the app the user was using; the wake listener takes over
        @JavascriptInterface fun standby() { ui.post { if (sheet) finish() else moveTaskToBack(true) } }
        @JavascriptInterface fun isSheet(): Boolean = sheet
        @JavascriptInterface fun liveWanted(): Boolean = getSharedPreferences("jarvis", MODE_PRIVATE).getBoolean("live", false)
        @JavascriptInterface fun stopListening() { ui.post { recognizer?.stopListening() } }
        @JavascriptInterface fun stopSpeak() { ui.post { tts?.stop() } }
        @JavascriptInterface fun speak(text: String, lang: String, rate: Float) {
            ui.post {
                if (!ttsReady) { emit("speakEnd", ""); return@post }
                tts?.language = Locale.forLanguageTag(lang)
                tts?.setPitch(0.9f)
                tts?.setSpeechRate(rate)
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis")
            }
        }
        @JavascriptInterface fun openApp(pkg: String, label: String, action: String): Boolean {
            if (deviceLocked()) { emit("locked", ""); return false }
            if (action.isNotEmpty()) {
                try {
                    startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return true
                } catch (e: Exception) { }
            }
            var p = pkg
            if (p.isEmpty() || packageManager.getLaunchIntentForPackage(p) == null) {
                p = findByLabel(label) ?: return false
            }
            return launchPkg(p)
        }
        @JavascriptInterface fun openPkg(pkg: String): Boolean {
            if (deviceLocked()) { emit("locked", ""); return false }
            return launchPkg(pkg)
        }
        @JavascriptInterface fun openUrl(url: String) {
            if (deviceLocked()) { emit("locked", ""); return }
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
        }
        @JavascriptInterface fun hasMic(): Boolean =
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        @JavascriptInterface fun openAppSettings() {
            if (deviceLocked()) { emit("locked", ""); return }
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { }
        }
        @JavascriptInterface fun cancelListening() { ui.post { recognizer?.cancel() } }
        @JavascriptInterface fun getIcon(pkg: String): String {
            if (deviceLocked()) return ""
            return try {
                val d = packageManager.getApplicationIcon(pkg)
                val bmp = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
                d.setBounds(0, 0, 72, 72)
                d.draw(Canvas(bmp))
                val os = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.PNG, 100, os)
                Base64.encodeToString(os.toByteArray(), Base64.NO_WRAP)
            } catch (e: Exception) { "" }
        }
        // ---------------- Contacts / Call / SMS / WhatsApp / WiFi / Bluetooth ----------------
        @JavascriptInterface fun getContacts() {
            ui.post {
                withPerm(Manifest.permission.READ_CONTACTS) {
                    val arr = JSONArray()
                    try {
                        val P = ContactsContract.CommonDataKinds.Phone
                        contentResolver.query(P.CONTENT_URI, arrayOf(P.DISPLAY_NAME, P.NUMBER), null, null,
                            P.DISPLAY_NAME + " COLLATE NOCASE ASC")?.use { c ->
                            while (c.moveToNext() && arr.length() < 3000) {
                                arr.put(JSONObject().put("n", c.getString(0) ?: "").put("p", c.getString(1) ?: ""))
                            }
                        }
                    } catch (e: Exception) { }
                    emit("contacts", arr.toString())
                }
            }
        }

        @JavascriptInterface fun callNumber(num: String) {
            ui.post {
                withPerm(Manifest.permission.CALL_PHONE) {
                    try {
                        startActivity(newTask(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", num, null))))
                        result("call", "ok")
                    } catch (e: Exception) { result("call", "fail") }
                }
            }
        }

        @Suppress("DEPRECATION")
        @JavascriptInterface fun sendSms(num: String, text: String) {
            ui.post {
                withPerm(Manifest.permission.SEND_SMS) {
                    try {
                        val sm = if (Build.VERSION.SDK_INT >= 31) getSystemService(SmsManager::class.java) else SmsManager.getDefault()
                        sm.sendMultipartTextMessage(num, null, sm.divideMessage(text), null, null)
                        result("sms", "ok")
                    } catch (e: Exception) { result("sms", "fail") }
                }
            }
        }

        @JavascriptInterface fun whatsapp(num: String, text: String, autoSend: Boolean) {
            ui.post {
                if (deviceLocked()) { emit("locked", ""); return@post }
                val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { packageManager.getLaunchIntentForPackage(it) != null }
                if (pkg == null) { result("wa", "notinstalled"); return@post }
                val armed = autoSend && a11yEnabled()
                if (armed) JarvisAccessibilityService.arm()
                try {
                    val uri = Uri.parse("https://wa.me/" + num + "?text=" + Uri.encode(text))
                    startActivity(newTask(Intent(Intent.ACTION_VIEW, uri).setPackage(pkg)))
                    result("wa", if (armed) "auto" else "manual")
                } catch (e: Exception) { result("wa", "fail") }
            }
        }

        @JavascriptInterface fun hasAccessibility(): Boolean = a11yEnabled()
        @JavascriptInterface fun openAccessibilitySettings() {
            if (deviceLocked()) { emit("locked", ""); return }
            try { startActivity(newTask(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))) } catch (e: Exception) { }
        }

        @Suppress("DEPRECATION")
        @JavascriptInterface fun wifi(on: Boolean) {
            ui.post {
                if (deviceLocked()) { emit("locked", ""); return@post }
                try {
                    if (Build.VERSION.SDK_INT < 29) {
                        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                        wm.isWifiEnabled = on
                        result("wifi", "done", if (on) "on" else "off")
                    } else {
                        // Android 10+ blocks apps from toggling WiFi; open the system WiFi panel instead
                        startActivity(newTask(Intent(Settings.Panel.ACTION_WIFI)))
                        result("wifi", "panel")
                    }
                } catch (e: Exception) { result("wifi", "fail") }
            }
        }

        @Suppress("DEPRECATION", "MissingPermission")
        @JavascriptInterface fun bluetooth(on: Boolean) {
            ui.post {
                if (deviceLocked()) { emit("locked", ""); return@post }
                fun doIt() {
                    try {
                        val state = if (on) "on" else "off"
                        val ad = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
                        if (ad == null) result("bt", "none")
                        else if (ad.isEnabled == on) result("bt", "already", state)
                        else if (Build.VERSION.SDK_INT < 33) {
                            if (on) ad.enable() else ad.disable()
                            result("bt", "done", state)
                        } else if (on) {
                            startActivity(newTask(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)))
                            result("bt", "prompt")
                        } else {
                            // Android 13+ does not allow apps to switch Bluetooth off
                            startActivity(newTask(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)))
                            result("bt", "settings")
                        }
                    } catch (e: Exception) { result("bt", "fail") }
                }
                if (Build.VERSION.SDK_INT >= 31) withPerm(Manifest.permission.BLUETOOTH_CONNECT) { doIt() } else doIt()
            }
        }

        // ---------------- Per-permission toggles (Settings screen) ----------------
        @JavascriptInterface fun askPerm(key: String) {
            ui.post {
                val p = permOf(key)
                if (p == null) { emit("permResult", JSONObject().put("key", key).put("granted", true).put("blocked", false).toString()); return@post }
                if (checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) {
                    emit("permResult", JSONObject().put("key", key).put("granted", true).put("blocked", false).toString())
                } else requestPermissions(arrayOf(p), 10)
            }
        }

        // ---------------- One-tap setup ----------------
        @JavascriptInterface fun setupAll() {
            ui.post {
                val all = mutableListOf(
                    Manifest.permission.RECORD_AUDIO, Manifest.permission.CALL_PHONE,
                    Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS)
                if (Build.VERSION.SDK_INT >= 33) all.add(Manifest.permission.POST_NOTIFICATIONS)
                if (Build.VERSION.SDK_INT >= 31) all.add(Manifest.permission.BLUETOOTH_CONNECT)
                val miss = all.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                if (miss.isEmpty()) emit("setup", "done:") else requestPermissions(miss.toTypedArray(), 9)
            }
        }
        @JavascriptInterface fun requestBattery() {
            ui.post {
                if (deviceLocked()) { emit("locked", ""); return@post }
                try {
                    startActivity(newTask(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + packageName))))
                } catch (e: Exception) {
                    try { startActivity(newTask(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) } catch (e2: Exception) { }
                }
            }
        }
        @JavascriptInterface fun permStatus(): String {
            fun g(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            return JSONObject()
                .put("mic", g(Manifest.permission.RECORD_AUDIO))
                .put("call", g(Manifest.permission.CALL_PHONE))
                .put("sms", g(Manifest.permission.SEND_SMS))
                .put("contacts", g(Manifest.permission.READ_CONTACTS))
                .put("notifications", Build.VERSION.SDK_INT < 33 || g(Manifest.permission.POST_NOTIFICATIONS))
                .put("bluetooth", Build.VERSION.SDK_INT < 31 || g(Manifest.permission.BLUETOOTH_CONNECT))
                .put("overlay", Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this@MainActivity))
                .put("battery", pm.isIgnoringBatteryOptimizations(packageName))
                .put("accessibility", a11yEnabled())
                .toString()
        }

        // ---------------- "Hey Jarvis" wake word (background service) ----------------
        @JavascriptInterface fun setWake(on: Boolean, lang: String) {
            ui.post {
                val sp = getSharedPreferences("jarvis", MODE_PRIVATE)
                if (!on) {
                    sp.edit().putBoolean("wake", false).apply()
                    stopService(Intent(this@MainActivity, WakeService::class.java))
                    emit("wakeState", "off")
                    return@post
                }
                withPerm(Manifest.permission.RECORD_AUDIO) {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 8)
                    }
                    sp.edit().putBoolean("wake", true).putString("lang", lang).apply()
                    try {
                        val i = Intent(this@MainActivity, WakeService::class.java).putExtra("lang", lang)
                        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                        emit("wakeState", if (Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(this@MainActivity)) "on" else "on-nooverlay")
                    } catch (e: Exception) {
                        sp.edit().putBoolean("wake", false).apply()
                        emit("wakeState", "fail")
                    }
                }
            }
        }
        @JavascriptInterface fun wakeWanted(): Boolean = getSharedPreferences("jarvis", MODE_PRIVATE).getBoolean("wake", false)
        @JavascriptInterface fun isWake(): Boolean = WakeService.instance != null
        @JavascriptInterface fun hasOverlay(): Boolean = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this@MainActivity)
        @JavascriptInterface fun openOverlaySettings() {
            if (deviceLocked()) { emit("locked", ""); return }
            try { startActivity(newTask(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))) } catch (e: Exception) { }
        }
        @JavascriptInterface fun openBatterySettings() {
            if (deviceLocked()) { emit("locked", ""); return }
            try { startActivity(newTask(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) } catch (e: Exception) { }
        }

        @JavascriptInterface fun isLocked(): Boolean = deviceLocked()
        @JavascriptInterface fun getApps(): String {
            if (deviceLocked()) return "[]"
            val arr = JSONArray()
            launchables()
                .map { Pair(it.loadLabel(packageManager).toString(), it.activityInfo.packageName) }
                .distinctBy { it.second }
                .sortedBy { it.first.lowercase() }
                .forEach { arr.put(JSONObject().put("l", it.first).put("p", it.second)) }
            return arr.toString()
        }
    }
}
