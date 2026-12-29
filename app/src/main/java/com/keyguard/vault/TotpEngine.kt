package com.keyguard.vault

import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.pow

object TotpEngine {
    const val DEFAULT_PERIOD_SECONDS = 30
    const val DEFAULT_DIGITS = 6

    /**
     * Accepts either a raw Base32 secret (e.g. "JBSWY3DPEHPK3PXP")
     * or a full otpauth://totp/... URI and extracts the Base32 secret.
     */
    fun extractSecret(input: String): String {
        val trimmed = input.trim()
        if (trimmed.startsWith("otpauth://", ignoreCase = true)) {
            val queryPart = trimmed.substringAfter("?", "")
            queryPart.split("&").forEach { param ->
                val parts = param.split("=", limit = 2)
                if (parts.size == 2 && parts[0].equals("secret", ignoreCase = true)) {
                    return parts[1].trim()
                }
            }
        }
        return trimmed
    }

    fun generateCode(
        secretInput: String,
        timeMillis: Long = System.currentTimeMillis(),
        periodSeconds: Int = DEFAULT_PERIOD_SECONDS,
        digits: Int = DEFAULT_DIGITS
    ): String? {
        val secret = extractSecret(secretInput)
        val keyBytes = decodeBase32(secret) ?: return null
        if (keyBytes.isEmpty()) return null

        val counter = (timeMillis / 1000L) / periodSeconds
        val counterBytes = ByteBuffer.allocate(8).putLong(counter).array()

        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(keyBytes, "HmacSHA1"))
        val hash = mac.doFinal(counterBytes)

        val offset = hash[hash.size - 1].toInt() and 0x0F
        val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)

        val otp = binary % 10.0.pow(digits).toInt()
        return otp.toString().padStart(digits, '0')
    }

    fun remainingSeconds(
        timeMillis: Long = System.currentTimeMillis(),
        periodSeconds: Int = DEFAULT_PERIOD_SECONDS
    ): Int {
        val elapsed = ((timeMillis / 1000L) % periodSeconds).toInt()
        return periodSeconds - elapsed
    }

    fun formatCode(code: String): String =
        if (code.length == 6) "${code.substring(0, 3)} ${code.substring(3)}" else code

    fun decodeBase32(input: String): ByteArray? {
        val cleaned = input.uppercase().replace(" ", "").replace("-", "").replace("=", "")
        if (cleaned.isEmpty()) return null

        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val out = ByteArray((cleaned.length * 5) / 8)
        var buffer = 0
        var bitsLeft = 0
        var outIndex = 0

        for (c in cleaned) {
            val value = alphabet.indexOf(c)
            if (value < 0) return null
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                if (outIndex < out.size) {
                    out[outIndex++] = ((buffer shr (bitsLeft - 8)) and 0xFF).toByte()
                }
                bitsLeft -= 8
            }
        }
        return out.copyOf(outIndex)
    }
}
