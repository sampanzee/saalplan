package de.sampanzee.saalplan

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

class Store(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("saalplan", Context.MODE_PRIVATE)

    var url: String
        get() = p.getString("url", "")!!
        set(v) = p.edit().putString("url", v).apply()
    var name: String
        get() = p.getString("name", "")!!
        set(v) {
            if (v != name) p.edit().putString("name", v).remove("days").remove("alerted").apply()
        }
    var status: String
        get() = p.getString("status", "Noch nicht geprüft.")!!
        set(v) = p.edit().putString("status", v).apply()
    var failures: Int
        get() = p.getInt("failures", 0)
        set(v) = p.edit().putInt("failures", v).apply()
    /** Tag, an dem zuletzt eine Stoerung gemeldet wurde. */
    var warned: String
        get() = p.getString("warned", "")!!
        set(v) = p.edit().putString("warned", v).apply()

    /** Erst nach dem ersten gelungenen Abruf werden Stoerungen gemeldet. */
    var worked: Boolean
        get() = p.getBoolean("worked", false)
        set(v) = p.edit().putBoolean("worked", v).apply()

    /** Eigener Passkey der App: Kennung und Nutzerkennung, beides nicht geheim. */
    val credId get() = p.getString("credId", "")!!
    val credUser get() = p.getString("credUser", "")!!
    val fast get() = credId.isNotEmpty() && KeyBox.exists()
    fun setPasskey(id: String, user: String) = p.edit().putString("credId", id).putString("credUser", user).putBoolean("needsFinger", false).apply()
    /** Die Seite nimmt das Tippen allein nicht an, sondern verlangt Fingerabdruck oder PIN. */
    var needsFinger: Boolean
        get() = p.getBoolean("needsFinger", false)
        set(v) = p.edit().putBoolean("needsFinger", v).apply()

    val ready get() = url.startsWith("https://") && name.isNotBlank()

    private fun strings(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getString(it) }

    var days: List<Entry>
        get() = runCatching {
            val a = JSONArray(p.getString("days", "[]"))
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val it = o.getJSONArray("items"); val le = o.getJSONArray("leads")
                Entry(
                    LocalDate.parse(o.getString("date")),
                    (0 until it.length()).map { k -> it.getJSONObject(k).let { x -> Item(x.getString("l"), x.optString("h").ifEmpty { null }, x.getBoolean("f")) } },
                    (0 until le.length()).map { k -> le.getJSONObject(k).let { x -> Lead(x.getString("h"), x.getString("k"), x.getString("b")) } },
                    strings(o.getJSONArray("own")), strings(o.getJSONArray("notes")), strings(o.getJSONArray("sent")).toSet())
            }
        }.getOrDefault(emptyList())
        set(v) {
            val a = JSONArray()
            v.forEach { e ->
                a.put(JSONObject().put("date", e.date.toString())
                    .put("items", JSONArray(e.items.map { JSONObject().put("l", it.label).put("h", it.house ?: "").put("f", it.final) }))
                    .put("leads", JSONArray(e.leads.map { JSONObject().put("h", it.house).put("k", it.koord).put("b", it.hintergrund) }))
                    .put("own", JSONArray(e.ownNotes)).put("notes", JSONArray(e.notes)).put("sent", JSONArray(e.sent.toList())))
            }
            p.edit().putString("days", a.toString()).apply()
        }

    private fun alertedAll() = runCatching { JSONObject(p.getString("alerted", "{}")!!) }.getOrDefault(JSONObject())

    fun alerted(d: LocalDate): Alerted? = alertedAll().optJSONObject(d.toString())?.let {
        // Aeltere Fassungen nannten den Einsatz "ITS"; das ist keine Aenderung im Plan.
        val sig = it.getString("sig").split("|").joinToString("|") { k -> if (k == "ITS@DKH") Plan.ITS_EARLY + "@DKH" else k }
        Alerted(sig, it.getString("label"), strings(it.getJSONArray("rel")).toSet(), strings(it.getJSONArray("sent")).toSet())
    }

    fun setAlerted(d: LocalDate, a: Alerted, today: LocalDate) {
        val o = alertedAll()
        o.keys().asSequence().toList().filter { it < today.toString() }.forEach { o.remove(it) }
        o.put(d.toString(), JSONObject().put("sig", a.signature).put("label", a.label)
            .put("rel", JSONArray(a.relevant.toList())).put("sent", JSONArray(a.sent.toList())))
        p.edit().putString("alerted", o.toString()).apply()
    }
}
