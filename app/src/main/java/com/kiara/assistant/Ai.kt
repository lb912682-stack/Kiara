package com.kiara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Teen AI: Claude (paid), Gemini (free), Groq (free). Teeno tool-use se phone chala sakte hain. */
class AiErr(val code: Int, val msg: String) : Exception("HTTP $code $msg")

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

    private fun errMsg(t: String): String = try {
        val j = if (t.trim().startsWith("[")) JSONArray(t).getJSONObject(0) else JSONObject(t)
        val e = j.opt("error")
        (if (e is JSONObject) e.optString("message") else j.toString()).take(160)
    } catch (x: Exception) { t.take(160) }

    private fun post(url: String, headers: Map<String, String>, body: JSONObject): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 90000; c.doOutput = true
        c.setRequestProperty("content-type", "application/json")
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else c.errorStream).bufferedReader().use { it.readText() }
        if (code !in 200..299) throw AiErr(code, errMsg(txt))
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

    // ---------- Gemini / Groq (OpenAI-style, streaming) ----------
    private class Acc(var id: String = "", var name: String = "", val args: StringBuilder = StringBuilder())

    /** Jawab tukdon mein aata hai; har tukda onText ko milta hai taaki bolna turant shuru ho. */
    private fun postStream(url: String, hdr: Map<String, String>, body: JSONObject, onText: (String) -> Unit): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 90000; c.doOutput = true
        c.setRequestProperty("content-type", "application/json")
        hdr.forEach { (k, v) -> c.setRequestProperty(k, v) }
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        if (code !in 200..299) {
            val txt = c.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
            throw AiErr(code, errMsg(txt))
        }
        val content = StringBuilder()
        val accs = ArrayList<Acc>()
        val byIdx = HashMap<Int, Acc>()
        c.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
            while (true) {
                val line = r.readLine() ?: break
                if (!line.startsWith("data:")) continue
                val d = line.removePrefix("data:").trim()
                if (d == "[DONE]") break
                if (d.isEmpty()) continue
                val j = try { JSONObject(d) } catch (e: Exception) { continue }
                val ch = j.optJSONArray("choices")?.optJSONObject(0) ?: continue
                val delta = ch.optJSONObject("delta") ?: continue
                if (!delta.isNull("content")) {
                    val t = delta.optString("content", "")
                    if (t.isNotEmpty()) { content.append(t); onText(t) }
                }
                val tcs = delta.optJSONArray("tool_calls")
                if (tcs != null) for (k in 0 until tcs.length()) {
                    val t = tcs.getJSONObject(k)
                    val f = t.optJSONObject("function")
                    val id = t.optString("id", "")
                    val nm = f?.optString("name", "") ?: ""
                    val ag = f?.optString("arguments", "") ?: ""
                    val acc: Acc = if (nm.isNotBlank()) Acc().also { accs.add(it); if (t.has("index")) byIdx[t.getInt("index")] = it }
                    else (if (t.has("index")) byIdx[t.getInt("index")] else null) ?: accs.lastOrNull() ?: Acc().also { accs.add(it) }
                    if (id.isNotBlank()) acc.id = id
                    if (nm.isNotBlank()) acc.name = nm
                    acc.args.append(ag)
                }
            }
        }
        val msg = JSONObject().put("role", "assistant")
        msg.put("content", if (content.isEmpty()) JSONObject.NULL else content.toString())
        if (accs.isNotEmpty()) {
            val arr = JSONArray()
            accs.forEachIndexed { i, a ->
                if (a.id.isBlank()) a.id = "call_$i"
                arr.put(JSONObject().put("id", a.id).put("type", "function")
                    .put("function", JSONObject().put("name", a.name).put("arguments", a.args.toString().ifBlank { "{}" })))
            }
            msg.put("tool_calls", arr)
        }
        return msg
    }

    private fun loopOpenAi(
        url: String, key: String, model: String, system: String, history: JSONArray, schema: JSONArray,
        run: ((String, JSONObject) -> String)?, maxSteps: Int, onText: ((String) -> Unit)? = null
    ): String {
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        for (i in 0 until history.length()) msgs.put(history.getJSONObject(i))
        val tools = JSONArray()
        for (i in 0 until schema.length()) {
            val t = schema.getJSONObject(i)
            if (t.has("input_schema")) {
                val fn = JSONObject().put("name", t.getString("name")).put("description", t.getString("description"))
                val ps = JSONObject(t.getJSONObject("input_schema").toString())
                if ((ps.optJSONObject("properties")?.length() ?: 0) > 0) {
                    if ((ps.optJSONArray("required")?.length() ?: 0) == 0) ps.remove("required")
                    fn.put("parameters", ps)
                }
                tools.put(JSONObject().put("type", "function").put("function", fn))
            }
        }
        val hdr = mapOf("Authorization" to "Bearer $key")
        var useTools = tools.length() > 0 && run != null
        for (step in 0 until maxSteps) {
            val body = JSONObject().put("model", model).put("messages", msgs).put("max_tokens", 800)
            if (useTools) body.put("tools", tools)
            if (onText != null) body.put("stream", true)
            fun call(): JSONObject =
                if (onText != null) postStream(url, hdr, body, onText)
                else post(url, hdr, body).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            val msg = try { call() } catch (e: Exception) {
                if (useTools && step == 0 && e is AiErr && e.code == 400) { useTools = false; body.remove("tools"); call() } else throw e
            }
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
    private fun models(pr: Prefs, p: String): List<String> {
        val extra = when (p) {
            "gemini" -> listOf("gemini-flash-latest", "gemini-2.5-flash", "gemini-2.0-flash", "gemini-2.5-flash-lite")
            "groq" -> listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant", "openai/gpt-oss-120b")
            else -> listOf("claude-sonnet-5-5", "claude-haiku-5-5")
        }
        return (listOf(pr.get("m_ok_$p"), pr.model(p)) + extra).filter { it.isNotBlank() }.distinct()
    }

    private fun label(p: String) = when (p) { "gemini" -> "Gemini"; "groq" -> "Groq"; else -> "Claude" }

    // ---- model khud dhundhna: provider se maango ki kaun se model maujood hain ----
    private fun getJson(url: String, key: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 20000
        c.setRequestProperty("Authorization", "Bearer $key")
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else c.errorStream).bufferedReader().use { it.readText() }
        if (code !in 200..299) throw AiErr(code, errMsg(txt))
        return JSONObject(txt)
    }

    private fun rankGemini(ids: List<String>): List<String> {
        val re = Regex("^gemini-([0-9]+(?:\\.[0-9]+)?)-flash(-lite)?$")
        val ranked = ids.mapNotNull { id -> re.find(id)?.let { m -> Triple(id, m.groupValues[1].toDouble(), m.groupValues[2].isEmpty()) } }
            .sortedWith(compareByDescending<Triple<String, Double, Boolean>> { it.second }.thenByDescending { it.third })
            .map { it.first }
        return ranked.take(5)
    }

    private fun rankGroq(ids: List<String>): List<String> {
        val bad = Regex("whisper|guard|tts|orpheus|playai|embed|safeguard|compound", RegexOption.IGNORE_CASE)
        val ok = ids.filter { !bad.containsMatchIn(it) }
        val pref = listOf("llama-3.3-70b", "gpt-oss-120b", "llama-4", "qwen", "kimi", "llama-3.1-8b", "gpt-oss-20b")
        val ranked = pref.flatMap { k -> ok.filter { it.contains(k) } }.distinct()
        return (ranked + ok).distinct().take(6)
    }

    private fun discover(pr: Prefs, p: String): List<String> = try {
        if (p == "anthropic") emptyList() else {
            val base = if (p == "gemini") "https://generativelanguage.googleapis.com/v1beta/openai/models" else "https://api.groq.com/openai/v1/models"
            val data = getJson(base, pr.key(p)).getJSONArray("data")
            val ids = (0 until data.length()).map { data.getJSONObject(it).getString("id").removePrefix("models/") }
            if (p == "gemini") rankGemini(ids) else rankGroq(ids)
        }
    } catch (e: Exception) { emptyList() }

    /** Pehle jaane-pehchane model, phir (zarurat padne par) provider ki asli list se. */
    private fun candidates(pr: Prefs, p: String): Sequence<String> {
        val st = models(pr, p)
        return sequence { yieldAll(st); yieldAll(discover(pr, p).filter { it !in st }) }
    }

    /**
     * Smart routing: halki baat (light) Groq se (tez), tools wale kaam Gemini se. Na chale to dusra model/provider.
     * onText: jawab ke tukde, taaki Kiara pehla vaakya milte hi bolna shuru kar de.
     */
    fun agent(
        pr: Prefs, name: String, history: JSONArray, memory: String, schema: JSONArray, light: Boolean,
        onText: (String) -> Unit, run: (String, JSONObject) -> String
    ): Result<String> = runCatching {
        val provs = pr.providers(light && pr.flag("route"))
        if (provs.isEmpty()) error("API key नहीं है")
        val sys = system(name) + now() + memory
        val errs = ArrayList<String>()
        for (p in provs) {
            for (m in candidates(pr, p)) {
                try {
                    val out = if (p == "anthropic")
                        loopAnthropic(pr.key(p), m, sys, history, JSONArray(schema.toString()).put(webTool()), run, 10).also { onText(it) }
                    else loopOpenAi(url(p), pr.key(p), m, sys, history, schema, run, 10, onText)
                    pr.put("m_ok_$p", m)
                    return@runCatching out
                } catch (e: AiErr) {
                    errs.add("${label(p)} $m: HTTP ${e.code} ${e.msg}")
                    if (e.code == 401) break
                } catch (e: Exception) {
                    errs.add("${label(p)}: ${e.message}"); break
                }
            }
        }
        throw IllegalStateException(errs.takeLast(4).joinToString("\n"))
    }

    /** Ek chhoti jaanch: har key ke saath ek line bhejkar dekho kaun sa chal raha hai. */
    fun test(pr: Prefs): String {
        val provs = pr.providers()
        if (provs.isEmpty()) return "कोई key नहीं डाली। पहले Gemini या Groq की key डालिए।"
        val hist = JSONArray().put(JSONObject().put("role", "user").put("content", "Say OK"))
        val sb = StringBuilder()
        for (p in provs) {
            var good: String? = null
            var last = ""
            for (m in candidates(pr, p)) {
                try {
                    if (p == "anthropic") loopAnthropic(pr.key(p), m, "Reply OK", hist, JSONArray(), null, 1)
                    else loopOpenAi(url(p), pr.key(p), m, "Reply OK", hist, JSONArray(), null, 1)
                    good = m; pr.put("m_ok_$p", m); break
                } catch (e: AiErr) {
                    last = "HTTP ${e.code} ${e.msg}"
                    if (e.code == 401) break
                } catch (e: Exception) { last = e.message ?: "error"; break }
            }
            sb.append(label(p)).append(": ").append(if (good != null) "✅ चल रहा है ($good)" else "❌ $last").append("\n\n")
        }
        return sb.toString().trim()
    }

    /** Error ko chhote Hindi vaakya mein samjhao (bolne ke liye). */
    fun explain(m: String): String {
        val s = m.lowercase()
        return when {
            "credit" in s || "billing" in s -> "Claude में credit नहीं है।"
            "401" in s || "api key not valid" in s || "invalid api key" in s || "unauthorized" in s -> "API key सही नहीं लग रही। Settings में दोबारा डालिए।"
            "429" in s || "quota" in s || "rate limit" in s || "rate_limit" in s || "exhausted" in s -> "free limit खत्म है या अभी शून्य है। थोड़ी देर बाद या दूसरी key से कोशिश कीजिए।"
            "404" in s || "model" in s -> "model का नाम नहीं मिला। Settings में model बदलिए।"
            "403" in s || "permission" in s || "region" in s -> "इस key को permission या इलाके की दिक्कत है।"
            "unable to resolve" in s || "timeout" in s || "unknownhost" in s || "failed to connect" in s -> "इंटरनेट नहीं चल रहा।"
            else -> "Settings में Test दबाकर वजह देखिए।"
        }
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
