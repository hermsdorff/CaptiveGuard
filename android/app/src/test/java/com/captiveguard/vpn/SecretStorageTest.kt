package com.captiveguard.vpn

import com.captiveguard.vpn.cloud.CloudPairingParser
import com.captiveguard.vpn.data.SecretCipher
import com.captiveguard.vpn.data.SecretEnvelope
import com.captiveguard.vpn.data.SettingsRepository
import com.captiveguard.vpn.data.WireGuardSecretMigrator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

class SecretStorageTest {

    private fun randomAes256Key(): SecretKey {
        val raw = ByteArray(32)
        SecureRandom().nextBytes(raw)
        return SecretKeySpec(raw, "AES")
    }

    private class FakeCipher(private val key: SecretKey) : SecretCipher {
        override fun encrypt(plaintext: String): String = SecretEnvelope.encryptWithKey(plaintext, key)
        override fun decrypt(encoded: String): String? = SecretEnvelope.decryptWithKey(encoded, key)
    }

    @Test
    fun secretEnvelopeRoundTripsUsesRandomIvAndRejectsTampering() {
        val key = randomAes256Key()
        val plaintext = "[Interface]\nPrivateKey = SUPER_SECRET_KEY==\nAddress = 10.10.10.2/32"

        val enc1 = SecretEnvelope.encryptWithKey(plaintext, key)
        val enc2 = SecretEnvelope.encryptWithKey(plaintext, key)

        assertTrue(enc1.startsWith(SecretEnvelope.PREFIX_V1))
        assertFalse(enc1.contains("SUPER_SECRET_KEY"))
        assertNotEquals(enc1, enc2)
        assertEquals(plaintext, SecretEnvelope.decryptWithKey(enc1, key))
        assertEquals(plaintext, SecretEnvelope.decryptWithKey(enc2, key))

        // Wrong key fails authentication
        assertNull(SecretEnvelope.decryptWithKey(enc1, randomAes256Key()))

        // Tampered ciphertext fails GCM tag verification
        val parts = enc1.removePrefix(SecretEnvelope.PREFIX_V1).split(':')
        val ctBytes = Base64.getDecoder().decode(parts[1])
        ctBytes[0] = (ctBytes[0].toInt() xor 0xFF).toByte()
        val tampered = "${SecretEnvelope.PREFIX_V1}${parts[0]}:${Base64.getEncoder().encodeToString(ctBytes)}"
        assertNull(SecretEnvelope.decryptWithKey(tampered, key))

        // Invalid prefix / malformed payload
        assertNull(SecretEnvelope.decryptWithKey("plaintext", key))
        assertNull(SecretEnvelope.decryptWithKey("v1:invalid", key))
    }

    @Test
    fun migratorEncryptsLegacyPlaintextAndPreservesOnCipherFailure() {
        val cipher = FakeCipher(randomAes256Key())
        var legacy: String? = "[Interface]\nPrivateKey = ABC"
        var encrypted: String? = null

        val migrated = WireGuardSecretMigrator.migrateIfNeeded(
            readLegacy = { legacy },
            readEncrypted = { encrypted },
            writeEncryptedAndClearLegacy = {
                encrypted = it
                legacy = null
            },
            clearLegacyOnly = { legacy = null },
            cipher = cipher
        )
        assertTrue(migrated)
        assertNull(legacy)
        assertNotNull(encrypted)
        assertFalse(encrypted!!.contains("PrivateKey = ABC"))
        assertEquals("[Interface]\nPrivateKey = ABC", cipher.decrypt(encrypted!!))

        // Already migrated -> no-op
        assertFalse(
            WireGuardSecretMigrator.migrateIfNeeded(
                readLegacy = { legacy },
                readEncrypted = { encrypted },
                writeEncryptedAndClearLegacy = { throw AssertionError("Should not run") },
                clearLegacyOnly = { throw AssertionError("Should not run") },
                cipher = cipher
            )
        )

        // Empty legacy -> clears legacy only
        var emptyLegacy: String? = "   "
        WireGuardSecretMigrator.migrateIfNeeded(
            readLegacy = { emptyLegacy },
            readEncrypted = { null },
            writeEncryptedAndClearLegacy = { throw AssertionError("Should not encrypt blank") },
            clearLegacyOnly = { emptyLegacy = null },
            cipher = cipher
        )
        assertNull(emptyLegacy)

        // Existing encrypted copy -> clears leftover plaintext
        var leftoverLegacy: String? = "stale"
        WireGuardSecretMigrator.migrateIfNeeded(
            readLegacy = { leftoverLegacy },
            readEncrypted = { encrypted },
            writeEncryptedAndClearLegacy = { throw AssertionError("Should not overwrite encrypted") },
            clearLegacyOnly = { leftoverLegacy = null },
            cipher = cipher
        )
        assertNull(leftoverLegacy)

        // Cipher error -> MUST preserve legacy plaintext
        var intactLegacy: String? = "[Interface]\nPrivateKey = KEEP"
        val failingCipher = object : SecretCipher {
            override fun encrypt(plaintext: String): String = throw RuntimeException("Keystore unavailable")
            override fun decrypt(encoded: String): String? = null
        }
        val failedMigration = WireGuardSecretMigrator.migrateIfNeeded(
            readLegacy = { intactLegacy },
            readEncrypted = { null },
            writeEncryptedAndClearLegacy = { intactLegacy = null },
            clearLegacyOnly = { intactLegacy = null },
            cipher = failingCipher
        )
        assertFalse(failedMigration)
        assertEquals("[Interface]\nPrivateKey = KEEP", intactLegacy)
    }

