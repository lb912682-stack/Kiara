package com.kiara.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Bundle
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.sqrt

/**
 * Kiara ka dil: foreground service jo hamesha sunti hai, naam bolne par jagti hai,
 * AI agent se kaam karti hai, call aane par naam bolti hai, aur shake par jag jaati hai.
 */
class KiaraService : Service() {

    companion object { @Volatile var instance: KiaraService? = null }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private lateinit var pr: Prefs
    private lateinit var tts: TextToSpeech
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var speaking = false
    private var awakeUntil = 0L
    private var ringing = false
    private var announced = false
    private lateinit var commands: Commands
    private lateinit var tools: Tools
    private val history = JSONArray()
    private var overlay: Overlay? = null
    private var sm: SensorManager? = null
    private var lastShake = 0L
    private var shakes = 0

    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int = START_STICKY

    // ---------- lifecycle ----------
    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = getSharedPreferences("kiara", MODE_PRIVATE)
        pr = Prefs(this)
        Core.attach(this)
        commands = Commands(this)
        tools = Tools(this, commands, ui)
        startAsForeground()
        initTts()
        registerPhone()
        registerShake()
        if (Settings.canDrawOverlays(this)) overlay = Overlay(this) { onBubbleTap() }
        Core.setStatus("सुन रही हूँ... \"${assistantName()}\" बोलकर बुलाइए")
        startListening()
    }

    override fun onDestroy() {
        instance = null
        overlay?.remove()
        sm?.unregisterListener(shakeL)
        try { unregisterReceiver(phoneRx) } catch (e: Exception) {}
        recognizer?.destroy()
        if (::tts.isInitialized) tts.shutdown()
        Core.setStatus("बंद है")
        super.onDestroy()
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("kiara", "Kiara", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "kiara")
            .setContentTitle("कियारा चालू है")
            .setContentText("\"${assistantName()}\" बोलकर बुलाइए")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pi).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(1, n)
    }

    private fun wakeWords(): List<String> {
        val l = (prefs.getString("wake", Core.DEFAULT_WAKE) ?: Core.DEFAULT_WAKE)
            .lowercase().split(",").map { it.trim() }.filter { it.isNotEmpty() }
        // Hindi recognizer Devanagari deta hai, isliye kiara ke saath uske hindi roop bhi jodo
        return if (l.contains("kiara")) (l + Core.DEFAULT_WAKE.split(",")).distinct() else l
    }

    private fun assistantName(): String =
        (wakeWords().firstOrNull() ?: "kiara").replaceFirstChar { it.uppercase() }

    // ---------- public API (Activity se) ----------
    fun submit(t: String) { ui.post { awakeUntil = System.currentTimeMillis() + 12000; handle(t) } }
    fun listenNow() { ui.post { onBubbleTap() } }

    private fun onBubbleTap() {
        if (speaking) { tts.stop(); speaking = false }
        awakeUntil = System.currentTimeMillis() + 10000
        Core.setStatus("बोलिए... 🎧")
        mood("listening", "🎤")
        if (!listening) startListening()
    }

    // ---------- voice out ----------
    private fun initTts() {
        tts = TextToSpeech(this) { st ->
            if (st != TextToSpeech.SUCCESS) { Core.setStatus("TTS शुरू नहीं हुआ"); return@TextToSpeech }
            ttsReady = true
            applyVoice()
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { ui.post { afterSpeak() } }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { ui.post { afterSpeak() } }
            })
            ttsReady = true
            say("नमस्ते! मैं ${assistantName()} हूँ। मेरा नाम बोलकर कुछ भी कहिए।")
        }
    }

    /** Settings se chuni hui awaaz, pitch aur speed lagao. */
    fun applyVoice() {
        if (!ttsReady) return
        val want = pr.get("voice")
        val all = tts.voices?.toList() ?: emptyList()
        var v = if (want.isNotBlank()) all.firstOrNull { it.name == want } else null
        if (v == null) {
            val hi = all.filter { it.locale.language == "hi" }
            val offline = hi.filter { !it.isNetworkConnectionRequired }.ifEmpty { hi }
            v = offline.firstOrNull { it.name.contains("hia") || it.name.contains("hic") || it.name.contains("female", true) } ?: offline.firstOrNull()
        }
        tts.language = Locale("hi", "IN")
        if (v != null) tts.voice = v
        tts.setPitch(pr.getF("pitch", 1.3f))
        tts.setSpeechRate(pr.getF("rate", 0.93f))
    }

    private fun mood(state: String, emoji: String) { overlay?.state(emoji); Core.setOrb(state) }

    fun say(t: String) {
        Core.add(t, false)
        mood("speaking", "💬")
        if (!ttsReady) { afterSpeak(); return }
        speaking = true
        stopListening()
        Core.setStatus("बोल रही हूँ...")
        tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, "k")
    }

    private fun afterSpeak() {
        speaking = false
        mood("idle", "🌸")
        awakeUntil = System.currentTimeMillis() + 10000      // conversation mode: follow-up bina naam ke
        Core.setStatus("सुन रही हूँ... \"${assistantName()}\" बोलकर बुलाइए")
        ui.postDelayed({ startListening() }, 400)
    }

    // ---------- voice in (hamesha sunna) ----------
    private val rl = object : RecognitionListener {
        override fun onReadyForSpeech(p: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rms: Float) {}
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(t: Int, p: Bundle?) {}
        override fun onPartialResults(p: Bundle?) {}
        override fun onResults(r: Bundle?) {
            listening = false
            val t = r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
            if (t.isNotEmpty()) onHeard(t)
            restart(300)
        }
        override fun onError(e: Int) {
            listening = false
            if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { Core.setStatus("माइक की permission दीजिए"); return }
            if (e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) recognizer?.cancel()
            restart(if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) 300 else 1500)
        }
    }

    private fun restart(ms: Long) { if (!speaking) ui.postDelayed({ startListening() }, ms) }

    private fun startListening() {
        if (listening || speaking) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { Core.setStatus("इस फोन में Google speech service नहीं है"); return }
        if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { it.setRecognitionListener(rl) }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, pr.get("stt", "hi-IN"))
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        listening = true
        recognizer?.startListening(i)
    }

    private fun stopListening() { recognizer?.cancel(); listening = false }

    private fun onHeard(text: String) {
        val low = text.lowercase(Locale.getDefault())
        if (ringing) {
            if (Regex("उठा|utha|pick|receive|हाँ|हां|haan|ले लो|le lo").containsMatchIn(low)) {
                say(if (tools.answer() == "answered") "कॉल उठा लिया।" else "कॉल नहीं उठा पाई।"); return
            }
            if (Regex("काट|kaat|kato|reject|decline|cut|नहीं|nahi").containsMatchIn(low)) {
                say(if (tools.end() == "ended") "कॉल काट दिया।" else "कॉल नहीं कट पाया।"); return
            }
        }
        val hit = wakeWords().firstOrNull { low.contains(it) }
        val now = System.currentTimeMillis()
        if (hit == null && now > awakeUntil) return          // naam nahi bola, ignore
        var cmd = if (hit != null) text.replace(Regex(Regex.escape(hit), RegexOption.IGNORE_CASE), "") else text
        cmd = cmd.trim(' ', ',', '.', '।', '!', '?')
        if (cmd.isBlank()) { awakeUntil = now + 10000; say("जी, बोलिए।"); return }
        awakeUntil = now + 12000
        handle(cmd)
    }

    // ---------- brain ----------
    private fun handle(raw: String) {
        Core.add(raw, true)
        val low = raw.lowercase()
        val toks = low.split(Regex("\\s+"))
        if (toks.size <= 3 && toks.any { it in setOf("stop", "ruko", "रुको", "chup", "चुप") }) {
            tts.stop(); speaking = false; awakeUntil = 0; say("ठीक है।"); return
        }
        val key = pr.provider()
        val compound = Regex("(\\band\\b|\\bthen\\b|\\baur\\b|\\bphir\\b|और|फिर|,)").containsMatchIn(low)
        if (key.isNotBlank() && compound) { askAi(raw); return }
        val reply = try { commands.handle(raw) } catch (e: Exception) { "माफ़ कीजिए, ये काम नहीं हो पाया।" }
        if (reply != null) say(reply) else askAi(raw)
    }

    private fun askAi(q: String) {
        val key = pr.provider()
        if (key.isBlank()) { say("इस काम के लिए AI चाहिए। ऐप में Settings, फिर Connections में Gemini या Groq की free key डालिए।"); return }
        Core.setStatus("सोच रही हूँ... 💭"); mood("thinking", "💭")
        history.put(JSONObject().put("role", "user").put("content", q))
        while (history.length() > 10) history.remove(0)
        while (history.length() > 0 && history.getJSONObject(0).getString("role") != "user") history.remove(0)
        val snap = JSONArray(history.toString())
        val mem = tools.memoryText()
        val name = assistantName()
        Thread {
            val r = Ai.agent(pr, name, snap, mem, tools.schema) { n, i -> tools.run(n, i) }
            ui.post {
                r.onSuccess { t ->
                    history.put(JSONObject().put("role", "assistant").put("content", t))
                    say(t.ifBlank { "हो गया।" })
                }.onFailure {
                    history.remove(history.length() - 1)
                    val why = it.message ?: "error"
                    Core.add("⚠ " + why, false)
                    say("AI से जवाब नहीं मिला। " + Ai.explain(why))
                }
            }
        }.start()
    }

    // ---------- incoming call: naam bolna ----------
    private val phoneRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getStringExtra(TelephonyManager.EXTRA_STATE)) {
                TelephonyManager.EXTRA_STATE_RINGING -> {
                    ringing = true
                    @Suppress("DEPRECATION")
                    val n = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
                    if (n != null && !announced) { announced = true; announce(n) }
                    else if (!announced) ui.postDelayed({ if (ringing && !announced) { announced = true; announce(null) } }, 1500)
                }
                else -> { ringing = false; announced = false }
            }
        }
    }

    private fun registerPhone() {
        val f = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(phoneRx, f, Context.RECEIVER_EXPORTED) else registerReceiver(phoneRx, f)
    }

    private fun lookupName(num: String): String? {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val u = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(num))
        contentResolver.query(u, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) return it.getString(0)
        }
        return null
    }

    private fun announce(num: String?) {
        val who = if (num == null) "किसी का" else (lookupName(num) ?: num.filter { it.isDigit() }.toCharArray().joinToString(" ")) + " का"
        say("$who कॉल आ रहा है। उठाऊँ या काटूँ?")
    }

    // ---------- shake gesture ----------
    private val shakeL = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
            if (g > 22) {
                val now = System.currentTimeMillis()
                shakes = if (now - lastShake in 150L..900L) shakes + 1 else if (now - lastShake > 900L) 1 else shakes
                lastShake = now
                if (shakes >= 3) { shakes = 0; onBubbleTap() }
            }
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    private fun registerShake() {
        sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm?.registerListener(shakeL, it, SensorManager.SENSOR_DELAY_UI) }
    }
}
