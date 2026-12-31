package de.sampanzee.saalplan

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File

private fun Activity.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

private fun insets(v: android.view.View, pad: Int) = v.setOnApplyWindowInsetsListener { x, i ->
    val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
    x.setPadding(b.left + pad, b.top + pad, b.right + pad, b.bottom + pad)
    i
}

class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var status: TextView
    private lateinit var url: EditText
    private lateinit var name: EditText
    private lateinit var battery: Button
    private val store by lazy { Store(this) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun text(t: String, size: Float, top: Int = 0) = TextView(this).apply { text = t; textSize = size; setPadding(0, dp(top), 0, dp(4)) }.also { box.addView(it) }
        fun field(label: String, value: String, hintText: String, type: Int): EditText {
            text(label, 15f, 16)
            return EditText(this).apply { setText(value); hint = hintText; inputType = type; isSingleLine = true }.also { box.addView(it, MATCH_PARENT, WRAP_CONTENT) }
        }
        fun button(t: String, f: (Button) -> Unit) = Button(this).apply { text = t; isAllCaps = false; setOnClickListener { f(this) } }.also { box.addView(it, MATCH_PARENT, WRAP_CONTENT) }

        text("Saalplan", 26f)
        status = text(store.status, 16f, 8).apply { setTextIsSelectable(true) }
        url = field("1. Adresse der WebApp", store.url, "https://…", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        name = field("2. Dein Name, genau wie im Plan", store.name, "Nachname", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        text("3. Einmal anmelden, dann prüfen", 15f, 16)
        button("Anmelden") { if (save()) startActivity(Intent(this, LoginActivity::class.java)) }
        button("Jetzt prüfen") { b2 ->
            if (save()) scope.launch {
                b2.isEnabled = false
                status.text = "Plan wird gelesen, das dauert bis zu einer Minute …"
                Checker.run(applicationContext)
                Checker.schedule(applicationContext)
                show(); b2.isEnabled = true
            }
        }
        text("4. Zuverlässigkeit", 15f, 16)
        battery = button("Akku-Beschränkung aufheben") { askBattery() }
        button("Test-Benachrichtigung senden") { Notify.test(this) }
        text("Geprüft wird täglich ab 14 Uhr alle 15 Minuten, nach der endgültigen Einteilung stündlich, bis 20 Uhr.", 14f, 16)
        text("Falls etwas nicht erkannt wird", 15f, 16)
        button("Diagnose teilen (ohne Namen)") { b2 ->
            if (save()) scope.launch {
                b2.isEnabled = false
                try {
                    val d = Reader(applicationContext, store.url).diagnose()
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, d), "Diagnose teilen"))
                } catch (e: Exception) { status.text = "Diagnose nicht möglich: ${e.message}" }
                b2.isEnabled = true
            }
        }
        val scroll = ScrollView(this).apply { addView(box) }
        insets(scroll, dp(20))
        setContentView(scroll)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        Checker.schedule(this)
    }

    override fun onResume() { super.onResume(); show() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun show() {
        status.text = listOfNotNull(store.status, if (store.ready) sessionInfo(store.url) else null).joinToString("\n")
        val free = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        battery.text = if (free) "Akku-Beschränkung ist aufgehoben ✓" else "Akku-Beschränkung aufheben"
        battery.isEnabled = !free
    }

    private fun save(): Boolean {
        var u = url.text.toString().trim()
        if (u.isNotEmpty() && !u.contains("://")) u = "https://$u"
        val host = Uri.parse(u).host
        val n = name.text.toString().trim()
        if (!u.startsWith("https://") || host.isNullOrEmpty() || n.isEmpty()) {
            Toast.makeText(this, "Bitte Adresse und Namen eintragen.", Toast.LENGTH_LONG).show()
            return false
        }
        store.url = "https://$host"; store.name = n
        url.setText(store.url)
        return true
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() = startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
}

/** Zeigt die WebApp selbst; die Anmeldung bleibt in dieser App gespeichert. */
class LoginActivity : Activity() {
    private lateinit var web: WebView
    private val errors = mutableListOf<String>()
    private var seen = 0

    /** Sobald Namen im Plan stehen, ist die Anmeldung gelungen. */
    private val watch = object : Runnable {
        private val js by lazy { assets.open("reader.js").bufferedReader().use { it.readText() } }
        override fun run() {
            if (isDestroyed || isFinishing) return
            web.evaluateJavascript(js) { r ->
                if (isDestroyed || isFinishing) return@evaluateJavascript
                val ok = runCatching {
                    val s = JSONObject(JSONTokener(r).nextValue() as String).getJSONArray("sections")
                    (0 until s.length()).any { i -> s.getJSONObject(i).getJSONArray("cells").let { c -> (0 until c.length()).any { k -> c.getJSONObject(k).getJSONArray("names").length() > 0 } } }
                }.getOrDefault(false)
                seen = if (ok) seen + 1 else 0
                if (seen >= 2) {
                    CookieManager.getInstance().flush()
                    Toast.makeText(this@LoginActivity, "Angemeldet. Plan wird geprüft …", Toast.LENGTH_LONG).show()
                    Checker.enqueue(applicationContext)
                    finish()
                } else web.postDelayed(this, 1_500)
            }
        }
    }

    /** Mailadressen, Codes und Schluessel gehoeren nicht in den Bericht. */
    private fun clean(s: String) = s.take(400).replace(Regex("\\S+@\\S+"), "[Mail]").replace(Regex("[A-Za-z0-9_-]{20,}"), "[…]").replace(Regex("\\d{4,}"), "[Zahl]")

    private fun report(b: Button) {
        b.isEnabled = false
        web.evaluateJavascript(assets.open("report.js").bufferedReader().use { it.readText() }, null)
        web.postDelayed({
            web.evaluateJavascript("window.__saalplanReport||''") { r ->
                b.isEnabled = true
                val code = runCatching { JSONTokener(r).nextValue() as? String }.getOrNull().orEmpty()
                val ver = WebView.getCurrentWebViewPackage()?.versionName
                val text = "WebView $ver, Passkey-Funktion: ${WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)}\nFehler:\n" + errors.joinToString("\n") + "\n\n" + code
                // Als Datei, weil der Text fuer eine Nachricht zu lang ist.
                val dir = File(cacheDir, "bericht").apply { mkdirs() }
                val f = File(dir, "saalplan-bericht.txt").apply { writeText(text) }
                val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri("", uri) }, "Bericht teilen"))
            }
        }, 6000)
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(Button(this).apply { text = "Neu laden (Passkey erneut abfragen)"; isAllCaps = false; setOnClickListener { web.reload() } }, MATCH_PARENT, WRAP_CONTENT)
        box.addView(Button(this).apply { text = "Fehler? Bericht teilen"; isAllCaps = false; setOnClickListener { report(this) } }, MATCH_PARENT, WRAP_CONTENT)
        web = WebView(this)
        setupWeb(web)
        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR && errors.size < 20)
                    errors += clean(m.message()) + " @" + m.sourceId().substringBefore('?').substringBefore('#') + ":" + m.lineNumber()
                return true
            }
        }
        web.webViewClient = OwnSite(Store(this).url)
        box.addView(web, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        insets(box, 0)
        setContentView(box)
        if (!Store(this).ready) { finish(); return }
        web.loadUrl(Store(this).url + "/tagesplan/")
        web.postDelayed(watch, 2_000)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (web.canGoBack()) web.goBack() else finish() }
    override fun onPause() { CookieManager.getInstance().flush(); super.onPause() }
    override fun onDestroy() { web.removeCallbacks(watch); web.destroy(); super.onDestroy() }
}
