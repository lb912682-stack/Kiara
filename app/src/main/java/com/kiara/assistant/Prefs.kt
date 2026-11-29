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
    fun model(p: String): String = get("m_$p").ifBlank {
        when (p) { "gemini" -> "gemini-flash-latest"; "groq" -> "llama-3.3-70b-versatile"; else -> "claude-sonnet-5-5" }
    }
    /** Chuna hua provider (jiski key ho), warna pehla jiski key mile: gemini, groq, anthropic. */
    fun provider(): String {
        val c = get("provider")
        if (c.isNotBlank() && key(c).isNotBlank()) return c
        return listOf("gemini", "groq", "anthropic").firstOrNull { key(it).isNotBlank() } ?: ""
    }
}
