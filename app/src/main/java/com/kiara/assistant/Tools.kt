package com.kiara.assistant

import android.Manifest
import android.app.Activity
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.content.ClipData
import android.content.ClipboardManager
import android.provider.AlarmClock
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** AI agent ke tools: AI khud decide karta hai kaun sa tool kab chalana hai. */
class Tools(private val a: Context, private val c: Commands, private val ui: Handler) {

    private val prefs = a.getSharedPreferences("kiara", Context.MODE_PRIVATE)
    private val am = a.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun str(d: String) = JSONObject().put("type", "string").put("description", d)
    private fun num(d: String) = JSONObject().put("type", "integer").put("description", d)
    private fun bool(d: String) = JSONObject().put("type", "boolean").put("description", d)
    private fun tool(n: String, d: String, p: JSONObject = JSONObject(), r: List<String> = emptyList()) =
        JSONObject().put("name", n).put("description", d)
            .put("input_schema", JSONObject().put("type", "object").put("properties", p).put("required", JSONArray(r)))

    val schema: JSONArray = JSONArray().apply {
        put(tool("set_alarm", "Alarm lagao (24 ghante format).", JSONObject().put("hour", num("0-23")).put("minute", num("0-59")).put("message", str("yaad dilane wali baat (optional)")), listOf("hour", "minute")))
        put(tool("set_timer", "Timer lagao.", JSONObject().put("seconds", num("kitne second")).put("message", str("yaad dilane wali baat (optional)")), listOf("seconds")))
        put(tool("torch", "Flashlight on/off.", JSONObject().put("on", bool("true=chalu")), listOf("on")))
        put(tool("volume", "Volume badlo.", JSONObject().put("action", str("up, down, max ya mute")), listOf("action")))
        put(tool("open_app", "Phone ka installed app kholo. Naam English mein (whatsapp, youtube, chrome, settings, camera, gmail...).", JSONObject().put("name", str("app ka naam")), listOf("name")))
        put(tool("open_url", "Koi bhi link kholo. YouTube search: https://www.youtube.com/results?search_query=...  Maps: geo:0,0?q=...  Website bhi.", JSONObject().put("url", str("url")), listOf("url")))
        put(tool("web_search", "Google par search karo.", JSONObject().put("query", str("kya search karna hai")), listOf("query")))
        put(tool("call", "Call lagao. target = naam (contacts se) ya number.", JSONObject().put("target", str("naam ya number")), listOf("target")))
        put(tool("send_sms", "SMS bhejo. SIRF user ke 'haan' ke baad use karo.", JSONObject().put("target", str("naam ya number")).put("message", str("text")), listOf("target", "message")))
        put(tool("whatsapp", "WhatsApp chat message ke saath kholo (user ko send dabana hoga, ya screen tools se tap karo).", JSONObject().put("target", str("naam ya number")).put("message", str("text")), listOf("target", "message")))
        put(tool("media", "Music control.", JSONObject().put("action", str("play, pause, next ya previous")), listOf("action")))
        put(tool("answer_call", "Aata hua call uthao."))
        put(tool("end_call", "Chal rahe call ko kaato ya aate call ko reject karo."))
        put(tool("device_status", "Abhi ka time, date aur battery batata hai."))
        put(tool("read_screen", "Abhi screen par jo likha hai wo padho (Accessibility service ON honi chahiye)."))
        put(tool("tap", "Screen par is text wale button/item par tap karo.", JSONObject().put("text", str("button par likha text")), listOf("text")))
        put(tool("type_text", "Khule hue text box mein text likho.", JSONObject().put("text", str("text")), listOf("text")))
        put(tool("scroll", "Screen scroll karo.", JSONObject().put("direction", str("down ya up")), listOf("direction")))
        put(tool("press", "Phone ka button dabao.", JSONObject().put("key", str("back, home, recents ya notifications")), listOf("key")))
        put(tool("remember", "User ki koi zaroori baat hamesha ke liye yaad rakho (naam, pasand, rishte, routine).", JSONObject().put("note", str("yaad rakhne wali baat")), listOf("note")))
        put(tool("forget_memory", "Saari yaadein mita do (sirf user ke kehne par)."))
        put(tool("open_settings", "Phone ki settings ka page kholo (wifi, bluetooth, display, sound, battery, location, apps ya general).", JSONObject().put("page", str("wifi, bluetooth, display, sound, battery, location, apps")), listOf("page")))
        put(tool("copy_text", "Text ko clipboard par copy karo.", JSONObject().put("text", str("text")), listOf("text")))
        put(tool("list_files", "Kiara folder mein save ki hui files (notes, code) ki list."))
        put(tool("read_file", "Kiara folder ki ek file padho.", JSONObject().put("name", str("file ka naam")), listOf("name")))
        for (k in 0 until Web.schema.length()) put(Web.schema.getJSONObject(k))
        put(tool("delegate", "Kai sub-agents ek saath bhejo, har ek web par alag research karega (max 4). Bade ya kai-hisson wale sawal ke liye.",
            JSONObject().put("tasks", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", "har sub-agent ka alag kaam")), listOf("tasks")))
        put(tool("look_at_screen", "Screen ka screenshot lekar dekho ki usme kya hai aur sawal ka jawab do (Accessibility ON honi chahiye).", JSONObject().put("question", str("screen ke baare mein sawal")), listOf("question")))
        put(tool("write_file", "Phone mein ek text/code file save karo (Kiara folder mein).", JSONObject().put("name", str("file ka naam, jaise app.py")).put("content", str("file ka poora text")), listOf("name", "content")))
    }

    fun memoryText(): String {
        val m = memory()
        if (m.length() == 0) return ""
        val sb = StringBuilder("\n\nUser ke baare mein yaad rakhi baatein:\n")
        for (i in 0 until m.length()) sb.append("- ").append(m.getString(i)).append('\n')
        return sb.toString()
    }

    private fun memory(): JSONArray = try { JSONArray(prefs.getString("mem", "[]")) } catch (e: Exception) { JSONArray() }

    /** Worker thread se call hota hai; kaam main thread par chalta hai. */
    fun run(name: String, input: JSONObject): String {
        when (name) {
            "delegate" -> return delegate(input)
            "weather", "wiki" -> return Web.run(name, input)
            "look_at_screen" -> return look(input)
            "write_file" -> return writeFile(input)
        }
        val latch = CountDownLatch(1)
        var out = ""
        ui.post { out = try { execute(name, input) } catch (e: Exception) { "error: ${e.message}" }; latch.countDown() }
        latch.await(15, TimeUnit.SECONDS)
        if (name in setOf("open_app", "open_url", "call", "whatsapp", "web_search")) Thread.sleep(1500)
        else if (name in setOf("tap", "press", "scroll")) Thread.sleep(700)
        return out
    }

    private fun granted(p: String) = a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun resolve(t: String): String? {
        val d = t.replace(Regex("[^0-9+]"), "")
        return if (d.length >= 7) d else c.findNumber(t)
    }
    private fun ok(b: Boolean) = if (b) "ok" else "failed"
    private fun screen(f: (KiaraAccess) -> String): String =
        KiaraAccess.instance?.let(f) ?: "Accessibility service ON nahi hai. User ko upar wala Screen button dabakar Kiara ko ON karna hoga."

    private fun execute(n: String, i: JSONObject): String = when (n) {
        "set_alarm" -> ok(c.go(Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, i.getInt("hour")).putExtra(AlarmClock.EXTRA_MINUTES, i.optInt("minute", 0))
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true).putExtra(AlarmClock.EXTRA_MESSAGE, i.optString("message", "Kiara"))))
        "set_timer" -> ok(c.go(Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, i.getInt("seconds")).putExtra(AlarmClock.EXTRA_SKIP_UI, true).putExtra(AlarmClock.EXTRA_MESSAGE, i.optString("message", "Kiara"))))
        "torch" -> c.torch(i.getBoolean("on"))
        "volume" -> {
            val st = AudioManager.STREAM_MUSIC
            when (i.getString("action")) {
                "max" -> am.setStreamVolume(st, am.getStreamMaxVolume(st), AudioManager.FLAG_SHOW_UI)
                "mute" -> am.adjustStreamVolume(st, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                "down" -> repeat(3) { am.adjustStreamVolume(st, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }
                else -> repeat(3) { am.adjustStreamVolume(st, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI) }
            }
            "ok"
        }
        "open_app" -> if (c.openApp(i.getString("name").lowercase().trim())) "opened" else "app not found"
        "open_url" -> ok(c.go(Intent(Intent.ACTION_VIEW, Uri.parse(i.getString("url")))))
        "web_search" -> ok(c.go(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, i.getString("query"))))
        "call" -> {
            val num = resolve(i.getString("target"))
            if (num == null) "contact not found"
            else ok(c.go(Intent(if (granted(Manifest.permission.CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(num)))))
        }
        "send_sms" -> {
            val t = i.getString("target")
            val num = resolve(t)
            if (num == null) "contact not found" else c.sendSms(Triple(num, i.getString("message"), t))
        }
        "whatsapp" -> {
            val num = resolve(i.getString("target"))
            if (num == null) "contact not found" else {
                var d = num.replace(Regex("[^0-9]"), ""); if (d.length == 10) d = "91$d"
                ok(c.go(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$d?text=" + Uri.encode(i.getString("message"))))))
            }
        }
        "media" -> {
            val k = when (i.getString("action")) {
                "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE; "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; else -> KeyEvent.KEYCODE_MEDIA_PLAY
            }
            c.media(k); "ok"
        }
        "answer_call" -> answer()
        "end_call" -> end()
        "device_status" -> {
            val b = a.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = (b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1) * 100 / (b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100)
            "time=" + SimpleDateFormat("h:mm a, EEEE d MMMM yyyy", Locale.ENGLISH).format(Date()) + ", battery=$lvl%"
        }
        "open_settings" -> {
            val act = when (i.getString("page")) {
                "wifi" -> Settings.ACTION_WIFI_SETTINGS
                "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                "display" -> Settings.ACTION_DISPLAY_SETTINGS
                "sound" -> Settings.ACTION_SOUND_SETTINGS
                "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
                "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                "apps" -> Settings.ACTION_APPLICATION_SETTINGS
                else -> Settings.ACTION_SETTINGS
            }
            ok(c.go(Intent(act)))
        }
        "copy_text" -> {
            (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("kiara", i.getString("text")))
            "copied"
        }
        "list_files" -> (dir().list()?.joinToString(", ") ?: "").ifBlank { "koi file nahi" }
        "read_file" -> {
            val f = java.io.File(dir(), i.getString("name").replace(Regex("[^A-Za-z0-9._-]"), "_"))
            if (f.exists()) f.readText().take(3000) else "file nahi mili"
        }
        "read_screen" -> screen { it.readScreen() }
        "tap" -> screen { it.tap(i.getString("text")) }
        "type_text" -> screen { it.typeText(i.getString("text")) }
        "scroll" -> screen { it.scroll(i.optString("direction") != "up") }
        "press" -> screen { it.press(i.getString("key")) }
        "remember" -> {
            val m = memory(); m.put(i.getString("note"))
            while (m.length() > 50) m.remove(0)
            prefs.edit().putString("mem", m.toString()).apply(); "saved"
        }
        "forget_memory" -> { prefs.edit().remove("mem").apply(); "cleared" }
        else -> "unknown tool"
    }

    fun answer(): String {
        if (!granted(Manifest.permission.ANSWER_PHONE_CALLS)) return "permission missing"
        (a.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).acceptRingingCall()
        return "answered"
    }

    fun end(): String {
        if (!granted(Manifest.permission.ANSWER_PHONE_CALLS) || Build.VERSION.SDK_INT < 28) return "not possible"
        return if ((a.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).endCall()) "ended" else "no active call"
    }

    private fun dir() = java.io.File(a.getExternalFilesDir(null), "Kiara").apply { mkdirs() }

    private fun delegate(i: JSONObject): String {
        val arr = i.getJSONArray("tasks")
        val n = minOf(arr.length(), 4)
        val res = Array(n) { "" }
        val th = (0 until n).map { k -> Thread { res[k] = Ai.research(Prefs(a), arr.getString(k)) }.also { it.start() } }
        th.forEach { it.join(70000) }
        return res.mapIndexed { k, r -> "Agent ${k + 1}: $r" }.joinToString("\n")
    }

    private fun look(i: JSONObject): String {
        val b64 = KiaraAccess.instance?.screenshotB64()
            ?: return "screenshot nahi mila (Accessibility ON karo, Android 11+ chahiye)"
        return Ai.vision(Prefs(a), b64, i.getString("question"))
    }

    private fun writeFile(i: JSONObject): String {
        val dir = java.io.File(a.getExternalFilesDir(null), "Kiara").apply { mkdirs() }
        val f = java.io.File(dir, i.getString("name").replace(Regex("[^A-Za-z0-9._-]"), "_"))
        f.writeText(i.getString("content"))
        return "saved: ${f.absolutePath}"
    }
}
