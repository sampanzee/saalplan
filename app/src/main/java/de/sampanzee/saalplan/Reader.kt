package de.sampanzee.saalplan

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.CookieManagerCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.coroutines.resume

/** Nur die eingetragene Seite bleibt in der App, alles andere oeffnet der normale Browser. */
class OwnSite(url: String) : WebViewClient() {
    private val host = Uri.parse(url).host
    override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean {
        if (r.url.scheme == "https" && r.url.host == host) return false
        if (r.hasGesture()) runCatching { view.context.startActivity(Intent(Intent.ACTION_VIEW, r.url)) }
        return true
    }
}

/** Ablauf der Sitzung laut Cookie, ohne Namen oder Inhalt; null, wenn unbekannt. */
fun sessionInfo(url: String): String? = runCatching {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO)) return null
    val all = CookieManagerCompat.getCookieInfo(CookieManager.getInstance(), url.trimEnd('/') + "/api/v1/")
    if (all.isEmpty()) return null
    val ends = all.mapNotNull { c -> Regex("(?i);\\s*expires=([^;]+)").find(c)?.groupValues?.get(1)?.trim() }
        .mapNotNull { runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME) }.getOrNull() }
    val end = ends.minOrNull() ?: return "Anmeldung: ohne festes Ablaufdatum"
    "Anmeldung gültig bis " + end.withZoneSameInstant(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM. HH:mm"))
}.getOrNull()

class LoginNeeded : Exception("Anmeldung abgelaufen. Bitte „Anmelden“ öffnen und mit dem Passkey bestätigen.")
class ReadProblem(m: String) : Exception(m)

@SuppressLint("SetJavaScriptEnabled")
fun setupWeb(w: WebView) {
    w.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    }
    CookieManager.getInstance().setAcceptCookie(true)
    w.webChromeClient = WebChromeClient()
    // Echte Passkeys ueber den Passwortmanager des Handys. Der fragt selbst nach, ob er dieser App traut.
    if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION))
        WebSettingsCompat.setWebAuthenticationSupport(w.settings, WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER)
}

/** Oeffnet den Tagesplan unsichtbar mit der gespeicherten Anmeldung und liest die Tage aus. */
class Reader(private val ctx: Context, private val baseUrl: String, private val presence: Presence? = null) {
    private fun asset(n: String) = ctx.assets.open(n).bufferedReader().use { it.readText() }
    private val js = asset("reader.js")

    private suspend fun WebView.eval(code: String): String = suspendCancellableCoroutine { c ->
        evaluateJavascript(code) { r -> if (c.isActive) c.resume(runCatching { JSONTokener(r).nextValue() as? String }.getOrNull() ?: "") }
    }

    private fun parse(raw: String): JSONObject? = if (raw.isEmpty()) null else runCatching { JSONObject(raw) }.getOrNull()

    private fun toDay(o: JSONObject): DayPlan? {
        val date = Plan.parseDate(o.optString("date")) ?: return null
        val n = o.getJSONArray("notes"); val s = o.getJSONArray("sections")
        return DayPlan(date, (0 until n.length()).map { n.getString(it) }, (0 until s.length()).map { i ->
            val x = s.getJSONObject(i); val c = x.getJSONArray("cells")
            Section(x.getString("name"), (0 until c.length()).map { k ->
                val y = c.getJSONObject(k); val a = y.getJSONArray("names")
                Cell(y.getString("title"), (0 until a.length()).map { a.getString(it) })
            })
        })
    }

