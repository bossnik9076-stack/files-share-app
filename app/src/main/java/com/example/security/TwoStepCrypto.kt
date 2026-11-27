package com.example.security

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic Two-Step Verification utilities:
 * - PBKDF2-HMAC-SHA256 salted PIN hashing with constant-time comparison
 * - RFC 6238 TOTP (HMAC-SHA1, 6-digit, 30s window) compatible with Google Authenticator / Authy
 * - Secure 6-digit PC pairing code generation
 */
object TwoStepCrypto {
    private const val PBKDF2_ITERATIONS = 100_000
    private const val KEY_LENGTH_BITS = 256
    private const val TOTP_PERIOD_SECONDS = 30L
    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private val secureRandom = SecureRandom()

    fun generateSaltHex(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return bytes.toHexString()
    }

    fun hashPin(pin: String, saltHex: String): String {
        val salt = hexToBytes(saltHex)
        val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            factory.generateSecret(spec).encoded.toHexString()
        } catch (_: Exception) {
            // Fallback for older JVMs if PBKDF2WithHmacSHA256 is unavailable
            val digest = MessageDigest.getInstance("SHA-256")
            var result = (saltHex + ":" + pin).toByteArray(Charsets.UTF_8)
            repeat(10_000) {
                result = digest.digest(result)
            }
            result.toHexString()
        } finally {
            spec.clearPassword()
        }
    }

    fun verifyPin(pin: String, saltHex: String, expectedHashHex: String): Boolean {
        if (pin.length != 6 || !pin.all { it.isDigit() }) return false
        if (saltHex.length != 32 || expectedHashHex.length != 64) return false
        val computed = hashPin(pin, saltHex)
        return MessageDigest.isEqual(
            computed.lowercase().toByteArray(Charsets.UTF_8),
            expectedHashHex.lowercase().toByteArray(Charsets.UTF_8)
        )
    }

    fun generateTotpSecret(): String {
        val bytes = ByteArray(20)
        secureRandom.nextBytes(bytes)
        return encodeBase32(bytes)
    }

    fun generateTotpCode(
        secretBase32: String,
        timeMillis: Long = System.currentTimeMillis()
    ): String {
        val counter = (timeMillis / 1000L) / TOTP_PERIOD_SECONDS
        return generateTotpForCounter(secretBase32, counter)
    }

    fun verifyTotpCode(
        secretBase32: String,
        code: String,
        timeMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val cleanCode = code.filter { it.isDigit() }
        if (cleanCode.length != 6 || secretBase32.isBlank()) return false
        val currentCounter = (timeMillis / 1000L) / TOTP_PERIOD_SECONDS
        for (offset in -1L..1L) {
            val expected = generateTotpForCounter(secretBase32, currentCounter + offset)
            if (MessageDigest.isEqual(
                    cleanCode.toByteArray(Charsets.UTF_8),
                    expected.toByteArray(Charsets.UTF_8)
                )
            ) {
                return true
            }
        }
        return false
    }

    fun secondsRemainingInTotpWindow(timeMillis: Long = System.currentTimeMillis()): Int {
        val elapsed = ((timeMillis / 1000L) % TOTP_PERIOD_SECONDS).toInt()
        return (TOTP_PERIOD_SECONDS.toInt() - elapsed).coerceIn(1, 30)
    }

    fun generatePairingCode(): String {
        val number = secureRandom.nextInt(900_000) + 100_000
        return number.toString()
    }

    fun buildOtpAuthUri(accountEmail: String, secretBase32: String): String {
        val cleanEmail = accountEmail.ifBlank { "user@syncvault" }
        return "otpauth://totp/SyncVault:$cleanEmail?secret=$secretBase32&issuer=SyncVault&digits=6&period=30"
    }

    private fun generateTotpForCounter(secretBase32: String, counter: Long): String {
        val keyBytes = decodeBase32(secretBase32)
        if (keyBytes.isEmpty()) return "000000"
        val data = ByteBuffer.allocate(8).putLong(counter).array()
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(keyBytes, "HmacSHA1"))
        val hmac = mac.doFinal(data)
        val offset = hmac[hmac.size - 1].toInt() and 0x0F
        val binary = ((hmac[offset].toInt() and 0x7F) shl 24) or
            ((hmac[offset + 1].toInt() and 0xFF) shl 16) or
            ((hmac[offset + 2].toInt() and 0xFF) shl 8) or
            (hmac[offset + 3].toInt() and 0xFF)
        val otp = binary % 1_000_000
        return otp.toString().padStart(6, '0')
    }

    private fun encodeBase32(bytes: ByteArray): String {
        val output = StringBuilder()
        var buffer = 0
        var bitsLeft = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                val index = (buffer shr (bitsLeft - 5)) and 0x1F
                bitsLeft -= 5
                output.append(BASE32_ALPHABET[index])
            }
        }
        if (bitsLeft > 0) {
            val index = (buffer shl (5 - bitsLeft)) and 0x1F
            output.append(BASE32_ALPHABET[index])
        }
        return output.toString()
    }

    private fun decodeBase32(input: String): ByteArray {
        val clean = input.uppercase().replace("=", "").replace(" ", "").replace("-", "")
        val out = ArrayList<Byte>()
        var buffer = 0
        var bitsLeft = 0
        for (c in clean) {
            val value = BASE32_ALPHABET.indexOf(c)
            if (value < 0) continue
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                out.add(((buffer shr (bitsLeft - 8)) and 0xFF).toByte())
                bitsLeft -= 8
            }
        }
        return out.toByteArray()
    }

    private fun ByteArray.toHexString(): String =
        joinToString("") { "%02x".format(it) }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        val len = clean.length / 2
        return ByteArray(len) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}
