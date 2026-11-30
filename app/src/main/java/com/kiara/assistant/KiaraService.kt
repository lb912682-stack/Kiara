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
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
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
 * Kiara ka dil: hamesha sunti hai, naam bolne par jagti hai, AI se kaam karti hai.
 * Jawab streaming se aata hai aur pehla vaakya milte hi bolna shuru; bolte waqt "rukо" kehkar rok sakte ho.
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
    private var sessionDuringSpeech = false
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

    // bolne ki line (streaming)
    private var pending = 0
    private var streamOpen = false
    private val streamBuf = StringBuilder()
    private var spokeStream = false
    private var gen = 0
    private var seq = 0

    private val am by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val heavyRe = Regex(
        "alarm|timer|call|message|sms|whatsapp|kholo|khol|open|screen|tap|type|wifi|bluetooth|torch|volume|music|play|search|weather|mausam|" +
        "yaad|remember|remind|note|file|copy|setting|brightness|silent|vibrate|photo|camera|अलार्म|टाइमर|कॉल|मैसेज|खोल|स्क्रीन|मौसम|याद|नोट|" +
        "सेटिंग|चला|रिमाइंडर|ब्राइटनेस|कैमरा|और|फिर|\\band\\b|\\bthen\\b|\\baur\\b|\\bphir\\b"
    )
    private val acks = arrayOf("जी, देखती हूँ।", "ठीक है।", "एक सेकंड।", "जी।", "अभी करती हूँ।")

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
        applyFlags()
        Core.setStatus("सुन रही हूँ... \"${assistantName()}\" बोलकर बुलाइए")
        startListening()
    }

    override fun onDestroy() {
        instance = null
        mute(AudioManager.STREAM_SYSTEM, false)
        mute(AudioManager.STREAM_NOTIFICATION, false)
        overlay?.remove()
        sm?.unregisterListener(shakeL)
        try { unregisterReceiver(phoneRx) } catch (e: Exception) {}
        recognizer?.destroy()
        if (::tts.isInitialized) tts.shutdown()
        Core.setOrb("idle")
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
        return if (l.contains("kiara")) (l + Core.DEFAULT_WAKE.split(",")).distinct() else l
    }

    private fun assistantName(): String = (wakeWords().firstOrNull() ?: "kiara").replaceFirstChar { it.uppercase() }

    // ---------- ting-tong awaaz ----------
    private fun mute(stream: Int, m: Boolean) {
        try { am.adjustStreamVolume(stream, if (m) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, 0) } catch (e: Exception) {}
    }

    /** Settings ke hisaab se sunne ki ting-tong awaaz band/chalu. */
    fun applyFlags() {
        val lv = pr.get("beep", "1")
        mute(AudioManager.STREAM_SYSTEM, lv != "0")
        mute(AudioManager.STREAM_NOTIFICATION, lv == "2")
    }

    // ---------- public API (Activity se) ----------
    fun submit(t: String) { ui.post { awakeUntil = System.currentTimeMillis() + 12000; handle(t) } }
    fun listenNow() { ui.post { onBubbleTap() } }

    private fun onBubbleTap() {
        if (speaking) interrupt()
        awakeUntil = System.currentTimeMillis() + 10000
        Core.setStatus("बोलिए... 🎧")
        mood("listening", "🎤")
        if (!listening) startListening()
    }

    private fun mood(state: String, emoji: String) { overlay?.state(emoji); Core.setOrb(state) }

    // ---------- bolna (TTS) ----------
    private fun initTts() {
        tts = TextToSpeech(this) { st ->
            if (st != TextToSpeech.SUCCESS) { Core.setStatus("TTS शुरू नहीं हुआ"); return@TextToSpeech }
            ttsReady = true
            applyVoice()
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { ui.post { chunkDone(id) } }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { ui.post { chunkDone(id) } }
            })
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

    private fun newTurn() {
        gen++
        if (ttsReady) tts.stop()
        pending = 0; streamOpen = false; streamBuf.setLength(0); spokeStream = false
    }

    /** Bolte-bolte rok do (tum bol pade ho, ya orb dabaya). */
    private fun interrupt() {
        newTurn()
        speaking = false
        mood("idle", "🌸")
    }

    private fun speakChunk(s: String) {
        val t = s.trim()
        if (t.isEmpty() || !ttsReady) return
        if (!speaking) {
            speaking = true
            if (!pr.flag("barge")) stopListening()
            mood("speaking", "💬")
            Core.setStatus("बोल रही हूँ...")
        }
        pending++
        tts.speak(t, TextToSpeech.QUEUE_ADD, null, "g${gen}_${seq++}")
    }

    private fun chunkDone(id: String?) {
        if (id == null || !id.startsWith("g${gen}_")) return          // purani awaaz ka signal
        if (pending > 0) pending--
        if (pending == 0 && !streamOpen) afterSpeak()
    }

    private fun afterSpeak() {
        speaking = false
        mood("idle", "🌸")
        awakeUntil = System.currentTimeMillis() + 10000      // conversation mode
        Core.setStatus("सुन रही हूँ... \"${assistantName()}\" बोलकर बुलाइए")
        ui.postDelayed({ startListening() }, 250)
    }

    /** Poora jawab ek saath bolna (chhote local jawab). */
    fun say(t: String) {
        Core.add(t, false)
        streamOpen = false
        if (!ttsReady) { afterSpeak(); return }
        speakChunk(t)
    }

    // ---------- streaming: tukde aate hi bolna ----------
    private fun feed(chunk: String) { streamBuf.append(chunk); drain(false) }

    private fun drain(last: Boolean) {
        while (true) {
            val s = streamBuf.toString()
            var cut = -1
            for (i in s.indices) {
                val ch = s[i]
                if (ch == '।' || ch == '?' || ch == '!' || ch == '\n') { cut = i; break }
                if (ch == '.' && i + 1 < s.length && s[i + 1].isWhitespace()) { cut = i; break }
            }
            if (cut < 0 && s.length > 140) { val sp = s.lastIndexOf(' ', 120); if (sp > 40) cut = sp }
            if (cut < 0) break
            val sentence = s.substring(0, cut + 1).trim()
            streamBuf.delete(0, cut + 1)
            if (sentence.any { it.isLetterOrDigit() }) { spokeStream = true; speakChunk(sentence) }
        }
        if (last) {
            val rest = streamBuf.toString().trim()
            streamBuf.setLength(0)
            if (rest.any { it.isLetterOrDigit() }) { spokeStream = true; speakChunk(rest) }
        }
    }

    private fun finishStream(full: String) {
        drain(true)
        streamOpen = false
        val text = full.ifBlank { "हो गया।" }
        Core.add(text, false)
        if (!spokeStream) speakChunk(text)
        if (pending == 0) afterSpeak()
    }

    // ---------- sunna (hamesha) ----------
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
            if (t.isNotEmpty()) onHeard(t, sessionDuringSpeech || speaking)
            restart(150)
        }
        override fun onError(e: Int) {
            listening = false
            if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { Core.setStatus("माइक की permission दीजिए"); return }
            if (e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) recognizer?.cancel()
            restart(if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) 150 else 1200)
        }
    }

    private fun restart(ms: Long) { if (!speaking || pr.flag("barge")) ui.postDelayed({ startListening() }, ms) }

    private fun startListening() {
        if (listening) return
        if (speaking && !pr.flag("barge")) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { Core.setStatus("इस फोन में Google speech service नहीं है"); return }
        if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { it.setRecognitionListener(rl) }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, pr.get("stt", "hi-IN"))
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)       // bolna rukte hi jaldi samjho
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
        }
        sessionDuringSpeech = speaking
        listening = true
        recognizer?.startListening(i)
    }

    private fun stopListening() { recognizer?.cancel(); listening = false }

    private fun stripWake(text: String, hit: String) =
        text.replace(Regex(Regex.escape(hit), RegexOption.IGNORE_CASE), "").trim(' ', ',', '.', '।', '!', '?')

    private fun onHeard(text: String, echoRisk: Boolean) {
        val low = text.lowercase(Locale.getDefault())
        val hit = wakeWords().firstOrNull { low.contains(it) }

        // Kiara bol rahi thi: apni hi awaaz ko command na samjho. Sirf "rukо" ya naam sunkar roko.
        if (echoRisk) {
            if (!pr.flag("barge")) return
            val short = low.trim().split(Regex("\\s+")).size <= 4
            val stopW = short && Regex("रुको|ruko|stop|चुप|chup|बस|\\bbas\\b").containsMatchIn(low)
            if (hit == null && !stopW) return
            if (speaking) interrupt()
            awakeUntil = System.currentTimeMillis() + 10000
            val rest = if (hit != null) stripWake(text, hit) else ""
            if (rest.isNotBlank() && !stopW) handle(rest) else Core.setStatus("बोलिए... 🎧")
            return
        }

        if (ringing) {
            if (Regex("उठा|utha|pick|receive|हाँ|हां|haan|ले लो|le lo").containsMatchIn(low)) {
                newTurn(); say(if (tools.answer() == "answered") "कॉल उठा लिया।" else "कॉल नहीं उठा पाई।"); return
            }
            if (Regex("काट|kaat|kato|reject|decline|cut|नहीं|nahi").containsMatchIn(low)) {
                newTurn(); say(if (tools.end() == "ended") "कॉल काट दिया।" else "कॉल नहीं कट पाया।"); return
            }
        }
        val now = System.currentTimeMillis()
        if (hit == null && now > awakeUntil) return          // naam nahi bola, ignore
        val cmd = if (hit != null) stripWake(text, hit) else text.trim(' ', ',', '.', '।', '!', '?')
        if (cmd.isBlank()) { awakeUntil = now + 10000; newTurn(); say("जी, बोलिए।"); return }
        awakeUntil = now + 12000
        handle(cmd)
    }

    // ---------- dimaag ----------
    private fun handle(raw: String) {
        newTurn()
        Core.add(raw, true)
        val low = raw.lowercase()
        val toks = low.split(Regex("\\s+"))
        if (toks.size <= 3 && toks.any { it in setOf("stop", "ruko", "रुको", "chup", "चुप") }) {
            awakeUntil = 0; say("ठीक है।"); return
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
        val my = gen
        streamOpen = true; streamBuf.setLength(0); spokeStream = false
        history.put(JSONObject().put("role", "user").put("content", q))
        while (history.length() > 12) history.remove(0)
        while (history.length() > 0 && history.getJSONObject(0).getString("role") != "user") history.remove(0)
        val snap = JSONArray(history.toString())
        val mem = tools.memoryText()
        val name = assistantName()
        val light = !heavyRe.containsMatchIn(q.lowercase())
        if (pr.flag("ack") && q.length > 15) speakChunk(acks[(System.currentTimeMillis() % acks.size).toInt()])   // turant jawab, intezaar na lage
        Thread {
            val r = Ai.agent(pr, name, snap, mem, tools.schema, light, { chunk -> ui.post { if (my == gen) feed(chunk) } }) { n, i -> tools.run(n, i) }
            ui.post {
                if (my != gen) return@post             // beech mein rok diya gaya tha
                r.onSuccess { t ->
                    history.put(JSONObject().put("role", "assistant").put("content", t))
                    finishStream(t)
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
                    // call ki ghanti band na ho: ting-tong mute hataao
                    mute(AudioManager.STREAM_SYSTEM, false); mute(AudioManager.STREAM_NOTIFICATION, false)
                    @Suppress("DEPRECATION")
                    val n = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
                    if (n != null && !announced) { announced = true; announce(n) }
                    else if (!announced) ui.postDelayed({ if (ringing && !announced) { announced = true; announce(null) } }, 1500)
                }
                else -> { if (ringing) applyFlags(); ringing = false; announced = false }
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
        newTurn()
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
