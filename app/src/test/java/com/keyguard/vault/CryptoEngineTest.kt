package com.keyguard.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException

class CryptoEngineTest {

    @Test
    fun encryptAndDecrypt_roundTripSucceeds() {
        val secret = "KeyGuard-AES256-GCM-v4-TestPayload"
        val password = "SuperStrongMasterPassword!2026"

        val encrypted = CryptoEngine.encrypt(secret, password.toCharArray(), iterations = 10_000)
        val decrypted = CryptoEngine.decrypt(encrypted, password.toCharArray())

        assertEquals(secret, decrypted)
    }

    @Test
    fun encryptWithKeyfile_requiresBothPasswordAndKeyfile() {
        val secret = "Keyfile-Protected-Backup"
        val password = "MasterPassword!99"
        val keyfile = CryptoEngine.generateRandomKeyfileBytes()

        val encrypted = CryptoEngine.encrypt(secret, password.toCharArray(), iterations = 10_000, keyfileBytes = keyfile)
        val decrypted = CryptoEngine.decrypt(encrypted, password.toCharArray(), keyfileBytes = keyfile)
        assertEquals(secret, decrypted)

        var failedWithoutKeyfile = false
        try {
            CryptoEngine.decrypt(encrypted, password.toCharArray(), keyfileBytes = null)
        } catch (_: AEADBadTagException) {
            failedWithoutKeyfile = true
        }
        assertTrue(failedWithoutKeyfile)
    }

    @Test
    fun encrypt_producesUniqueCiphertextForSameInput() {
        val enc1 = CryptoEngine.encrypt("Same", "Pass123!".toCharArray(), iterations = 10_000)
        val enc2 = CryptoEngine.encrypt("Same", "Pass123!".toCharArray(), iterations = 10_000)
        assertNotEquals(enc1, enc2)
    }

    @Test(expected = AEADBadTagException::class)
    fun decrypt_wrongPasswordFailsAuthenticationTag() {
        val encrypted = CryptoEngine.encrypt("TopSecret", "CorrectPass!99".toCharArray(), iterations = 10_000)
        CryptoEngine.decrypt(encrypted, "WrongPass!99".toCharArray())
    }

    @Test
    fun totpEngine_matchesRfc6238TestVector() {
        // RFC 6238 SHA1 test secret "12345678901234567890" -> Base32: GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ
        // At timestamp 59 seconds, 6-digit TOTP is 287082
        val base32Secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
        val code = TotpEngine.generateCode(base32Secret, timeMillis = 59_000L)
        assertEquals("287082", code)
    }

    @Test
    fun csvImporter_parsesChromeAndBitwardenFormats() {
        val csv = """
            name,url,username,password,note
            GitHub,https://github.com,octocat,"P@ss,word!123","Dev account"
            Bank,https://bank.local,alice,StrongPass#99,
        """.trimIndent()

        val imported = CsvImporter.parseLoginsFromCsv(csv)
        assertEquals(2, imported.size)
        assertEquals("GitHub", imported[0].title)
        assertEquals("P@ss,word!123", imported[0].password)
        assertEquals("Dev account", imported[0].notes)
    }

    @Test
    fun passphraseGenerator_createsExpectedWordCount() {
        val phrase = PasswordTools.generatePassphrase(wordCount = 5, separator = "-", capitalize = true, includeNumber = true)
        val parts = phrase.split("-")
        assertEquals(5, parts.size)
        assertTrue(phrase.any { it.isDigit() })
    }
}
