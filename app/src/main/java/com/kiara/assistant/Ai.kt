package com.kiara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Teen AI: Claude (paid), Gemini (free), Groq (free). Teeno tool-use se phone chala sakte hain. */
object Ai {
    private const val WEB_TYPE = "web_search_20250305"
    private const val ANTHROPIC = "https://api.anthropic.com/v1/messages"
    private const val GEMINI = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
    private const val GROQ = "https://api.groq.com/openai/v1/chat/completions"

    private fun system(name: String) =
        "Tum $name ho, ek pyaari, narm aur meethi awaaz wali, samajhdaar voice assistant jo user ke Android phone ko tools se chala sakti hai, " +
        "internet se jaankari la sakti hai, screen dekh sakti hai aur user ko yaad rakhti hai. " +
        "Bhasha: user Hindi ya Hinglish bole to shuddh Devanagari (हिन्दी) mein jawab do; English bole to English mein. " +
        "Jawab chhota rakho (1 se 3 vaakya) kyunki ise bolkar sunaya jayega. Koi markdown, bullet, emoji ya symbol mat use karo. " +
        "Sochne ka tareeka: pehle samjho ki user ko asal mein kya chahiye. Jo kaam tools se ho sakta hai wo karo, sirf bolo mat. " +
        "Bade kaam ko chhote steps mein todo aur har step ka result dekhkar aage badho. Ek command mein kai kaam ho to sab karo. " +
        "Facts, mausam, kisi vyakti ya jagah ki jaankari ke liye weather aur wiki tools use karo, andaaza mat lagao. " +
        "Bade ya kai-hisson wale research ke liye delegate se kai sub-agents ek saath bhejo. " +
        "Screen par kuch karna ho to pehle read_screen ya look_at_screen se dekho, phir tap ya type_text karo. " +
        "Agar baat adhoori ya do matlab wali ho to sirf ek chhota sawal poochho. " +
        "SMS bhejne ya call kaatne se pehle user se ek baar poochho aur 'haan' milne par hi karo. " +
        "Kaam hone ke baad ek chhoti line mein batao ki kya kiya. Tool fail ho to sach batao, jhooth mat bolo. " +
        "User ki zaroori baat (naam, pasand, rishte, routine, kaam) bataye to remember tool se turant yaad rakho, aur yaad ki hui baaton ka use apne jawab mein karo."

    private fun now() = "\n\nAbhi ka samay: " + SimpleDateFormat("EEEE, d MMMM yyyy, h:mm a", Locale.ENGLISH).format(Date())

    private fun webTool() = JSONObject().put("type", WEB_TYPE).put("name", "web_search").put("max_uses", 3)
    private fun hasWeb(t: JSONArray) = (0 until t.length()).any { t.getJSONObject(it).optString("type") == WEB_TYPE }
    private fun withoutWeb(t: JSONArray): JSONArray {
        val r = JSONArray()
        for (k in 0 until t.length()) if (t.getJSONObject(k).optString("type") != WEB_TYPE) r.put(t.getJSONObject(k))
        return r
    }

    private fun errMsg(t: String) = try {
        val j = JSONObject(t); val e = j.opt("error")
        (if (e is JSONObject) e.optString("message") else j.toString()).take(140)
    } catch (x: Exception) { t.take(140) }

