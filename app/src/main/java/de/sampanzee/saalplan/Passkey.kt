package de.sampanzee.saalplan

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.util.Base64

/** Datenformate eines Passkeys (WebAuthn), ohne Android. */
object Passkey {
    fun b64(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    fun unb64(s: String): ByteArray = Base64.getUrlDecoder().decode(s.trimEnd('='))
    fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)

    /** Eine Seite darf nur Schluessel fuer sich selbst oder ihre uebergeordnete Adresse verlangen. */
    fun rpAllowed(rpId: String, host: String) = rpId.isNotEmpty() && (rpId == host || (rpId.contains('.') && host.endsWith(".$rpId")))

    fun clientData(type: String, challenge: String, origin: String): ByteArray =
        "{\"type\":\"$type\",\"challenge\":\"${b64(unb64(challenge))}\",\"origin\":\"$origin\",\"crossOrigin\":false}".toByteArray()

    /** "Anwesend" gilt immer, weil jeder Aufruf eine Handlung voraussetzt; "geprueft" nur nach Fingerabdruck oder PIN. */
    fun flags(verified: Boolean, withKey: Boolean) = (0x01 or (if (verified) 0x04 else 0) or (if (withKey) 0x40 else 0)).toByte()

    fun authData(rpId: String, verified: Boolean): ByteArray = sha256(rpId.toByteArray()) + flags(verified, false) + ByteArray(4)

    private fun fixed(n: BigInteger): ByteArray {
        val b = n.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else it }
        return ByteArray(32 - b.size) + b
    }

    fun registrationData(rpId: String, verified: Boolean, credId: ByteArray, key: ECPublicKey): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(sha256(rpId.toByteArray())); o.write(flags(verified, true).toInt()); o.write(ByteArray(4))
        o.write(ByteArray(16)) // Keine Geraetekennung
        o.write(ByteBuffer.allocate(2).putShort(credId.size.toShort()).array()); o.write(credId)
        o.write(byteArrayOf(0xA5.toByte(), 0x01, 0x02, 0x03, 0x26, 0x20, 0x01, 0x21, 0x58, 0x20)); o.write(fixed(key.w.affineX))
        o.write(byteArrayOf(0x22, 0x58, 0x20)); o.write(fixed(key.w.affineY))
        return o.toByteArray()
    }

    fun attestation(authData: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        fun text(s: String) { o.write(0x60 or s.length); o.write(s.toByteArray()) }
        o.write(0xA3); text("fmt"); text("none"); text("attStmt"); o.write(0xA0); text("authData")
        if (authData.size < 256) { o.write(0x58); o.write(authData.size) } else { o.write(0x59); o.write(authData.size shr 8); o.write(authData.size and 0xFF) }
        o.write(authData)
        return o.toByteArray()
    }
}
