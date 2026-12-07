package de.familienplaner.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

// Holt die Wecker für dieses Handy aus der Datenbank (settings/alplan_<person>), ohne dass die App offen ist.
// Wird bei jeder ankommenden Benachrichtigung angestoßen, z. B. „Papa hat einen Termin eingetragen“.
object AlPull {
    private const val ORIGIN = "https://johnny22061975.github.io/"
    @Volatile private var busy = false

    fun start(c: Context) {
        if (busy) return
        busy = true
        val ctx = c.applicationContext
        Thread {
            try { pull(ctx) } catch (e: Exception) {
                try { ctx.getSharedPreferences("fp", Context.MODE_PRIVATE).edit().putString("alpull_err", (e.message ?: "").take(160)).apply() } catch (x: Exception) { }
            } finally { busy = false }
        }.start()
    }

    private fun pull(c: Context) {
        val p = c.getSharedPreferences("fp", Context.MODE_PRIVATE)
        val a = JSONObject(p.getString("loc_auth", null) ?: return)
        val key = a.optString("apiKey"); val proj = a.optString("projectId"); val me = a.optString("me")
        var rt = p.getString("loc_rt", null) ?: a.optString("refreshToken")
        if (key.isEmpty() || proj.isEmpty() || me.isEmpty() || rt.isEmpty()) return
        // Anmelde-Token erneuern
        val r = JSONObject(post("https://securetoken.googleapis.com/v1/token?key=" + key,
            "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(rt, "UTF-8"), "application/x-www-form-urlencoded", emptyMap()))
        val idTok = r.getString("id_token")
        val nrt = r.optString("refresh_token"); if (nrt.isNotEmpty() && nrt != rt) { rt = nrt; p.edit().putString("loc_rt", nrt).apply() }
        val h = HashMap<String, String>(); h["Authorization"] = "Bearer " + idTok
        val appId = a.optString("appId")
        if (BuildConfig.AC_DEBUG.isNotEmpty() && appId.isNotEmpty()) {
            try {
                val ac = JSONObject(post("https://firebaseappcheck.googleapis.com/v1/projects/" + proj + "/apps/" + appId + ":exchangeDebugToken?key=" + key,
                    JSONObject().put("debugToken", BuildConfig.AC_DEBUG).toString(), "application/json", emptyMap()))
                h["X-Firebase-AppCheck"] = ac.getString("token")
            } catch (e: Exception) { }
        }
        val doc = JSONObject(get("https://firestore.googleapis.com/v1/projects/" + proj + "/databases/(default)/documents/settings/alplan_" + me, h))
        val f = doc.optJSONObject("fields") ?: return
        val hash = f.optJSONObject("h")?.optString("stringValue") ?: ""
        val itemsTxt = f.optJSONObject("items")?.optString("stringValue") ?: return
        if (hash.isNotEmpty() && hash == p.getString("alpull_h", "")) return
        val items = JSONArray(itemsTxt)
        // Wetter-Ort und Name vom bisherigen Plan behalten
        val old = FpAlarm.plan(c)
        val plan = JSONObject().put("items", items)
        if (old.has("wx")) plan.put("wx", old.opt("wx"))
        if (old.has("me")) plan.put("me", old.opt("me"))
        FpAlarm.setPlan(c, plan.toString())
        p.edit().putString("alpull_h", hash).putLong("alpull_t", System.currentTimeMillis()).remove("alpull_err").apply()
    }

    private fun get(url: String, headers: Map<String, String>): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20000; c.readTimeout = 20000
        c.setRequestProperty("Referer", ORIGIN)
        for ((k, v) in headers) c.setRequestProperty(k, v)
        val code = c.responseCode
        val txt = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code >= 400) throw Exception("HTTP " + code + ": " + txt.take(160))
        return txt
    }

    private fun post(url: String, body: String, type: String, headers: Map<String, String>): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 20000; c.readTimeout = 20000
        c.setRequestProperty("Content-Type", type)
        c.setRequestProperty("Referer", ORIGIN)
        for ((k, v) in headers) c.setRequestProperty(k, v)
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        val txt = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code >= 400) throw Exception("HTTP " + code + ": " + txt.take(160))
        return txt
    }
}
