package de.sampanzee.saalplan

import android.annotation.SuppressLint
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec

/** Der eigene Passkey der App. Der private Schluessel liegt im Sicherheitsspeicher und verlaesst das Handy nie. */
object KeyBox {
    private const val ALIAS = "saalplan-passkey"
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    fun exists() = runCatching { store().containsAlias(ALIAS) }.getOrDefault(false)

    fun create(): ECPublicKey = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").run {
        initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).build())
        generateKeyPair().public as ECPublicKey
    }

    fun sign(data: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run {
        initSign(store().getKey(ALIAS, null) as PrivateKey); update(data); sign()
    }
}

/** Womit der Nutzer diese eine Anmeldung bestaetigt hat. */
enum class Approval { TAPPED, VERIFIED }

/** Ein Tippen auf "Anmelden" erlaubt genau eine Anmeldung und verfaellt nach drei Minuten. */
class Presence(private val tappedAt: Long) {
    var used = false
        private set
    fun take(): Boolean {
        if (used || System.currentTimeMillis() - tappedAt !in 0..180_000) return false
        used = true
        return true
    }
}

/**
 * Verbindet navigator.credentials der eingetragenen Seite mit dem Passkey der App.
 * approve wird vor jeder Unterschrift gefragt; ohne Bestaetigung gibt es keine.
 */
@SuppressLint("RequiresFeature")
fun attachPasskey(w: WebView, s: Store, approve: (op: String, needsVerified: Boolean, answer: (Approval?) -> Unit) -> Unit) {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
    val host = Uri.parse(s.url).host ?: return
    val origin = "https://$host"
    WebViewCompat.addWebMessageListener(w, "saalplanKey", setOf(origin)) { _, msg, source, mainFrame, reply ->
        val o = runCatching { JSONObject(msg.data ?: "") }.getOrNull() ?: return@addWebMessageListener
        val n = o.optInt("n")
        fun fail(t: String) = reply.postMessage(JSONObject().put("n", n).put("error", t).toString())
        val op = o.optString("op")
        val rp = o.optString("rpId").ifEmpty { host }
        if (!mainFrame || source.toString() != origin || !Passkey.rpAllowed(rp, host)) return@addWebMessageListener fail("Falsche Adresse")
        if (op == "get") {
            val allow = o.optJSONArray("allow") ?: JSONArray()
            val mine = (0 until allow.length()).any { allow.getString(it) == s.credId }
            if (!s.fast || (allow.length() > 0 && !mine)) return@addWebMessageListener fail("Der App-Passkey ist auf der Seite nicht registriert.")
        } else if (op != "create") return@addWebMessageListener fail("Unbekannt")
        approve(op, o.optString("uv") == "required") { a ->
            if (a == null) { fail("Nicht bestätigt"); return@approve }
            runCatching {
                val uv = a == Approval.VERIFIED
                val out = JSONObject().put("n", n)
                val client = Passkey.clientData("webauthn.$op", o.getString("challenge"), origin)
                out.put("clientDataJSON", Passkey.b64(client))
                if (op == "create") {
                    val id = ByteArray(32).also { SecureRandom().nextBytes(it) }
                    val data = Passkey.registrationData(rp, uv, id, KeyBox.create())
                    out.put("id", Passkey.b64(id)).put("attestationObject", Passkey.b64(Passkey.attestation(data)))
                    s.setPasskey(Passkey.b64(id), o.optString("userId"))
                } else {
                    val data = Passkey.authData(rp, uv)
                    out.put("id", s.credId).put("authenticatorData", Passkey.b64(data))
                        .put("signature", Passkey.b64(KeyBox.sign(data + Passkey.sha256(client)))).put("userHandle", s.credUser)
                }
                reply.postMessage(out.toString())
            }.onFailure { fail("Schlüsselfehler: ${it.message}") }
        }
    }
    WebViewCompat.addDocumentStartJavaScript(w, w.context.assets.open("passkey.js").bufferedReader().use { it.readText() }, setOf(origin))
}
