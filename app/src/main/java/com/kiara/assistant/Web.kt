package com.kiara.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Bina key ke chalne wale internet tools: mausam (Open-Meteo) aur jaankari (Wikipedia). Worker thread par chalao. */
object Web {
    private fun s(d: String) = JSONObject().put("type", "string").put("description", d)
    private fun tool(n: String, d: String, p: JSONObject, r: List<String>) =
        JSONObject().put("name", n).put("description", d)
            .put("input_schema", JSONObject().put("type", "object").put("properties", p).put("required", JSONArray(r)))

    val schema: JSONArray = JSONArray()
        .put(tool("weather", "Kisi shehar ka abhi ka aur aaj ka mausam (temperature, humidity, hawa, baarish ka chance).",
            JSONObject().put("city", s("shehar ka naam, English mein, jaise Patna")), listOf("city")))
        .put(tool("wiki", "Wikipedia se kisi vyakti, jagah, cheez ya vishay ki pakki jaankari. Facts ke liye andaaza mat lagao, ye use karo.",
            JSONObject().put("query", s("kya dhundhna hai")).put("lang", s("en ya hi")), listOf("query")))

    private fun enc(x: String) = URLEncoder.encode(x, "UTF-8")

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 15000
        c.setRequestProperty("User-Agent", "Kiara/2.0 (Android assistant)")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    fun run(name: String, i: JSONObject): String = try {
        when (name) {
            "weather" -> weather(i.getString("city"))
            "wiki" -> wiki(i.getString("query"), i.optString("lang", "en"))
            else -> "unknown tool"
        }
    } catch (e: Exception) { "internet error: ${e.message}" }

    private fun weather(city: String): String {
        val g = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=1&name=" + enc(city)))
        val r = g.optJSONArray("results") ?: return "city not found"
        val c = r.getJSONObject(0)
        val w = JSONObject(get(
            "https://api.open-meteo.com/v1/forecast?latitude=${c.getDouble("latitude")}&longitude=${c.getDouble("longitude")}" +
            "&current=temperature_2m,relative_humidity_2m,wind_speed_10m,weather_code" +
            "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=1"
        ))
        val cur = w.getJSONObject("current"); val d = w.getJSONObject("daily")
        return "${c.getString("name")}: abhi ${cur.getDouble("temperature_2m")}°C, humidity ${cur.getInt("relative_humidity_2m")}%, " +
            "hawa ${cur.getDouble("wind_speed_10m")} km/h, WMO weather code ${cur.getInt("weather_code")}. " +
            "Aaj max ${d.getJSONArray("temperature_2m_max").getDouble(0)}°C, min ${d.getJSONArray("temperature_2m_min").getDouble(0)}°C, " +
            "baarish ka chance ${d.getJSONArray("precipitation_probability_max").optInt(0)}%."
    }

    private fun wiki(q: String, lang: String): String {
        val l = if (lang.matches(Regex("[a-z]{2,3}"))) lang else "en"
        val s = JSONObject(get("https://$l.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=1&srsearch=" + enc(q)))
        val hits = s.getJSONObject("query").getJSONArray("search")
        if (hits.length() == 0) return "kuch nahi mila"
        val title = hits.getJSONObject(0).getString("title")
        val sm = JSONObject(get("https://$l.wikipedia.org/api/rest_v1/page/summary/" + enc(title).replace("+", "%20")))
        return title + ": " + sm.optString("extract").take(900)
    }
}
