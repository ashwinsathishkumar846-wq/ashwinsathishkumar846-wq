package com.dualcam.core.security

import java.security.SecureRandom
import java.util.Base64

/** The secret for one pairing attempt, shown as a QR code and as a short code to type. */
class PairingOffer(
    val token: String,
    val manualCode: String,
    val expiresAt: Long,
) {
    fun isValid(now: Long) = now < expiresAt
    override fun toString() = "PairingOffer(expiresAt=$expiresAt)" // never log the secrets
}

object Secrets {
    private val random = SecureRandom()
    /** No characters that are easily confused when read from a screen. */
    const val CODE_ALPHABET = "ABCDEFGHJKMNPQRSTVWXYZ23456789"
    const val CODE_LENGTH = 8

    fun bytes(n: Int) = ByteArray(n).also(random::nextBytes)
    fun token(bytes: Int = 16): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes(bytes))
    fun manualCode(): String = String(CharArray(CODE_LENGTH) { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] })

    /** Accepts what people type: lower case, spaces and dashes. */
    fun normaliseCode(input: String): String = input.uppercase().filter { it in CODE_ALPHABET }

    fun offer(now: Long, lifetimeMs: Long) = PairingOffer(token(), manualCode(), now + lifetimeMs)
}
