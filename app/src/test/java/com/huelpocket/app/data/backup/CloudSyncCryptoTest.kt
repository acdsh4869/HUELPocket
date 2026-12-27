package com.huelpocket.app.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.GeneralSecurityException

class CloudSyncCryptoTest {

    @Test
    fun generateAndNormalizeRecoveryCode_roundTripsAndMasks() {
        val code = CloudSyncCrypto.generateRecoveryCode()
        assertTrue("Generated code should start with HP-", code.startsWith("HP-"))
        assertEquals("Standard formatted code length should be 22", 22, code.length)

        val normalizedFromFormatted = CloudSyncCrypto.normalizeRecoveryCode(code)
        val normalizedFromMessy = CloudSyncCrypto.normalizeRecoveryCode("  ${code.lowercase().replace("-", " ")}  ")
        assertNotNull("Formatted code should normalize", normalizedFromFormatted)
        assertEquals("Messy lowercase/space input should normalize identically", normalizedFromFormatted, normalizedFromMessy)
        assertEquals("Re-formatted code should match original", code, CloudSyncCrypto.formatRecoveryCode(normalizedFromFormatted!!))

        val masked = CloudSyncCrypto.maskRecoveryCode(code)
        assertTrue("Masked code should preserve last 4 chars", masked.endsWith(code.takeLast(4)))
        assertTrue("Masked code should hide prefix body", masked.contains("••••"))

        assertNull("Too-short recovery code must be rejected", CloudSyncCrypto.normalizeRecoveryCode("HP-1234"))
    }

    @Test
    fun deriveKeys_isDeterministicAndDomainSeparated() {
        val k1 = CloudSyncCrypto.deriveKeys("HP-2345-6789-ABCD-EFGH")
        val k2 = CloudSyncCrypto.deriveKeys("23456789abcdefgh")

        assertEquals("Same canonical code should derive identical syncId", k1.syncId, k2.syncId)
        assertEquals("Same canonical code should derive identical authToken", k1.authToken, k2.authToken)
        assertEquals("syncId should be 64-char hex", 64, k1.syncId.length)
        assertEquals("authToken should be 64-char hex", 64, k1.authToken.length)
        assertEquals("AES key should be 32 bytes (256-bit)", 32, k1.aesKeyBytes.size)
        assertNotEquals("syncId and authToken must be domain-separated", k1.syncId, k1.authToken)
    }

    @Test
    fun encryptAndDecryptPayload_roundTripsAndRejectsWrongKeyOrTamper() {
        val keysA = CloudSyncCrypto.deriveKeys("HP-2345-6789-ABCD-EFGH")
        val keysB = CloudSyncCrypto.deriveKeys("HP-9999-8888-WXYZ-JKLM")
        val sampleJson = """{"version":1,"tags":[{"name":"高数"}],"sessions":[{"tagName":"高数","actualSeconds":1500}]}"""

        val env1 = CloudSyncCrypto.encryptPayload(sampleJson, keysA.aesKeyBytes, clientUpdatedAt = 123456789L)
        val env2 = CloudSyncCrypto.encryptPayload(sampleJson, keysA.aesKeyBytes, clientUpdatedAt = 123456789L)
        assertNotEquals("Fresh random IV should produce different ciphertexts", env1.iv, env2.iv)
        assertNotEquals("Fresh random IV should produce different ct", env1.ct, env2.ct)

        val decrypted = CloudSyncCrypto.decryptPayload(env1, keysA.aesKeyBytes)
        assertEquals("Decrypted JSON must exactly match plaintext", sampleJson, decrypted)

        try {
            CloudSyncCrypto.decryptPayload(env1, keysB.aesKeyBytes)
            fail("Decrypting with wrong key must throw GeneralSecurityException")
        } catch (_: GeneralSecurityException) {
            // expected
        }

        val tampered = env1.copy(ct = env1.ct.dropLast(2) + if (env1.ct.endsWith("AA")) "BB" else "AA")
        try {
            CloudSyncCrypto.decryptPayload(tampered, keysA.aesKeyBytes)
            fail("Decrypting tampered ciphertext must fail")
        } catch (_: Exception) {
            // expected (AEADBadTagException / IllegalArgumentException)
        }
    }
}
