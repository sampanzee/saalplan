package de.sampanzee.saalplan

import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec

class PasskeyTest {
    @Test fun aufbau() {
        val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().public as ECPublicKey
        val id = ByteArray(32) { it.toByte() }
        val d = Passkey.registrationData("example.org", true, id, key)
        assertEquals(37 + 16 + 2 + 32 + 77, d.size)
        assertEquals(0x45, d[32].toInt())
        assertEquals(32, d[54].toInt())
        val a = Passkey.attestation(d)
        assertArrayEquals(d, a.copyOfRange(a.size - d.size, a.size))
        assertEquals(d.size, a[a.size - d.size - 1].toInt() and 0xFF)
    }
    @Test fun ehrlicheAngaben() {
        assertEquals(0x01, Passkey.authData("example.org", false)[32].toInt()) // nur getippt
        assertEquals(0x05, Passkey.authData("example.org", true)[32].toInt())  // Fingerabdruck
        assertEquals(37, Passkey.authData("example.org", false).size)
    }
    @Test fun adressen() {
        assertTrue(Passkey.rpAllowed("example.org", "example.org"))
        assertTrue(Passkey.rpAllowed("example.org", "app.example.org"))
        assertFalse(Passkey.rpAllowed("org", "example.org"))
        assertFalse(Passkey.rpAllowed("example.org", "badexample.org"))
    }
    @Test fun clientData() = assertEquals("{\"type\":\"webauthn.get\",\"challenge\":\"AQID\",\"origin\":\"https://example.org\",\"crossOrigin\":false}",
        String(Passkey.clientData("webauthn.get", "AQID", "https://example.org")))
}