    /** Wartet, bis sich der Inhalt nicht mehr aendert. */
    private suspend fun WebView.settled(minMs: Long, notDate: LocalDate? = null): JSONObject? {
        val t0 = System.currentTimeMillis()
        var last = ""; var same = 0; var best: JSONObject? = null
        while (System.currentTimeMillis() - t0 < 30_000) {
            delay(600)
            val raw = eval(js)
            same = if (raw == last) same + 1 else 0
            last = raw
            val o = parse(raw) ?: continue
            best = o
            val age = System.currentTimeMillis() - t0
            val d = Plan.parseDate(o.optString("date"))
            if (notDate != null && d == notDate) { if (age > 5_000) return null else continue }
            if (d == null || o.getJSONArray("sections").length() == 0) continue
            val names = toDay(o)?.hasNames == true
            if (!names && age > 3_000 && o.optBoolean("login")) return o
            if (same >= 3 && age >= (if (names) minMs else minMs * 2)) return o
        }
        return if (notDate == null) best else null
    }

    private suspend fun <T> withPage(block: suspend (WebView) -> T): T = withContext(Dispatchers.Main) {
        val w = WebView(ctx)
        try {
            setupWeb(w)
            // Ohne Fenster zeichnet Android keine Bilder; die Seite soll trotzdem weiterlaufen.
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
                WebViewCompat.addDocumentStartJavaScript(w,
                    "window.requestAnimationFrame=function(f){return setTimeout(function(){f(performance.now())},16)};window.cancelAnimationFrame=function(i){clearTimeout(i)};" +
                    // Niemand kann hier den Finger auflegen: Anfrage nur vermerken und ablehnen, statt ein Fenster zu oeffnen.
                    (if (presence != null) "" else "if(navigator.credentials)navigator.credentials.get=function(){window.__saalplanLogin=true;return Promise.reject(new DOMException('Hintergrund','NotAllowedError'))};"), setOf("*"))
            if (presence != null) {
                val s = Store(ctx)
                attachPasskey(w, s) { op, needsVerified, answer ->
                    if (needsVerified) s.needsFinger = true
                    answer(if (op == "get" && !needsVerified && presence.take()) Approval.TAPPED else null)
                }
            }
            w.webViewClient = OwnSite(baseUrl)
            w.measure(View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY))
            w.layout(0, 0, 1200, 2400)
            w.onResume()
            w.loadUrl(baseUrl.trimEnd('/') + "/tagesplan/")
            block(w)
        } finally {
            CookieManager.getInstance().flush()
            w.stopLoading()
            w.destroy()
        }
    }

    private suspend fun WebView.step(action: String) = eval(asset("step.js").replace("ACTION", action))

    suspend fun read(today: LocalDate, until: LocalDate): List<DayPlan> = withTimeoutOrNull(150_000) {
        withPage { w ->
            var o = w.settled(6_000) ?: throw ReadProblem("Seite nicht erreichbar.")
            if (presence?.used == true && toDay(o)?.hasNames != true) {
                // Angemeldet, aber die Seite hatte ihre erste Abfrage schon verworfen.
                w.reload()
                delay(1_000)
                o = w.settled(6_000) ?: throw ReadProblem("Seite nicht erreichbar.")
            }
            var day = toDay(o)
            if (day == null || day.sections.isEmpty()) {
                if (o.optBoolean("login")) throw LoginNeeded()
                throw ReadProblem("Tagesplan nicht gefunden (Adresse prüfen oder Diagnose teilen).")
            }
            var login = o.optBoolean("login")
            var back = 0
            while (day!!.date.isAfter(today) && back++ < 10) {
                w.step("prev")
                o = w.settled(1_500, day.date) ?: break
                day = toDay(o) ?: break
            }
            val out = mutableListOf<DayPlan>()
            var n = 0
            while (day != null && n++ < 12) {
                if (!day.date.isBefore(today)) out += day
                if (!day.date.isBefore(until)) break
                w.step("next")
                o = w.settled(1_500, day.date) ?: break
                login = login || o.optBoolean("login")
                day = toDay(o)
            }
            if (out.none { it.hasNames }) {
                if (login) throw LoginNeeded()
                throw ReadProblem("Der Plan enthält keine Namen.")
            }
            out
        }
    } ?: throw ReadProblem("Seite hat zu lange gebraucht.")

    suspend fun diagnose(): String = withPage { w -> w.settled(6_000); w.eval(asset("diagnose.js")) }
}