    private fun post(url: String, headers: Map<String, String>, body: JSONObject): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 90000; c.doOutput = true
        c.setRequestProperty("content-type", "application/json")
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else c.errorStream).bufferedReader().use { it.readText() }
        if (code !in 200..299) error("HTTP $code ${errMsg(txt)}")
        return JSONObject(txt)
    }

    private fun textOf(content: JSONArray): String {
        val sb = StringBuilder()
        for (i in 0 until content.length()) {
            val b = content.getJSONObject(i)
            if (b.optString("type") == "text") sb.append(b.getString("text"))
        }
        return sb.toString().trim()
    }

    private fun url(p: String) = if (p == "gemini") GEMINI else GROQ

    // ---------- Claude ----------
    private fun loopAnthropic(
        key: String, model: String, system: String, start: JSONArray, tools0: JSONArray,
        run: ((String, JSONObject) -> String)?, maxSteps: Int
    ): String {
        val msgs = JSONArray(start.toString())
        var tools = tools0
        val hdr = mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01")
        for (step in 0 until maxSteps) {
            fun req() = JSONObject().put("model", model).put("max_tokens", 800).put("system", system)
                .put("messages", msgs).apply { if (tools.length() > 0) put("tools", tools) }
            val resp = try { post(ANTHROPIC, hdr, req()) } catch (e: Exception) {
                if (hasWeb(tools)) { tools = withoutWeb(tools); post(ANTHROPIC, hdr, req()) } else throw e
            }
            val content = resp.getJSONArray("content")
            msgs.put(JSONObject().put("role", "assistant").put("content", content))
            val sr = resp.optString("stop_reason")
            if (sr == "pause_turn") continue
            if (sr != "tool_use" || run == null) return textOf(content).ifBlank { "काम हो गया।" }
            val results = JSONArray()
            for (i in 0 until content.length()) {
                val b = content.getJSONObject(i)
                if (b.optString("type") == "tool_use") {
                    val out = try { run(b.getString("name"), b.getJSONObject("input")) } catch (e: Exception) { "error: ${e.message}" }
                    results.put(JSONObject().put("type", "tool_result").put("tool_use_id", b.getString("id")).put("content", out))
                }
            }
            msgs.put(JSONObject().put("role", "user").put("content", results))
        }
        return "काम हो गया।"
    }

    // ---------- Gemini / Groq (OpenAI-style) ----------
    private fun loopOpenAi(
        url: String, key: String, model: String, system: String, history: JSONArray, schema: JSONArray,
        run: ((String, JSONObject) -> String)?, maxSteps: Int
    ): String {
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        for (i in 0 until history.length()) msgs.put(history.getJSONObject(i))
        val tools = JSONArray()
        for (i in 0 until schema.length()) {
            val t = schema.getJSONObject(i)
            if (t.has("input_schema")) tools.put(JSONObject().put("type", "function").put("function",
                JSONObject().put("name", t.getString("name")).put("description", t.getString("description"))
                    .put("parameters", t.getJSONObject("input_schema"))))
        }
        val hdr = mapOf("Authorization" to "Bearer $key")
        var useTools = tools.length() > 0 && run != null
        for (step in 0 until maxSteps) {
            val body = JSONObject().put("model", model).put("messages", msgs).put("max_tokens", 800)
            if (useTools) body.put("tools", tools)
            val resp = try { post(url, hdr, body) } catch (e: Exception) {
                if (useTools && step == 0) { useTools = false; body.remove("tools"); post(url, hdr, body) } else throw e
            }
            val msg = resp.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            msgs.put(msg)
            val calls = msg.optJSONArray("tool_calls")
            if (calls == null || calls.length() == 0 || run == null) {
                val c = if (msg.isNull("content")) "" else msg.getString("content")
                return c.trim().ifBlank { "काम हो गया।" }
            }
            for (i in 0 until calls.length()) {
                val c = calls.getJSONObject(i)
                val f = c.getJSONObject("function")
                val args = try { JSONObject(f.optString("arguments", "{}").ifBlank { "{}" }) } catch (e: Exception) { JSONObject() }
                val out = try { run(f.getString("name"), args) } catch (e: Exception) { "error: ${e.message}" }
                msgs.put(JSONObject().put("role", "tool").put("tool_call_id", c.optString("id")).put("content", out))
            }
        }
        return "काम हो गया।"
    }

    // ---------- public ----------
    fun agent(
        pr: Prefs, name: String, history: JSONArray, memory: String, schema: JSONArray,
        run: (String, JSONObject) -> String
    ): Result<String> = runCatching {
        val p = pr.provider()
        if (p.isBlank()) error("API key नहीं है")
        val sys = system(name) + now() + memory
        if (p == "anthropic") loopAnthropic(pr.key(p), pr.model(p), sys, history, JSONArray(schema.toString()).put(webTool()), run, 10)
        else loopOpenAi(url(p), pr.key(p), pr.model(p), sys, history, schema, run, 10)
    }

    /** Sub-agent: ek chhota research (delegate tool ke liye). */
    fun research(pr: Prefs, task: String): String = try {
        val p = pr.provider()
        val sys = "Tum ek research sub-agent ho. Tools se tathya dhundo aur 3 se 5 chhote vaakyon mein saaf jawab do, user ki bhasha mein."
        val hist = JSONArray().put(JSONObject().put("role", "user").put("content", task))
        when (p) {
            "" -> "no key"
            "anthropic" -> loopAnthropic(pr.key(p), pr.model(p), sys, hist, JSONArray().put(webTool()), null, 5)
            else -> loopOpenAi(url(p), pr.key(p), pr.model(p), sys, hist, Web.schema, { n, i -> Web.run(n, i) }, 5)
        }
    } catch (e: Exception) { "research failed: ${e.message}" }

    /** Screenshot dekhkar sawal ka jawab (Claude ya Gemini). */
    fun vision(pr: Prefs, b64: String, question: String): String = try {
        val p = pr.provider()
        val prompt = "Ye phone ki screen ka screenshot hai. User ka sawal: $question. Screen par jo dikh raha hai uske aadhaar par chhota jawab do, aur tap karne layak buttons ke naam batao."
        when (p) {
            "anthropic" -> {
                val content = JSONArray()
                    .put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", b64)))
                    .put(JSONObject().put("type", "text").put("text", prompt))
                val r = post(ANTHROPIC, mapOf("x-api-key" to pr.key(p), "anthropic-version" to "2023-06-01"),
                    JSONObject().put("model", pr.model(p)).put("max_tokens", 500)
                        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content))))
                textOf(r.getJSONArray("content"))
            }
            "gemini" -> {
                val content = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", prompt))
                    .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64")))
                val r = post(GEMINI, mapOf("Authorization" to "Bearer ${pr.key(p)}"),
                    JSONObject().put("model", pr.model(p)).put("max_tokens", 500)
                        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content))))
                r.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
            }
            else -> "Screen dekhne ke liye Gemini ya Claude ki key chahiye."
        }
    } catch (e: Exception) { "vision failed: ${e.message}" }
}
