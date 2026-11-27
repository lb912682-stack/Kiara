package com.kiara.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.*

class MainActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var logBox: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var status: TextView
    private lateinit var toggle: Button
    private val prefs by lazy { getSharedPreferences("kiara", MODE_PRIVATE) }

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        copy.forEach { add(it.first, it.second) }
        Core.listener = { t, m -> add(t, m) }
        Core.status = { status.text = it }
        status.text = Core.statusText
        refreshBtn()
    }

    override fun onStop() { Core.listener = null; Core.status = null; super.onStop() }

    private fun refreshBtn() { toggle.text = if (KiaraService.instance != null) "⏹ बंद करो" else "▶ चालू करो" }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#FFF5F8"))
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        root.addView(TextView(this).apply {
            text = "🌸 कियारा – आपकी वॉइस असिस्टेंट"; textSize = 18f; setTextColor(Color.parseColor("#3A1D2B"))
        })
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        toggle = Button(this).apply { setOnClickListener { toggleService() } }
        row1.addView(toggle, LinearLayout.LayoutParams(0, -2, 1f))
        row1.addView(Button(this).apply { text = "🎤"; setOnClickListener { KiaraService.instance?.listenNow() ?: toast("पहले ▶ चालू करो") } })
        row1.addView(Button(this).apply { text = "⚙"; setOnClickListener { settings() } })
        root.addView(row1)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(Button(this).apply {
            text = "♿ Screen control"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); toast("Installed apps में Kiara चुनकर ON करें") }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row2.addView(Button(this).apply {
            text = "🪟 तैरता बटन"
            setOnClickListener { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))); toast("Allow करके ऐप में लौटें, फिर बंद-चालू करें") }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row2)

        scroll = ScrollView(this)
        logBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(logBox)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        status = TextView(this).apply { gravity = Gravity.CENTER; setTextColor(Color.parseColor("#8A6577")) }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val input = EditText(this).apply { hint = "या यहाँ टाइप करो..."; imeOptions = EditorInfo.IME_ACTION_SEND; isSingleLine = true }
        val send = Button(this).apply { text = "भेजो" }
        val submit = {
            val t = input.text.toString().trim()
            if (t.isNotEmpty()) { input.setText(""); KiaraService.instance?.submit(t) ?: toast("पहले ▶ चालू करो") }
        }
        send.setOnClickListener { submit() }
        input.setOnEditorActionListener { _, _, _ -> submit(); true }
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(send)
        root.addView(row)
        setContentView(root)
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun toggleService() {
        if (KiaraService.instance != null) {
            stopService(Intent(this, KiaraService::class.java)); ui.postDelayed({ refreshBtn() }, 400); return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("पहले माइक की permission दीजिए"); requestPerms(); return
        }
        startForegroundService(Intent(this, KiaraService::class.java))
        ui.postDelayed({ refreshBtn() }, 700)
    }

    private fun add(text: String, mine: Boolean) {
        val tv = TextView(this).apply {
            this.text = text; textSize = 16f
            setTextColor(if (mine) Color.WHITE else Color.parseColor("#3A1D2B"))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat(); setColor(Color.parseColor(if (mine) "#E0568B" else "#FFFFFF"))
            }
        }
        val lp = LinearLayout.LayoutParams(-2, -2).apply { gravity = if (mine) Gravity.END else Gravity.START; setMargins(0, dp(4), 0, dp(4)) }
        logBox.addView(tv, lp)
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun settings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), 0) }
        val key = EditText(this).apply { hint = "sk-ant-..."; setText(prefs.getString("key", "")); isSingleLine = true }
        val wake = EditText(this).apply { setText(prefs.getString("wake", Core.DEFAULT_WAKE)); isSingleLine = true }
        box.addView(TextView(this).apply { text = "Anthropic API key (AI के लिए)" }); box.addView(key)
        box.addView(TextView(this).apply { text = "असिस्टेंट का नाम (English और हिन्दी दोनों, comma से अलग)" }); box.addView(wake)
        AlertDialog.Builder(this).setTitle("सेटिंग").setView(box)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit().putString("key", key.text.toString().trim())
                    .putString("wake", wake.text.toString().trim().ifBlank { Core.DEFAULT_WAKE }).apply()
                toast("सेव हो गया। बदलाव के लिए बंद-चालू करें।")
            }.setNegativeButton("Cancel", null).show()
    }
}
