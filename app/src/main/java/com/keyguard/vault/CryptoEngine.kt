package com.keyguard.vault

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class EncryptedEnvelope(
    val version: Int = 2,
    val algorithm: String = "AES-256-GCM",
    val kdf: String = "PBKDF2WithHmacSHA256",
    val iterations: Int = CryptoEngine.PBKDF2_ITERATIONS,
    val usesKeyfile: Boolean = false,
    val saltBase64: String,
    val ivBase64: String,
    val cipherTextBase64: String
)

object CryptoEngine {
    const val PBKDF2_ITERATIONS = 210_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 32
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    private val json = Json { ignoreUnknownKeys = true }
    private val secureRandom = SecureRandom()

    fun generateSalt(): ByteArray = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }

    fun generateIv(): ByteArray = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }

    fun generateRandomKeyfileBytes(): ByteArray = ByteArray(64).also { secureRandom.nextBytes(it) }

    /**
     * Mixes an optional offline keyfile into the PBKDF2 salt using SHA-256
     * so decrypting requires BOTH the Master Password AND the Keyfile.
     */
    private fun effectiveSalt(baseSalt: ByteArray, keyfileBytes: ByteArray?): ByteArray {
        if (keyfileBytes == null || keyfileBytes.isEmpty()) return baseSalt
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(baseSalt)
        digest.update(keyfileBytes)
        return digest.digest()
    }

    fun deriveKey(
        password: CharArray,
        salt: ByteArray,
        iterations: Int = PBKDF2_ITERATIONS,
        keyfileBytes: ByteArray? = null
    ): SecretKeySpec {
        val mixedSalt = effectiveSalt(salt, keyfileBytes)
        val spec = PBEKeySpec(password, mixedSalt, iterations, KEY_LENGTH_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val encoded = factory.generateSecret(spec).encoded
            SecretKeySpec(encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    fun encrypt(
        plaintext: String,
        password: CharArray,
        iterations: Int = PBKDF2_ITERATIONS,
        keyfileBytes: ByteArray? = null
    ): String {
        val salt = generateSalt()
        val iv = generateIv()
        val key = deriveKey(password, salt, iterations, keyfileBytes)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val cipherBytes = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))

        val encoder = Base64.getEncoder()
        val envelope = EncryptedEnvelope(
            iterations = iterations,
            usesKeyfile = keyfileBytes != null && keyfileBytes.isNotEmpty(),
            saltBase64 = encoder.encodeToString(salt),
            ivBase64 = encoder.encodeToString(iv),
            cipherTextBase64 = encoder.encodeToString(cipherBytes)
        )
        return json.encodeToString(envelope)
    }

    fun decrypt(
        envelopeJson: String,
        password: CharArray,
        keyfileBytes: ByteArray? = null
    ): String {
        val envelope = json.decodeFromString<EncryptedEnvelope>(envelopeJson)
        val decoder = Base64.getDecoder()
        val salt = decoder.decode(envelope.saltBase64)
        val iv = decoder.decode(envelope.ivBase64)
        val cipherBytes = decoder.decode(envelope.cipherTextBase64)

        val key = deriveKey(password, salt, envelope.iterations, keyfileBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(cipherBytes)
        return String(plainBytes, Charsets.UTF_8)
    }
}
