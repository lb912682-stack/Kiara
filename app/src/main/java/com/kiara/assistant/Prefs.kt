package com.kiara.assistant

import android.content.Context

/** Saari settings ek jagah. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("kiara", Context.MODE_PRIVATE)
    fun get(k: String, d: String = ""): String = sp.getString(k, d) ?: d
    fun put(k: String, v: String) { sp.edit().putString(k, v).apply() }
    fun getF(k: String, d: Float): Float = sp.getFloat(k, d)
    fun putF(k: String, v: Float) { sp.edit().putFloat(k, v).apply() }

    fun key(p: String): String = when (p) { "gemini" -> get("gkey"); "groq" -> get("qkey"); else -> get("key") }
    /** Aapka likha model naam; galat ho (jaise "kiara") to ignore karke default. */
    fun model(p: String): String {
        val u = get("m_$p").trim()
        val ok = u.matches(Regex("[A-Za-z0-9._:/-]+")) && when (p) {
            "gemini" -> u.startsWith("gemini") || u.startsWith("gemma") || u.startsWith("models/")
            "anthropic" -> u.startsWith("claude")
            else -> true
        }
        if (u.isNotBlank() && ok) return u
        return when (p) { "gemini" -> "gemini-flash-latest"; "groq" -> "llama-3.3-70b-versatile"; else -> "claude-sonnet-5-5" }
    }

    /** Chuna hua provider (jiski key ho), warna pehla jiski key mile: gemini, groq, anthropic. */
    fun provider(): String {
        val c = get("provider")
        if (c.isNotBlank() && key(c).isNotBlank()) return c
        return listOf("gemini", "groq", "anthropic").firstOrNull { key(it).isNotBlank() } ?: ""
    }

    fun flag(k: String, d: Boolean = true): Boolean = get(k, if (d) "1" else "0") == "1"

    /** Jinki key hai wo sab provider. Aapne khud chuna ho to wahi pehle; Auto mein: halki baat Groq (tez), baaki Gemini. */
    fun providers(light: Boolean = false): List<String> {
        val all = listOf("gemini", "groq", "anthropic").filter { key(it).isNotBlank() }
        val chosen = get("provider")
        if (chosen.isNotBlank() && key(chosen).isNotBlank()) return listOf(chosen) + all.filter { it != chosen }
        return if (light) all.sortedBy { if (it == "groq") 0 else 1 } else all
    }
}
