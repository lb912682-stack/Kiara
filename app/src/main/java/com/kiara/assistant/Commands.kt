package com.kiara.assistant

import android.Manifest
import android.app.Activity
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.view.KeyEvent
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Phone ke andar ke kaam. handle() null return kare to AI jawab dega. */
class Commands(private val a: Context) {

    private val am = a.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var pending: Triple<String, String, String>? = null // number, body, name

    private val alias = listOf(
        "यू ट्यूब" to "youtube", "यूट्यूब" to "youtube", "युट्यूब" to "youtube", "यूटयूब" to "youtube", "युटुब" to "youtube", "यूट्यूब" to "youtube", "यूटूब" to "youtube",
        "व्हाट्स एप" to "whatsapp", "व्हाट्सएप" to "whatsapp", "वाट्सएप" to "whatsapp", "व्हाट्सऐप" to "whatsapp", "वॉट्सएप" to "whatsapp", "व्हाट्सअप" to "whatsapp", "वाट्सऐप" to "whatsapp", "व्हाट्स ऐप" to "whatsapp",
        "इंस्टाग्राम" to "instagram", "इन्स्टाग्राम" to "instagram", "इंस्टा" to "instagram",
        "फ़ेसबुक" to "facebook", "फेसबुक" to "facebook", "टेलीग्राम" to "telegram", "टेलिग्राम" to "telegram",
        "जीमेल" to "gmail", "क्रोम" to "chrome", "कैमरा" to "camera", "कैमेरा" to "camera",
        "सेटिंग्स" to "settings", "सेटिंग" to "settings", "गैलरी" to "gallery", "कैलकुलेटर" to "calculator", "कैल्कुलेटर" to "calculator",
        "फोन पे" to "phonepe", "फोनपे" to "phonepe", "पेटीएम" to "paytm", "पे टीएम" to "paytm", "गूगल पे" to "google pay",
        "स्पॉटिफाई" to "spotify", "स्पोटीफाई" to "spotify", "स्नैपचैट" to "snapchat", "ट्विटर" to "twitter",
        "अमेज़न" to "amazon", "अमेजन" to "amazon", "फ्लिपकार्ट" to "flipkart", "प्ले स्टोर" to "play store",
        "कॉन्टैक्ट्स" to "contacts", "फाइल्स" to "files", "क्लॉक" to "clock", "घड़ी" to "clock",
        "गूगल" to "google", "मैप्स" to "maps", "मैप" to "map", "ओपन" to "open", "बैटरी" to "battery"
    )

    private val junk = setOf(
        "open", "kholo", "khol", "karo", "kar", "do", "app", "ka", "ki", "ke", "ko", "please", "pe", "par", "me", "mein",
        "chalao", "chala", "play", "search", "gaana", "gaane", "video", "song", "songs", "youtube", "google", "maps", "map",
        "rasta", "batao", "dikhao", "route", "navigate", "call", "dial", "lagao", "phone", "kholiye", "launch",
        "खोलो", "खोल", "करो", "दो", "ऐप", "एप", "को", "का", "की", "के", "पर", "में", "चलाओ", "चला", "गाना", "गाने",
        "वीडियो", "सर्च", "रास्ता", "बताओ", "दिखाओ", "कॉल", "फोन", "लगाओ", "खोलिए", "नक्शा", "खोजो", "ढूंढो", "khojo", "dhundo"
    )

    private val msgJunk = setOf(
        "message", "sms", "whatsapp", "send", "bhejo", "bhej", "do", "karo", "likho", "bolo", "ki", "ke", "ek", "to",
        "मैसेज", "एसएमएस", "संदेश", "भेजो", "भेज", "दो", "करो", "लिखो", "बोलो", "कि", "की", "व्हाट्सएप", "वाट्सएप", "पर"
    )

    private val remJunk = setOf(
        "mujhe", "mujhko", "muje", "ko", "ki", "ka", "ke", "yaad", "dilana", "dila", "dilao", "dilado", "dena", "do", "karo", "kar",
        "remind", "me", "reminder", "set", "baad", "to", "please", "kal", "aaj", "mein", "phir",
        "मुझे", "को", "याद", "दिलाना", "दिला", "दिलाओ", "करो", "रिमाइंडर", "में", "की", "का", "के", "तो", "बाद", "फिर", "कल", "आज"
    )

