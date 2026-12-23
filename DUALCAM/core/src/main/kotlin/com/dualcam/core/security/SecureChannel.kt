package com.dualcam.core.security

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class ChannelException(message: String) : Exception(message)

/**
 * Encrypts one connection with AES-256-GCM. Each direction has its own key and a counter as
 * nonce, so frames that are altered, replayed, reordered or reflected are rejected.
 */
class SecureChannel internal constructor(sendKey: ByteArray, receiveKey: ByteArray) {
    private val sendKey = SecretKeySpec(sendKey, "AES")
    private val receiveKey = SecretKeySpec(receiveKey, "AES")
    private var sent = 0L
    private var received = 0L

    /** Callers must send frames in the order in which they were sealed. */
    fun seal(plain: String): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, sendKey, GCMParameterSpec(128, nonce(sent++)))
        return c.doFinal(plain.toByteArray(Charsets.UTF_8))
    }

    fun open(frame: ByteArray): String = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, receiveKey, GCMParameterSpec(128, nonce(received)))
        String(c.doFinal(frame), Charsets.UTF_8).also { received++ }
    } catch (_: GeneralSecurityException) {
        throw ChannelException("Frame could not be authenticated")
    }

    private fun nonce(counter: Long) = ByteBuffer.allocate(12).putInt(0).putLong(counter).array()
}

/**
 * Mutual authentication from a shared secret. An ephemeral P-256 key agreement is mixed with the
 * secret, so recording the traffic does not allow the short typed code to be guessed afterwards,
 * and the secret itself is never transmitted.
 */
class HandshakeKeys private constructor(
    private val clientProofKey: ByteArray,
    private val serverProofKey: ByteArray,
    private val clientToServer: ByteArray,
    private val serverToClient: ByteArray,
    private val transcript: ByteArray,
) {
    fun clientProof() = hmac(clientProofKey, transcript)
    fun serverProof() = hmac(serverProofKey, transcript)
    fun verifyClient(proof: ByteArray) = MessageDigest.isEqual(proof, clientProof())
    fun verifyServer(proof: ByteArray) = MessageDigest.isEqual(proof, serverProof())
    fun clientChannel() = SecureChannel(clientToServer, serverToClient)
    fun serverChannel() = SecureChannel(serverToClient, clientToServer)

    companion object {
        fun ephemeral(): KeyPair = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }

        /**
         * @param typed true for the short code a person types. It is stretched, so that it cannot be
         *   guessed from a captured handshake while it is still valid. Tokens and tickets are long
         *   random keys and need no stretching, which would only slow down reconnecting.
         * @param transcript everything both sides said before this point
         */
        fun derive(own: KeyPair, peerPublic: ByteArray, secret: String, typed: Boolean, transcript: ByteArray): HandshakeKeys {
            val peer = try {
                KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peerPublic)) as ECPublicKey
            } catch (_: Exception) {
                throw ChannelException("Invalid key")
            }
            val ours = own.public as ECPublicKey
            // Rejects other curves and points that are not on ours (invalid curve attack).
            if (peer.params.curve != ours.params.curve || !onCurve(peer)) throw ChannelException("Invalid key")
            val shared = KeyAgreement.getInstance("ECDH").run {
                init(own.private); doPhase(peer, true); generateSecret()
            }
            val hash = MessageDigest.getInstance("SHA-256").digest(transcript)
            val pairing = if (typed) {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(secret.toCharArray(), hash, TYPED_CODE_ROUNDS, 256)).encoded
            } else hmac(hash, secret.toByteArray())
            val prk = hmac(hash, shared + pairing)
            fun key(label: String) = hmac(prk, label.toByteArray() + 1)
            return HandshakeKeys(key("dualcam client proof"), key("dualcam server proof"), key("dualcam c2s"), key("dualcam s2c"), hash)
        }

        private const val TYPED_CODE_ROUNDS = 10_000

        private fun onCurve(k: ECPublicKey): Boolean {
            val p = (k.params.curve.field as? java.security.spec.ECFieldFp ?: return false).p
            val x = k.w.affineX ?: return false
            val y = k.w.affineY ?: return false
            if (x.signum() < 0 || x >= p || y.signum() < 0 || y >= p) return false
            return y.multiply(y).mod(p) == x.multiply(x).add(k.params.curve.a).multiply(x).add(k.params.curve.b).mod(p)
        }

        private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }
    }
}
