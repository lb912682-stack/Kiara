package com.kiara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Ai {
    private const val MODEL = "claude-sonnet-5-5"
    private const val WEB_TYPE = "web_search_20250305"

    private fun system(name: String) =
        "Tum $name ho, ek pyaari, narm aur meethi awaaz wali voice assistant jo user ke Android phone ko tools se chala sakti hai, " +
        "internet par search kar sakti hai, screen dekh sakti hai aur user ko yaad rakhti hai. " +
        "Agar user Hindi ya Hinglish mein bole to jawab shuddh Devanagari (हिन्दी) mein do; English mein bole to English mein. " +
        "Jawab bahut chhota rakho (1 se 3 vaakya) kyunki ise bolkar sunaya jayega. Koi markdown, bullet ya emoji mat use karo. " +
        "Ek command mein kai kaam ho to sab kaam tools se ek ke baad ek khud karo. Bade research ke liye delegate tool se kai sub-agents ek saath bhejo. " +
        "Screen par kuch karna ho to pehle read_screen (ya look_at_screen) se dekho, phir tap ya type_text karo. " +
        "SMS bhejne ya call kaatne se pehle user se ek baar chhota sa poochho aur 'haan' milne par hi karo. " +
        "Kaam hone ke baad ek chhoti line mein batao ki kya kiya. Agar tool fail ho to sach batao, jhooth mat bolo. " +
        "User ki zaroori baat (naam, pasand, rishte, routine) bataye to remember tool se yaad rakho."

    private fun webTool() = JSONObject().put("type", WEB_TYPE).put("name", "web_search").put("max_uses", 3)

    private fun hasWeb(t: JSONArray) = (0 until t.length()).any { t.getJSONObject(it).optString("type") == WEB_TYPE }
    private fun withoutWeb(t: JSONArray): JSONArray {
        val r = JSONArray()
        for (k in 0 until t.length()) if (t.getJSONObject(k).optString("type") != WEB_TYPE) r.put(t.getJSONObject(k))
        return r
    }

    private fun post(key: String, body: JSONObject): JSONObject {
        val c = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 15000
        c.readTimeout = 90000
        c.doOutput = true
        c.setRequestProperty("content-type", "application/json")
        c.setRequestProperty("x-api-key", key)
        c.setRequestProperty("anthropic-version", "2023-06-01")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else c.errorStream).bufferedReader().use { it.readText() }
        if (code !in 200..299) error("HTTP $code")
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

    /** Tool-use loop: AI tool maangta hai, hum chalate hain, result wapas dete hain, jab tak jawab na aa jaye. */
    private fun loop(
        key: String, system: String, start: JSONArray, tools0: JSONArray,
        run: ((String, JSONObject) -> String)?, maxSteps: Int
    ): String {
        val msgs = JSONArray(start.toString())
        var tools = tools0
        for (step in 0 until maxSteps) {
            fun req() = JSONObject().put("model", MODEL).put("max_tokens", 800).put("system", system)
                .put("messages", msgs).apply { if (tools.length() > 0) put("tools", tools) }
            val resp = try { post(key, req()) } catch (e: Exception) {
                if (hasWeb(tools)) { tools = withoutWeb(tools); post(key, req()) } else throw e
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

    fun agent(
        key: String, name: String, history: JSONArray, memory: String, schema: JSONArray,
        run: (String, JSONObject) -> String
    ): Result<String> = runCatching {
        val tools = JSONArray(schema.toString()).put(webTool())
        loop(key, system(name) + memory, history, tools, run, 10)
    }

    /** Sub-agent: sirf web search se ek chhota research karta hai (delegate tool ke liye). */
    fun research(key: String, task: String): String = try {
        loop(
            key, "Tum ek research sub-agent ho. Web search se tathya dhundo aur 3 se 5 chhote vaakyon mein saaf jawab do, user ki bhasha mein.",
            JSONArray().put(JSONObject().put("role", "user").put("content", task)),
            JSONArray().put(webTool()), null, 5
        )
    } catch (e: Exception) { "research failed: ${e.message}" }

    /** Screenshot dekhkar sawal ka jawab. */
    fun vision(key: String, b64: String, question: String): String = try {
        val content = JSONArray()
            .put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", b64)))
            .put(JSONObject().put("type", "text").put("text", "Ye phone ki screen ka screenshot hai. User ka sawal: $question. Screen par jo dikh raha hai uske aadhaar par chhota jawab do, aur tap karne layak buttons ke naam batao."))
        val resp = post(key, JSONObject().put("model", MODEL).put("max_tokens", 500)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content))))
        textOf(resp.getJSONArray("content"))
    } catch (e: Exception) { "vision failed: ${e.message}" }
}