    private val yes = setOf("haan", "han", "ha", "yes", "ok", "okay", "हाँ", "हां", "हा", "जी", "भेजो", "bhejo", "bhej")

    fun granted(p: String) = a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun go(i: Intent): Boolean = try { a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (e: Exception) { false }
    fun strip(s: String, j: Set<String>) = s.split(Regex("\\s+")).filter { it.isNotBlank() && it !in j }.joinToString(" ")
    fun stripEdges(s: String, j: Set<String>): String {
        val t = s.split(Regex("\\s+")).filter { it.isNotBlank() }.toMutableList()
        while (t.isNotEmpty() && t.first() in j) t.removeAt(0)
        while (t.isNotEmpty() && t.last() in j) t.removeAt(t.size - 1)
        return t.joinToString(" ")
    }

    fun handle(raw: String): String? {
        val low = raw.lowercase(Locale.getDefault()).trim()
        var s = low
        alias.forEach { (k, v) -> s = s.replace(k, v) }
        val toks = s.split(Regex("[\\s,.?!।]+")).toSet()
        fun has(vararg w: String) = w.any { s.contains(it) }
        fun tk(vararg w: String) = w.any { it in toks }

        // --- SMS confirmation ---
        pending?.let { p ->
            pending = null
            return if (toks.any { it in yes }) sendSms(p) else "ठीक है, संदेश रद्द कर दिया।"
        }

        // --- Reminder (phone ki clock se, phone sote mein bhi bajega) ---
        if (has("yaad dila", "याद दिला", "remind", "रिमाइंडर")) {
            val tm = Regex("(\\d+)\\s*(minute|min|मिनट|second|sec|सेकंड|ghant|hour|घंट|घण्ट)").find(s)
            val at = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(baje|बजे)").find(s)
            var rest = s
            if (tm != null) rest = rest.replace(tm.value, " ")
            if (at != null) rest = rest.replace(at.value, " ")
            val what = stripEdges(rest, remJunk).ifBlank { "Kiara reminder" }
            if (tm != null) {
                val n = tm.groupValues[1].toInt()
                val u = tm.groupValues[2]
                val secs = when {
                    u.startsWith("sec") || u.startsWith("सेक") -> n
                    u.startsWith("ghant") || u.startsWith("hour") || u.startsWith("घ") -> n * 3600
                    else -> n * 60
                }
                val i = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, secs)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true).putExtra(AlarmClock.EXTRA_MESSAGE, what)
                return if (go(i)) "ठीक है, $n ${tm.groupValues[2]} बाद याद दिलाऊँगी: $what।" else "रिमाइंडर नहीं लग पाया।"
            }
            if (at != null) {
                var h = at.groupValues[1].toInt()
                val min = at.groupValues[2].ifEmpty { "0" }.toInt()
                if ((tk("pm", "shaam", "sham", "raat", "dopahar") || has("शाम", "रात", "दोपहर")) && h < 12) h += 12
                if (h > 23) return "समय सही नहीं लगा, दोबारा बोलिए।"
                val i = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, min)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true).putExtra(AlarmClock.EXTRA_MESSAGE, what)
                return if (go(i)) "ठीक है, $h बजकर $min मिनट पर याद दिलाऊँगी: $what।" else "रिमाइंडर नहीं लग पाया।"
            }
            return "कितनी देर बाद या कितने बजे याद दिलाऊँ?"
        }

        // --- Brightness ---
        if (has("brightness", "ब्राइटनेस", "roshni", "रोशनी")) {
            if (!Settings.System.canWrite(a)) {
                go(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + a.packageName)))
                return "ब्राइटनेस बदलने की permission दीजिए, फिर दोबारा बोलिए।"
            }
            val pct = Regex("(\\d{1,3})").find(s)?.groupValues?.get(1)?.toInt()
            val cur = Settings.System.getInt(a.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val n = when {
                pct != null -> pct.coerceIn(1, 100) * 255 / 100
                has("full", "max", "फुल", "मैक्स") -> 255
                has("kam", "कम", "down", "decrease", "घटा", "dim") -> maxOf(10, cur - 70)
                else -> minOf(255, cur + 70)
            }
            Settings.System.putInt(a.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(a.contentResolver, Settings.System.SCREEN_BRIGHTNESS, n)
            return "ब्राइटनेस ${n * 100 / 255} प्रतिशत कर दी।"
        }

        // --- Silent / Vibrate / Ring mode ---
        if (has("silent mode", "साइलेंट", "vibrate mode", "वाइब्रेट मोड", "ring mode", "normal mode", "रिंग मोड", "नॉर्मल मोड")) {
            val mode = when {
                has("vibrate", "वाइब्रेट") -> AudioManager.RINGER_MODE_VIBRATE
                has("silent", "साइलेंट") -> AudioManager.RINGER_MODE_SILENT
                else -> AudioManager.RINGER_MODE_NORMAL
            }
            return try {
                am.ringerMode = mode
                when (mode) {
                    AudioManager.RINGER_MODE_VIBRATE -> "वाइब्रेट मोड चालू।"
                    AudioManager.RINGER_MODE_SILENT -> "साइलेंट मोड चालू।"
                    else -> "रिंग मोड चालू।"
                }
            } catch (e: Exception) {
                go(Intent(Settings.ACTION_SOUND_SETTINGS))
                "इसके लिए Do Not Disturb की permission चाहिए, sound settings खोल दी।"
            }
        }

        // --- Timer / Alarm ---
        if (has("timer", "टाइमर")) {
            val m = Regex("(\\d+)\\s*(minute|min|मिनट|second|sec|सेकंड|सेकण्ड|ghant|hour|घंट|घण्ट)").find(s)
                ?: return "कितने मिनट का टाइमर लगाऊँ?"
            val n = m.groupValues[1].toInt()
            val u = m.groupValues[2]
            val secs = when {
                u.startsWith("sec") || u.startsWith("सेक") -> n
                u.startsWith("ghant") || u.startsWith("hour") || u.startsWith("घ") -> n * 3600
                else -> n * 60
            }
            val i = Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, secs).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Kiara")
            return if (go(i)) "ठीक है, टाइमर लगा दिया।" else "टाइमर नहीं लग पाया।"
        }
        if (has("alarm", "अलार्म")) {
            val m = Regex("(\\d{1,2})(?:[:.](\\d{2}))?").find(s) ?: return "कितने बजे का अलार्म लगाऊँ?"
            var h = m.groupValues[1].toInt()
            val min = m.groupValues[2].ifEmpty { "0" }.toInt()
            if ((tk("pm", "shaam", "sham", "raat", "dopahar") || has("शाम", "रात", "दोपहर")) && h < 12) h += 12
            if (h > 23) return "समय सही नहीं लगा, दोबारा बोलिए।"
            val i = Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, min)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            return if (go(i)) "अलार्म $h बजकर $min मिनट पर लगा दिया।" else "अलार्म नहीं लग पाया।"
        }

        // --- Time / Date / Battery ---
        if (tk("time") || has("kitne baje", "samay", "टाइम", "समय", "कितने बजे")) {
            val c = Calendar.getInstance()
            var h = c.get(Calendar.HOUR); if (h == 0) h = 12
            return "अभी $h बजकर ${c.get(Calendar.MINUTE)} मिनट हुए हैं।"
        }
        if (tk("date") || has("tarikh", "तारीख", "कौन सा दिन")) {
            return "आज " + SimpleDateFormat("EEEE, d MMMM yyyy", Locale("hi", "IN")).format(Date()) + " है।"
        }
        if (has("battery")) {
            val b = a.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val st = b?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val chg = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            return "बैटरी ${lvl * 100 / scale} प्रतिशत है" + if (chg) " और चार्ज हो रही है।" else "।"
        }

        // --- Torch ---
        if (tk("torch", "flashlight", "flash") || has("टॉर्च", "टार्च", "फ्लैश", "फ़्लैश")) {
            val off = tk("off") || has("band", "बंद", "ऑफ", "बुझा")
            return torch(!off)
        }

        // --- Volume ---
        if (tk("volume") || has("वॉल्यूम", "awaaz", "आवाज़", "आवाज")) {
            val st = AudioManager.STREAM_MUSIC
            return when {
                has("full", "max", "फुल", "मैक्स") -> { am.setStreamVolume(st, am.getStreamMaxVolume(st), AudioManager.FLAG_SHOW_UI); "वॉल्यूम फुल कर दिया।" }
                has("mute", "म्यूट") -> { am.adjustStreamVolume(st, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI); "म्यूट कर दिया।" }
                has("kam", "down", "decrease", "घटा", "कम") -> { repeat(3) { am.adjustStreamVolume(st, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }; "वॉल्यूम कम कर दिया।" }
                else -> { repeat(3) { am.adjustStreamVolume(st, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI) }; "वॉल्यूम बढ़ा दिया।" }
            }
        }

        // --- Music control ---
        if (has("next song", "agla gaana", "अगला गाना", "next gaana", "अगला गाने")) { media(KeyEvent.KEYCODE_MEDIA_NEXT); return "अगला गाना।" }
        if (has("previous song", "pichla gaana", "पिछला गाना")) { media(KeyEvent.KEYCODE_MEDIA_PREVIOUS); return "पिछला गाना।" }
        if (has("pause", "gaana band", "music band", "गाना बंद", "गाना रोक", "म्यूजिक बंद")) { media(KeyEvent.KEYCODE_MEDIA_PAUSE); return "गाना रोक दिया।" }
        if (has("resume", "gaana chalu", "music chalu", "गाना चालू", "म्यूजिक चालू")) { media(KeyEvent.KEYCODE_MEDIA_PLAY); return "गाना चालू कर दिया।" }

        // --- Message (SMS / WhatsApp) ---
        if (has("message", "sms", "मैसेज", "एसएमएस", "संदेश")) {
            val m = Regex("^(.+?)\\s+(?:ko|को)\\s+(.+)$").find(low)
                ?: Regex("(?:message|sms|whatsapp)\\s+(?:to\\s+)?(\\S+)\\s+(.+)$").find(low)
                ?: return "किसे और क्या संदेश भेजूँ? ऐसे बोलिए: रवि को मैसेज भेजो, मैं आ रहा हूँ।"
            val name = stripEdges(m.groupValues[1], msgJunk)
            val body = stripEdges(m.groupValues[2], msgJunk)
            if (name.isBlank() || body.isBlank()) return "नाम या संदेश समझ नहीं आया, दोबारा बोलिए।"
            val digits = name.replace(Regex("[^0-9+]"), "")
            val num = if (digits.length >= 7) digits else findNumber(name)
                ?: return "$name का नंबर कॉन्टैक्ट्स में नहीं मिला।"
            if (has("whatsapp")) {
                var d = num.replace(Regex("[^0-9]"), ""); if (d.length == 10) d = "91$d"
                return if (go(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$d?text=" + Uri.encode(body))))) "व्हाट्सएप खोल रही हूँ।" else "व्हाट्सएप नहीं खुल पाया।"
            }
            pending = Triple(num, body, name)
            return "$name को संदेश: $body। भेज दूँ? हाँ बोलिए।"
        }

        // --- Call ---
        if (tk("call", "dial") || has("कॉल", "फोन लगाओ", "फ़ोन", "फोन करो", "phone lagao")) {
            val num = Regex("\\+?\\d[\\d\\s-]{6,}\\d").find(s)?.value?.replace(Regex("[\\s-]"), "")
            val name = strip(s, junk)
            val target = num ?: if (name.isNotBlank()) findNumber(name) else return "किसे कॉल करूँ?"
            if (target == null) return "$name का नंबर कॉन्टैक्ट्स में नहीं मिला।"
            val act = if (granted(Manifest.permission.CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL
            return if (go(Intent(act, Uri.parse("tel:" + Uri.encode(target))))) "कॉल लगा रही हूँ।" else "कॉल नहीं लग पाया।"
        }

        // --- Camera ---
        if (has("camera") || has("selfie", "सेल्फी", "फोटो खींच")) {
            return if (go(Intent(MediaStore.ACTION_IMAGE_CAPTURE))) "कैमरा खोल रही हूँ।" else "कैमरा नहीं खुल पाया।"
        }

        // --- Wi-Fi / Bluetooth (Android sirf settings kholne deta hai) ---
        if (has("wifi", "wi-fi", "वाईफाई", "वाई-फाई", "वाई फाई")) {
            val i = if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY) else Intent(Settings.ACTION_WIFI_SETTINGS)
            go(i); return "वाईफाई का पैनल खोल दिया, वहाँ से चालू या बंद कर लीजिए।"
        }
        if (has("bluetooth", "ब्लूटूथ")) { go(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); return "ब्लूटूथ की सेटिंग खोल दी।" }

        // --- YouTube / Maps / Google ---
        if (has("youtube")) {
            val q = strip(s, junk)
            val u = if (q.isBlank()) "https://www.youtube.com" else "https://www.youtube.com/results?search_query=" + Uri.encode(q)
            go(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
            return if (q.isBlank()) "यूट्यूब खोल रही हूँ।" else "यूट्यूब पर $q खोज रही हूँ।"
        }
        if (tk("map", "maps", "route", "navigate") || has("rasta", "रास्ता", "नक्शा")) {
            val q = strip(s, junk)
            go(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(q))))
            return if (q.isBlank()) "मैप्स खोल रही हूँ।" else "$q का रास्ता दिखा रही हूँ।"
        }
        if (has("mausam", "weather", "मौसम")) {
            go(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, "weather")); return "मौसम की जानकारी खोल रही हूँ।"
        }
        if (tk("google", "search") || has("सर्च", "khojo", "dhundo", "खोजो", "ढूंढो")) {
            val q = strip(s, junk)
            if (q.isNotBlank()) { go(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q)); return "गूगल पर $q खोज रही हूँ।" }
        }

        // --- Open any app ---
        if (tk("open", "kholo", "khol", "launch") || has("खोलो", "खोल दो", "खोलिए")) {
            val name = strip(s, junk)
            if (name.isBlank()) return "कौन सा ऐप खोलूँ?"
            if (openApp(name)) return "$name खोल रही हूँ।"
            return if (name.any { it in '\u0900'..'\u097F' }) null else "$name ऐप नहीं मिला।"
        }
        // sirf app ka naam bola ho (jaise "instagram") to seedha kholo
        if (toks.size <= 3) {
            val n = strip(s, junk)
            if (n.isNotBlank() && n.none { it in '\u0900'..'\u097F' } && openApp(n)) return "$n खोल रही हूँ।"
        }
        return null
    }

    fun torch(on: Boolean): String {
        val cm = a.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: return "इस फोन में फ्लैशलाइट नहीं मिली।"
        cm.setTorchMode(id, on)
        return if (on) "टॉर्च चालू कर दी।" else "टॉर्च बंद कर दी।"
    }

    fun media(code: Int) {
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    fun findNumber(name: String): String? {
        if (!granted(Manifest.permission.READ_CONTACTS)) return null
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val nameCol = ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
        a.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER), "$nameCol LIKE ?", arrayOf("%$name%"), null)?.use {
            if (it.moveToFirst()) return it.getString(0)
        }
        // Hindi/English naam ka mel (jaise "मम्मी" = "Mummy")
        val q = Hindi.skeleton(name)
        if (q.isEmpty()) return null
        var exact: String? = null
        var starts: String? = null
        var contains: String? = null
        a.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, nameCol), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val sk = Hindi.skeleton(c.getString(1) ?: "")
                if (sk.isEmpty()) continue
                val num = c.getString(0)
                if (sk == q) { if (exact == null) exact = num }
                else if (q.length >= 2 && sk.startsWith(q)) { if (starts == null) starts = num }
                else if (q.length >= 3 && sk.contains(q)) { if (contains == null) contains = num }
            }
        }
        return exact ?: starts ?: contains
    }

    fun sendSms(p: Triple<String, String, String>): String {
        val (num, body, _) = p
        if (!granted(Manifest.permission.SEND_SMS)) {
            go(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(num))).putExtra("sms_body", body))
            return "संदेश तैयार है, भेजने का बटन दबा दीजिए।"
        }
        val sm = if (Build.VERSION.SDK_INT >= 31) a.getSystemService(SmsManager::class.java)
        else @Suppress("DEPRECATION") SmsManager.getDefault()
        sm.sendMultipartTextMessage(num, null, sm.divideMessage(body), null, null)
        return "संदेश भेज दिया।"
    }

    fun openApp(name: String): Boolean {
        val pm = a.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val hit = apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == name }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(name) } ?: return false
        val i = pm.getLaunchIntentForPackage(hit.activityInfo.packageName) ?: return false
        return go(i)
    }
}
