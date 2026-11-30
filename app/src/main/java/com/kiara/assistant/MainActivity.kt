package com.kiara.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.widget.*
import org.json.JSONArray

class MainActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var pr: Prefs
    private lateinit var home: View
    private lateinit var chat: View
    private lateinit var settingsPage: View
    private lateinit var logBox: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var status: TextView
    private lateinit var orb: OrbView
    private lateinit var charBox: FrameLayout
    private lateinit var navBtns: List<TextView>
    private lateinit var homeInput: EditText
    private lateinit var toggleBtn: Button
    private var page = 0

    private val cBg = Color.parseColor("#0B0B1A")
    private val cCard = Color.parseColor("#16162F")
    private val cAcc = Color.parseColor("#8B6CFF")
    private val cMut = Color.parseColor("#9A97C0")
    private val cLine = Color.parseColor("#2A2460")

    // ---------- helpers ----------
    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    private fun round(c: Int, r: Int = 18, stroke: Int = 0) = GradientDrawable().apply {
        cornerRadius = dp(r).toFloat(); setColor(c); if (stroke != 0) setStroke(dp(1), stroke)
    }
    private fun label(t: String, size: Float = 15f, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    // ---------- lifecycle ----------
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pr = Prefs(this)
        Core.attach(this)
        window.statusBarColor = cBg
        window.navigationBarColor = cBg
        buildUi()
        requestPerms()
    }

    private fun requestPerms() {
        requestPermissions(
            arrayOf(
                Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE,
                Manifest.permission.SEND_SMS, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.READ_CALL_LOG, Manifest.permission.POST_NOTIFICATIONS
            ), 1
        )
    }

    override fun onStart() {
        super.onStart()
        logBox.removeAllViews()
        val copy = synchronized(Core.log) { ArrayList(Core.log) }
        copy.forEach { addBubble(it.first, it.second) }
        Core.listener = { t, m -> addBubble(t, m) }
        Core.status = { status.text = it }
        Core.orb = { orb.state = it }
        orb.state = Core.orbState
        status.text = if (KiaraService.instance == null) "Tap to Talk" else Core.statusText
        applyCharacter()
        refreshBtn()
        if (pr.flag("autostart") && !pr.flag("user_stopped", false) && KiaraService.instance == null &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startForegroundService(Intent(this, KiaraService::class.java))
            ui.postDelayed({ refreshBtn() }, 900)
        }
    }

    override fun onStop() { Core.listener = null; Core.status = null; Core.orb = null; super.onStop() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (page != 0) show(0) else super.onBackPressed() }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 11 && res == RESULT_OK) {
            val u = data?.data ?: return
            try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) {}
            pr.put("char_uri", u.toString())
            applyCharacter()
        }
    }

    // ---------- service helpers ----------
    private fun withService(f: (KiaraService) -> Unit) {
        val s = KiaraService.instance
        if (s != null) { f(s); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("पहले माइक की permission दीजिए"); requestPerms(); return
        }
        pr.put("user_stopped", "0")
        startForegroundService(Intent(this, KiaraService::class.java))
        ui.postDelayed({ KiaraService.instance?.let(f); refreshBtn() }, 1800)
    }

    private fun talk() = withService { it.listenNow() }
    private fun sendText(t: String) { withService { it.submit(t) }; show(1) }

    private fun toggleService() {
        if (KiaraService.instance != null) {
            pr.put("user_stopped", "1")
            stopService(Intent(this, KiaraService::class.java)); status.text = "Tap to Talk"; ui.postDelayed({ refreshBtn() }, 400)
        } else withService { }
    }

    private fun refreshBtn() { toggleBtn.text = if (KiaraService.instance != null) "⏹ बंद" else "▶ चालू" }

    // ---------- UI ----------
    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(cBg) }
        val pages = FrameLayout(this)
        home = buildHome(); chat = buildChat(); settingsPage = buildSettings()
        pages.addView(home, FrameLayout.LayoutParams(-1, -1))
        pages.addView(chat, FrameLayout.LayoutParams(-1, -1))
        pages.addView(settingsPage, FrameLayout.LayoutParams(-1, -1))
        root.addView(pages, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(buildNav(), LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        show(0)
    }

    private fun show(i: Int) {
        page = i
        home.visibility = if (i == 0) View.VISIBLE else View.GONE
        chat.visibility = if (i == 1) View.VISIBLE else View.GONE
        settingsPage.visibility = if (i == 2) View.VISIBLE else View.GONE
        navBtns.forEachIndexed { k, b -> b.setTextColor(if (k == i) cAcc else cMut) }
        if (i == 1) scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun buildNav(): View {
        val bar = LinearLayout(this).apply { background = round(cCard, 0); setPadding(dp(8), dp(6), dp(8), dp(6)) }
        val items = listOf("🏠\nHome", "💬\nChat", "⚙\nSettings")
        navBtns = items.mapIndexed { k, t ->
            label(t, 12f, cMut).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(4)); setOnClickListener { show(k) } }
        }
        navBtns.forEach { bar.addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
        return bar
    }

    private fun inputRow(): Pair<LinearLayout, EditText> {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; background = round(cCard, 26, cLine); setPadding(dp(14), dp(2), dp(6), dp(2))
        }
        val e = EditText(this).apply {
            hint = "कुछ भी पूछो..."; setHintTextColor(cMut); setTextColor(Color.WHITE)
            background = null; isSingleLine = true; imeOptions = EditorInfo.IME_ACTION_SEND
        }
        val b = Button(this).apply { text = "➤"; setTextColor(Color.WHITE); background = round(cAcc, 20) }
        val go = { val t = e.text.toString().trim(); if (t.isNotEmpty()) { e.setText(""); sendText(t) } }
        b.setOnClickListener { go() }
        e.setOnEditorActionListener { _, _, _ -> go(); true }
        row.addView(e, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(b, LinearLayout.LayoutParams(dp(52), dp(44)))
        return row to e
    }

    private fun card(icon: String, title: String, sub: String, f: () -> Unit): View {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = round(cCard, 16, cLine)
            setPadding(dp(6), dp(12), dp(6), dp(12)); setOnClickListener { f() }
        }
        c.addView(label(icon, 24f))
        c.addView(label(title, 14f, Color.WHITE, true))
        c.addView(label(sub, 10f, cMut))
        return c
    }

    private fun buildHome(): View {
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(6)) }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label("KIARA", 26f, Color.WHITE, true))
        col.addView(label("YOUR AI ASSISTANT", 10f, cMut))
        head.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        toggleBtn = Button(this).apply {
            setTextColor(Color.WHITE); background = round(cCard, 20, cAcc); setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { toggleService() }
        }
        head.addView(toggleBtn, LinearLayout.LayoutParams(-2, dp(40)))
        l.addView(head)

        charBox = FrameLayout(this)
        l.addView(charBox, LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(0, dp(8), 0, dp(4)) })

        orb = OrbView(this).apply { setOnClickListener { talk() } }
        l.addView(orb, LinearLayout.LayoutParams(dp(150), dp(150)).apply { gravity = Gravity.CENTER })
        status = label("Tap to Talk", 16f, Color.WHITE, true).apply { gravity = Gravity.CENTER }
        l.addView(status, LinearLayout.LayoutParams(-1, -2))

        val (row, e) = inputRow(); homeInput = e
        l.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val cards = LinearLayout(this)
        val m = { LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) } }
        cards.addView(card("💬", "Chat", "जवाब पाओ") { show(1) }, m())
        cards.addView(card("👁", "Screen", "स्क्रीन देखो") { sendText("meri screen dekho aur batao isme kya hai") }, m())
        cards.addView(card("✍", "Write", "नोट, कोड, मेल") { homeInput.requestFocus(); toast("लिखो: एक नोट लिखो ... / एक मेल लिखो ...") }, m())
        l.addView(cards, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        return l
    }

    private fun buildChat(): View {
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(8)) }
        l.addView(label("💬 Chat", 20f, Color.WHITE, true))
        scroll = ScrollView(this)
        logBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(logBox)
        l.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val (row, _) = inputRow()
        l.addView(row)
        return l
    }

    private fun addBubble(text: String, mine: Boolean) {
        val tv = label(text, 16f, Color.WHITE).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = round(if (mine) Color.parseColor("#7B4DFF") else Color.parseColor("#1E1E3F"), 18)
        }
        val lp = LinearLayout.LayoutParams(-2, -2).apply { gravity = if (mine) Gravity.END else Gravity.START; setMargins(0, dp(4), 0, dp(4)) }
        logBox.addView(tv, lp)
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    // ---------- character ----------
    private fun loadBitmap(u: Uri): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1
        while (o.outWidth / s > 1200 || o.outHeight / s > 1200) s *= 2
        contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
    } catch (e: Exception) { null }

    private fun applyCharacter() {
        charBox.removeAllViews()
        val uri = pr.get("char_uri")
        val bmp = if (uri.isNotBlank()) loadBitmap(Uri.parse(uri)) else null
        if (bmp != null) {
            charBox.addView(ImageView(this).apply {
                setImageBitmap(bmp); scaleType = ImageView.ScaleType.CENTER_CROP
                background = round(cCard, 28); outlineProvider = ViewOutlineProvider.BACKGROUND; clipToOutline = true
            }, FrameLayout.LayoutParams(-1, -1))
        } else {
            charBox.addView(label(pr.get("char_emoji", "🌸"), 120f).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    gradientType = GradientDrawable.RADIAL_GRADIENT; gradientRadius = dp(200).toFloat()
                    colors = intArrayOf(Color.parseColor("#3A2A7A"), cBg); cornerRadius = dp(28).toFloat()
                }
            }, FrameLayout.LayoutParams(-1, -1))
        }
    }

    // ---------- settings ----------
    private fun buildSettings(): View {
        val sv = ScrollView(this)
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(20)) }
        sv.addView(l)
        l.addView(label("⚙ Settings", 22f, Color.WHITE, true))
        fun section(t: String) { l.addView(label(t, 12f, cAcc, true).apply { setPadding(0, dp(18), 0, dp(6)) }) }
        fun row(icon: String, title: String, sub: String, f: () -> Unit) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = round(cCard, 16, cLine)
                setPadding(dp(16), dp(12), dp(16), dp(12)); setOnClickListener { f() }
            }
            r.addView(label("$icon  $title", 16f, Color.WHITE, true))
            r.addView(label(sub, 12f, cMut))
            l.addView(r, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(4), 0, dp(4)) })
        }
        section("AI SETTINGS")
        row("🔑", "Connections", "Gemini (free), Groq (free), Claude keys") { connectionsDialog() }
        row("🔎", "Test AI", "जाँचो कि AI चल रहा है या नहीं") { runTest() }
        row("⚡", "Speed & sound", "तेज़ जवाब, बीच में रोकना, ting-tong आवाज़") { speedDialog() }
        row("🎙", "Voice & language", "आवाज़, pitch, speed, सुनने की भाषा") { voiceDialog() }
        row("🏷", "Name & wake word", "असिस्टेंट का नाम जिससे वो जागे") { nameDialog() }
        row("🧠", "Chats & memory", "याद रखी बातें, chat साफ़ करें") { memoryDialog() }
        section("APP SETTINGS")
        row("🎨", "Look & feel", "Character बदलो: emoji ya gallery photo") { characterDialog() }
        row("📱", "Phone control", "Screen control, तैरता बटन, permissions") { phoneDialog() }
        section("ABOUT")
        row("ℹ", "About Kiara", "v3.0") {
            AlertDialog.Builder(this).setTitle("Kiara v3.0")
                .setMessage("Hamesha sunne wali voice assistant.\n\nFree AI: Gemini aur Groq.\nTools: phone control, mausam, Wikipedia, screen dekhna, memory, multi-agent.")
                .setPositiveButton("OK", null).show()
        }
        return sv
    }

    private fun boxView(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
    private fun small(t: String) = TextView(this).apply { text = t; textSize = 13f; setPadding(0, dp(10), 0, 0) }

    private fun connectionsDialog() {
        val box = boxView()
        val sc = ScrollView(this).apply { addView(box) }
        fun edit(v: String, hint: String): EditText {
            val e = EditText(this).apply { setText(v); this.hint = hint; isSingleLine = true }
            box.addView(e); return e
        }
        val provs = listOf("" to "Auto (जिसकी key हो)", "gemini" to "Gemini (free)", "groq" to "Groq (free)", "anthropic" to "Claude (paid)")
        box.addView(small("कौन सा AI इस्तेमाल करें"))
        val sp = Spinner(this)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, provs.map { it.second })
        sp.setSelection(provs.indexOfFirst { it.first == pr.get("provider") }.coerceAtLeast(0))
        box.addView(sp)
        box.addView(small("Gemini key (aistudio.google.com, free)")); val g = edit(pr.get("gkey"), "AIza...")
        box.addView(small("Groq key (console.groq.com, free)")); val q = edit(pr.get("qkey"), "gsk_...")
        box.addView(small("Claude key (platform.claude.com, paid)")); val c = edit(pr.get("key"), "sk-ant-...")
        box.addView(small("Model नाम (खाली छोड़ो तो default)"))
        val mg = edit(pr.get("m_gemini"), "gemini-flash-latest")
        val mq = edit(pr.get("m_groq"), "llama-3.3-70b-versatile")
        fun save() {
            pr.put("provider", provs[sp.selectedItemPosition].first)
            pr.put("gkey", g.text.toString().trim()); pr.put("qkey", q.text.toString().trim()); pr.put("key", c.text.toString().trim())
            pr.put("m_gemini", mg.text.toString().trim()); pr.put("m_groq", mq.text.toString().trim())
        }
        AlertDialog.Builder(this).setTitle("🔑 Connections").setView(sc)
            .setPositiveButton("Save") { _, _ -> save(); toast("सेव हो गया ✅ (AI: " + pr.provider().ifBlank { "कोई key नहीं" } + ")") }
            .setNeutralButton("Save & Test") { _, _ -> save(); runTest() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun runTest() {
        toast("जाँच रही हूँ... कुछ सेकंड रुकें")
        Thread {
            val r = Ai.test(pr)
            ui.post { AlertDialog.Builder(this).setTitle("🔎 Test result").setMessage(r).setPositiveButton("OK", null).show() }
        }.start()
    }

    private fun speedDialog() {
        val box = boxView()
        val sc = ScrollView(this).apply { addView(box) }
        fun check(t: String, k: String): CheckBox {
            val c = CheckBox(this).apply { text = t; isChecked = pr.flag(k) }
            box.addView(c); return c
        }
        val ack = check("तुरंत \"जी, देखती हूँ\" बोलो (इंतज़ार कम लगे)", "ack")
        val barge = check("बोलते समय \"रुको\" या \"Kiara\" बोलकर रोक सकूँ", "barge")
        val route = check("Smart routing: आसान बातें Groq (तेज़), बाकी Gemini", "route")
        val auto = check("ऐप खोलते ही Kiara अपने आप चालू (और phone चालू होने पर याद)", "autostart")
        box.addView(small("सुनते समय की ting-tong आवाज़"))
        val levels = listOf(
            "0" to "बंद मत करो",
            "1" to "System sound बंद करो (सुझाया हुआ)",
            "2" to "System + Notification बंद (ज़्यादा असरदार)"
        )
        val sp = Spinner(this)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, levels.map { it.second })
        sp.setSelection(levels.indexOfFirst { it.first == pr.get("beep", "1") }.coerceAtLeast(0))
        box.addView(sp)
        box.addView(small("ध्यान: कुछ phones पर इससे notification की आवाज़ भी बंद रहती है। Call आने पर Kiara आवाज़ खुद वापस चालू कर देती है।"))
        AlertDialog.Builder(this).setTitle("⚡ Speed & sound").setView(sc)
            .setPositiveButton("Save") { _, _ ->
                pr.put("ack", if (ack.isChecked) "1" else "0")
                pr.put("barge", if (barge.isChecked) "1" else "0")
                pr.put("route", if (route.isChecked) "1" else "0")
                pr.put("autostart", if (auto.isChecked) "1" else "0")
                pr.put("beep", levels[sp.selectedItemPosition].first)
                KiaraService.instance?.applyFlags()
                toast("सेव हो गया ✅")
            }.setNegativeButton("Cancel", null).show()
    }

    private fun nameDialog() {
        val box = boxView()
        box.addView(small("असिस्टेंट के नाम (English और हिन्दी दोनों, comma से अलग)"))
        val e = EditText(this).apply { setText(pr.get("wake", Core.DEFAULT_WAKE)); isSingleLine = true }
        box.addView(e)
        AlertDialog.Builder(this).setTitle("🏷 Name & wake word").setView(box)
            .setPositiveButton("Save") { _, _ ->
                pr.put("wake", e.text.toString().trim().ifBlank { Core.DEFAULT_WAKE })
                toast("सेव हो गया। असर के लिए ⏹ फिर ▶ करें।")
            }.setNegativeButton("Cancel", null).show()
    }

    private fun voiceDialog() {
        var t: TextToSpeech? = null
        t = TextToSpeech(this) { st ->
            val tts = t
            if (st != TextToSpeech.SUCCESS || tts == null) { toast("TTS नहीं मिला"); return@TextToSpeech }
            val vs = (tts.voices ?: emptySet()).filter { it.locale.language == "hi" || it.locale.language == "en" }.sortedBy { it.name }
            val names = listOf("Auto (मीठी Hindi female)") + vs.map { it.name + "  [" + it.locale.toLanguageTag() + "]" }
            val box = boxView()
            val sc = ScrollView(this).apply { addView(box) }
            box.addView(small("आवाज़ चुनो (Google Hindi में hia, hic = female; hid, hie = male)"))
            val sp = Spinner(this)
            sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
            sp.setSelection(vs.indexOfFirst { it.name == pr.get("voice") } + 1)
            box.addView(sp)
            box.addView(small("Pitch (ऊँची/पतली आवाज़)"))
            val pitch = SeekBar(this).apply { max = 150; progress = ((pr.getF("pitch", 1.3f) - 0.5f) * 100).toInt().coerceIn(0, 150) }
            box.addView(pitch)
            box.addView(small("Speed (बोलने की रफ़्तार)"))
            val rate = SeekBar(this).apply { max = 100; progress = ((pr.getF("rate", 0.93f) - 0.5f) * 100).toInt().coerceIn(0, 100) }
            box.addView(rate)
            box.addView(small("सुनने की भाषा"))
            val langs = listOf("hi-IN" to "हिन्दी / Hinglish", "en-IN" to "English (India)", "en-US" to "English (US)")
            val ls = Spinner(this)
            ls.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, langs.map { it.second })
            ls.setSelection(langs.indexOfFirst { it.first == pr.get("stt", "hi-IN") }.coerceAtLeast(0))
            box.addView(ls)
            val test = Button(this).apply { text = "🔊 आवाज़ सुनो" }
            test.setOnClickListener {
                val i = sp.selectedItemPosition
                if (i > 0) tts.voice = vs[i - 1]
                tts.setPitch(0.5f + pitch.progress / 100f); tts.setSpeechRate(0.5f + rate.progress / 100f)
                tts.speak("नमस्ते, मैं कियारा हूँ। आपकी क्या मदद करूँ?", TextToSpeech.QUEUE_FLUSH, null, "t")
            }
            box.addView(test)
            AlertDialog.Builder(this).setTitle("🎙 Voice & language").setView(sc)
                .setPositiveButton("Save") { _, _ ->
                    val i = sp.selectedItemPosition
                    pr.put("voice", if (i > 0) vs[i - 1].name else "")
                    pr.putF("pitch", 0.5f + pitch.progress / 100f); pr.putF("rate", 0.5f + rate.progress / 100f)
                    pr.put("stt", langs[ls.selectedItemPosition].first)
                    KiaraService.instance?.applyVoice()
                    toast("आवाज़ सेव हो गई ✅")
                }.setNegativeButton("Cancel", null)
                .setOnDismissListener { tts.shutdown() }.show()
        }
    }

    private fun memoryDialog() {
        val mem = try { JSONArray(pr.get("mem", "[]")) } catch (e: Exception) { JSONArray() }
        val txt = if (mem.length() == 0) "अभी कुछ याद नहीं है।\nबोलो: \"Kiara, मेरा नाम ... है, याद रखना\"."
        else (0 until mem.length()).joinToString("\n") { "• " + mem.getString(it) }
        AlertDialog.Builder(this).setTitle("🧠 याद रखी बातें").setMessage(txt)
            .setPositiveButton("Memory मिटाओ") { _, _ -> pr.put("mem", "[]"); toast("Memory साफ़") }
            .setNegativeButton("Chat साफ़ करो") { _, _ -> Core.clear(); logBox.removeAllViews(); toast("Chat साफ़") }
            .setNeutralButton("बंद करो", null).show()
    }

    private fun characterDialog() {
        val items = arrayOf("😀 Emoji character चुनो", "🖼 Gallery से photo लगाओ", "❌ Photo हटाओ")
        AlertDialog.Builder(this).setTitle("🎨 Character").setItems(items) { _, w ->
            when (w) {
                0 -> {
                    val em = arrayOf("🌸", "🧚‍♀️", "🦋", "👩‍🎤", "🤖", "🐱", "🦊", "🌙", "🔥", "💜")
                    AlertDialog.Builder(this).setTitle("Emoji चुनो").setItems(em) { _, k ->
                        pr.put("char_emoji", em[k]); pr.put("char_uri", ""); applyCharacter()
                    }.show()
                }
                1 -> startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }, 11)
                else -> { pr.put("char_uri", ""); applyCharacter() }
            }
        }.show()
    }

    private fun phoneDialog() {
        val acc = if (KiaraAccess.instance != null) "✅" else "❌"
        val ov = if (Settings.canDrawOverlays(this)) "✅" else "❌"
        val items = arrayOf("$acc Screen control (Accessibility) ON करो", "$ov तैरता बटन (Overlay)", "🔋 Battery: Unrestricted करो", "📋 App permissions")
        AlertDialog.Builder(this).setTitle("📱 Phone control").setItems(items) { _, w ->
            when (w) {
                0 -> { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); toast("Installed apps में Kiara चुनकर ON करें") }
                1 -> startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                2 -> startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                else -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        }.show()
    }
}
