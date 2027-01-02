package com.captiveguard.vpn.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SecretCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(encoded: String): String?
}

object SecretEnvelope {
    const val PREFIX_V1 = "v1:"
    const val GCM_TAG_BITS = 128
    const val GCM_IV_BYTES = 12
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    /**
     * Encrypts [plaintext] using [secretKey]. Does not pass a caller-supplied IV so
     * AndroidKeyStore generates a fresh random 12-byte IV on every call.
     */
    fun encryptWithKey(plaintext: String, secretKey: SecretKey): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        require(iv != null && iv.size == GCM_IV_BYTES) {
            "Unexpected GCM IV length: ${iv?.size}"
        }
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val encoder = Base64.getEncoder()
        return "$PREFIX_V1${encoder.encodeToString(iv)}:${encoder.encodeToString(ciphertext)}"
    }

    fun decryptWithKey(encoded: String, secretKey: SecretKey): String? {
        if (!encoded.startsWith(PREFIX_V1)) return null
        val payload = encoded.removePrefix(PREFIX_V1)
        val parts = payload.split(':')
        if (parts.size != 2 || parts[0].isEmpty() || parts[1].isEmpty()) return null
        return try {
            val decoder = Base64.getDecoder()
            val iv = decoder.decode(parts[0])
            if (iv.size != GCM_IV_BYTES) return null
            val ciphertext = decoder.decode(parts[1])
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}

class KeystoreSecretCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : SecretCipher {

    private val keyLock = Any()

    override fun encrypt(plaintext: String): String {
        val key = getOrCreateKey()
        return SecretEnvelope.encryptWithKey(plaintext, key)
    }

    override fun decrypt(encoded: String): String? {
        return runCatching {
            val key = getOrCreateKey()
            SecretEnvelope.decryptWithKey(encoded, key)
        }.getOrNull()
    }

    private fun getOrCreateKey(): SecretKey {
        synchronized(keyLock) {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(keyAlias, null) as? SecretKey
            if (existing != null) return existing

            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
            keyGen.init(spec)
            return keyGen.generateKey()
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val DEFAULT_KEY_ALIAS = "captiveguard_secrets_aes_gcm_v1"
    }
}

object WireGuardSecretMigrator {
    /**
     * Migrates a legacy plaintext WireGuard config into encrypted storage and removes
     * the plaintext entry only after encryption succeeds.
     *
     * @return true if legacy state was migrated or cleared.
     */
    fun migrateIfNeeded(
        readLegacy: () -> String?,
        readEncrypted: () -> String?,
        writeEncryptedAndClearLegacy: (String) -> Unit,
        clearLegacyOnly: () -> Unit,
        cipher: SecretCipher
    ): Boolean {
        val legacy = readLegacy() ?: return false
        if (legacy.isBlank()) {
            clearLegacyOnly()
            return true
        }
        if (!readEncrypted().isNullOrBlank()) {
            clearLegacyOnly()
            return true
        }
        val encrypted = runCatching { cipher.encrypt(legacy) }.getOrNull() ?: return false
        writeEncryptedAndClearLegacy(encrypted)
        return true
    }
}