    @Test
    fun cloudPairingParserSupportsUriAndJsonAndRejectsInsecureOrIncompleteInput() {
        val fromUri = CloudPairingParser.parse(
            "captiveguard://pair?url=https%3A%2F%2F10.10.10.1%3A8443%2Fcgi-bin%2Fcaptiveguard-config&token=tok-123&cert=AA%3ABB&email=User%40Example.com"
        ).getOrThrow()
        assertEquals("https://10.10.10.1:8443/cgi-bin/captiveguard-config", fromUri.url)
        assertEquals("tok-123", fromUri.apiToken)
        assertEquals("AA:BB", fromUri.certSha256)
        assertEquals("user@example.com", fromUri.accountEmailOverride)

        val fromShortJson = CloudPairingParser.parse(
            """{"url":"https://cfg.example.com/p","token":"abc","cert_sha256":"DEAD","email":"a@b.com"}"""
        ).getOrThrow()
        assertEquals("https://cfg.example.com/p", fromShortJson.url)
        assertEquals("abc", fromShortJson.apiToken)
        assertEquals("DEAD", fromShortJson.certSha256)
        assertEquals("a@b.com", fromShortJson.accountEmailOverride)

        val fromLongJson = CloudPairingParser.parse(
            """{"cloud_config_url":"https://cfg.example.com/p","cloud_api_token":"xyz","cloud_cert_sha256":"BEEF","cloud_account_email":"x@y.com"}"""
        ).getOrThrow()
        assertEquals("xyz", fromLongJson.apiToken)
        assertEquals("BEEF", fromLongJson.certSha256)
        assertEquals("x@y.com", fromLongJson.accountEmailOverride)

        // Rejects http://, missing token, empty string, bad prefix
        assertTrue(CloudPairingParser.parse("""{"url":"http://10.10.10.1:8443/x","token":"abc"}""").isFailure)
        assertTrue(CloudPairingParser.parse("""{"url":"https://10.10.10.1:8443/x","token":""}""").isFailure)
        assertTrue(CloudPairingParser.parse("   ").isFailure)
        assertTrue(CloudPairingParser.parse("not-a-valid-payload").isFailure)
    }

    @Test
    fun canEditCloudPairingAllowsInitialSetupAndLocksManagedOrPairedReadOnly() {
        // MDM managed restrictions always lock pairing
        assertFalse(SettingsRepository.canEditCloudPairing(hasManagedRestrictions = true, hasCloudToken = false, isPolicyReadOnly = false))
        assertFalse(SettingsRepository.canEditCloudPairing(hasManagedRestrictions = true, hasCloudToken = false, isPolicyReadOnly = true))

        // No token yet (e.g. fresh release install or post-upgrade migration) -> allowed even if read-only
        assertTrue(SettingsRepository.canEditCloudPairing(hasManagedRestrictions = false, hasCloudToken = false, isPolicyReadOnly = true))
        assertTrue(SettingsRepository.canEditCloudPairing(hasManagedRestrictions = false, hasCloudToken = false, isPolicyReadOnly = false))

        // Token already configured -> follows policy read-only flag
        assertTrue(SettingsRepository.canEditCloudPairing(hasManagedRestrictions = false, hasCloudToken = true, isPolicyReadOnly = false))
        assertFalse(SettingsRepository.canEditCloudPairing(hasManagedRestrictions = false, hasCloudToken = true, isPolicyReadOnly = true))
    }
}
