package com.kiara.assistant

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Service aur Activity ke beech ka bridge (same process). Chat history phone mein save rehti hai. */
object Core {
    const val DEFAULT_WAKE = "kiara,कियारा,किआरा,क्यारा,kyara"
    val log = ArrayList<Pair<String, Boolean>>()
    var statusText = "बंद है"
    var orbState = "idle"
    private var store: SharedPreferences? = null
    @Volatile var listener: ((String, Boolean) -> Unit)? = null
    @Volatile var status: ((String) -> Unit)? = null
    @Volatile var orb: ((String) -> Unit)? = null

    fun attach(ctx: Context) {
        if (store != null) return
        val s = ctx.applicationContext.getSharedPreferences("kiara", Context.MODE_PRIVATE)
        store = s
        try {
            val a = JSONArray(s.getString("chat", "[]"))
            synchronized(log) { for (i in 0 until a.length()) { val o = a.getJSONObject(i); log.add(o.getString("t") to o.getBoolean("m")) } }
        } catch (e: Exception) {}
    }

    private fun persist() {
        val a = JSONArray()
        synchronized(log) { log.forEach { a.put(JSONObject().put("t", it.first).put("m", it.second)) } }
        store?.edit()?.putString("chat", a.toString())?.apply()
    }

    fun add(t: String, mine: Boolean) {
        synchronized(log) { log.add(t to mine); while (log.size > 80) log.removeAt(0) }
        persist()
        listener?.invoke(t, mine)
    }

    fun clear() { synchronized(log) { log.clear() }; persist() }
    fun setStatus(s: String) { statusText = s; status?.invoke(s) }
    fun setOrb(s: String) { orbState = s; orb?.invoke(s) }
}
