package com.example.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.SecureRandom
import java.security.MessageDigest
import java.util.Arrays
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * HexShard Cryptographic Engine
 *
 * Protocol Specification:
 * - Architecture: Versioned Static-ECDH protocol (secp256r1 / NIST P-256)
 * - Key Agreement: ECDH between sender device key and recipient identity key
 * - Key Derivation: HMAC-SHA256 per-message derivation with unique 96-bit nonce
 * - AEAD Cipher: AES-256-GCM (128-bit authentication tag, 96-bit unique IV)
 * - Digital Signature: SHA256withECDSA for sender authentication & anti-spoofing
 * - Self Storage KDF: Hardware-backed Android Keystore HMAC-SHA256 deterministic derivation
 * - Private Keys: Generated and retained strictly inside hardware-backed Android Keystore
 *
 * NOTE: This is a hardened versioned static-ECDH AEAD protocol. It is NOT a Double Ratchet PFS protocol.
 */
object E2ECryptoManager {

    private const val KEY_ALIAS = "hexshard_e2e_keypair"
    private const val SIGNING_KEY_ALIAS = "hexshard_e2e_signing_keypair"
    private const val SELF_STORAGE_HMAC_ALIAS = "hexshard_self_storage_hmac"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val ENCRYPTION_ALGORITHM = "AES/GCM/NoPadding"
    private const val KEY_AGREEMENT_ALGORITHM = "ECDH"
    private const val SIGNING_ALGORITHM = "SHA256withECDSA"
    private const val HASH_ALGORITHM = "SHA-256"

    fun getKeyAlias(accountId: String? = null): String {
        val clean = accountId?.trim()?.takeIf { it.isNotBlank() }
        return if (clean != null) "${KEY_ALIAS}_$clean" else KEY_ALIAS
    }

    fun getSigningKeyAlias(accountId: String? = null): String {
        val clean = accountId?.trim()?.takeIf { it.isNotBlank() }
        return if (clean != null) "${SIGNING_KEY_ALIAS}_$clean" else SIGNING_KEY_ALIAS
    }

    fun getSelfHmacAlias(accountId: String? = null): String {
        val clean = accountId?.trim()?.takeIf { it.isNotBlank() }
        return if (clean != null) "${SELF_STORAGE_HMAC_ALIAS}_$clean" else SELF_STORAGE_HMAC_ALIAS
    }

    private fun ensureEcdhKeyPairLocked(accountId: String?) {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val ecdhAlias = getKeyAlias(accountId)
        if (!keyStore.containsAlias(ecdhAlias)) {
            val keyPairGenerator = KeyPairGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_EC,
                ANDROID_KEYSTORE
            )
            val parameterSpec = KeyGenParameterSpec.Builder(
                ecdhAlias,
                KeyProperties.PURPOSE_AGREE_KEY
            )
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build()

            keyPairGenerator.initialize(parameterSpec)
            keyPairGenerator.generateKeyPair()
        }
    }

    private fun ensureSigningKeyPairLocked(accountId: String?) {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val signAlias = getSigningKeyAlias(accountId)
        if (!keyStore.containsAlias(signAlias)) {
            val signGen = KeyPairGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_EC,
                ANDROID_KEYSTORE
            )
            val signSpec = KeyGenParameterSpec.Builder(
                signAlias,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build()

            signGen.initialize(signSpec)
            signGen.generateKeyPair()
        }
    }

    private fun ensureSelfHmacKeyLocked(accountId: String?) {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val hmacAlias = getSelfHmacAlias(accountId)
        if (!keyStore.containsAlias(hmacAlias)) {
            val keyGen = javax.crypto.KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_HMAC_SHA256,
                ANDROID_KEYSTORE
            )
            // Android Keystore rejects HMAC keys without an explicit digest on
            // newer Android/OEM builds ("At least one digest algorithm must be
            // specified"). Missing setDigests() made this throw AFTER the ECDH and
            // signing keys were created — and because the key getters re-ran this
            // whole method, new accounts ended up with blank published keys.
            val hmacSpec = KeyGenParameterSpec.Builder(
                hmacAlias,
                KeyProperties.PURPOSE_SIGN
            )
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build()

            keyGen.init(hmacSpec)
            keyGen.generateKey()
        }
    }

    /**
     * Generates all three identity keys if missing. Each key type is independent:
     * a failure in one Keystore algorithm must not prevent the ECDH/ECDSA identity
     * keys from being generated and published (the getters below ensure only the
     * specific key they need and throw if that key is unavailable).
     */
    fun generateKeyPairIfNeeded(accountId: String? = null) {
        synchronized(this) {
            try {
                ensureEcdhKeyPairLocked(accountId)
            } catch (e: Exception) {
                timber.log.Timber.w(e, "ECDH identity key generation failed")
            }
            try {
                ensureSigningKeyPairLocked(accountId)
            } catch (e: Exception) {
                timber.log.Timber.w(e, "Signing key generation failed")
            }
            try {
                ensureSelfHmacKeyLocked(accountId)
            } catch (e: Exception) {
                timber.log.Timber.w(e, "Self-storage HMAC key generation failed")
            }
        }
    }

    // In-memory / restored keys cache for recovery support
    private val restoredEcdhPrivateKeys = java.util.concurrent.ConcurrentHashMap<String, PrivateKey>()
    private val restoredEcdhPublicKeys = java.util.concurrent.ConcurrentHashMap<String, PublicKey>()
    private val restoredSigningPrivateKeys = java.util.concurrent.ConcurrentHashMap<String, PrivateKey>()
    private val restoredSigningPublicKeys = java.util.concurrent.ConcurrentHashMap<String, PublicKey>()
    private val restoredSelfStorageSecrets = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    fun setRestoredKeys(
        accountId: String,
        ecdhPrivate: PrivateKey,
        ecdhPublic: PublicKey,
        signingPrivate: PrivateKey,
        signingPublic: PublicKey,
        selfStorageSecret: ByteArray
    ) {
        val clean = accountId.trim().ifBlank { return }
        restoredEcdhPrivateKeys[clean] = ecdhPrivate
        restoredEcdhPublicKeys[clean] = ecdhPublic
        restoredSigningPrivateKeys[clean] = signingPrivate
        restoredSigningPublicKeys[clean] = signingPublic
        restoredSelfStorageSecrets[clean] = selfStorageSecret.copyOf()
    }

    fun hasRestoredKeys(accountId: String): Boolean {
        val clean = accountId.trim()
        return clean.isNotBlank() && restoredEcdhPrivateKeys.containsKey(clean)
    }

    fun getExportableEcdhPrivateKey(accountId: String? = null): PrivateKey? {
        val clean = accountId?.trim().orEmpty()
        return if (clean.isNotBlank()) restoredEcdhPrivateKeys[clean] else null
    }

    fun getExportableSigningPrivateKey(accountId: String? = null): PrivateKey? {
        val clean = accountId?.trim().orEmpty()
        return if (clean.isNotBlank()) restoredSigningPrivateKeys[clean] else null
    }

    fun getExportableSelfStorageSecret(accountId: String? = null): ByteArray? {
        val clean = accountId?.trim().orEmpty()
        return if (clean.isNotBlank()) restoredSelfStorageSecrets[clean]?.copyOf() else null
    }

    fun getMyPublicKey(accountId: String? = null): PublicKey {
        val clean = accountId?.trim().orEmpty()
        if (clean.isNotBlank() && restoredEcdhPublicKeys.containsKey(clean)) {
            return restoredEcdhPublicKeys[clean]!!
        }
        synchronized(this) { ensureEcdhKeyPairLocked(accountId) }
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val alias = getKeyAlias(accountId)
        val cert = keyStore.getCertificate(alias)
            ?: if (accountId.isNullOrBlank()) keyStore.getCertificate(KEY_ALIAS) else null
            ?: throw IllegalStateException("Public key certificate not found for alias: $alias")
        return cert.publicKey
    }

    fun getMySigningPublicKey(accountId: String? = null): PublicKey {
        val clean = accountId?.trim().orEmpty()
        if (clean.isNotBlank() && restoredSigningPublicKeys.containsKey(clean)) {
            return restoredSigningPublicKeys[clean]!!
        }
        synchronized(this) { ensureSigningKeyPairLocked(accountId) }
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val alias = getSigningKeyAlias(accountId)
        val cert = keyStore.getCertificate(alias)
            ?: if (accountId.isNullOrBlank()) keyStore.getCertificate(SIGNING_KEY_ALIAS) else null
            ?: throw IllegalStateException("Signing key certificate not found for alias: $alias")
        return cert.publicKey
    }

    private fun getMyPrivateKey(accountId: String? = null): PrivateKey {
        val clean = accountId?.trim().orEmpty()
        if (clean.isNotBlank() && restoredEcdhPrivateKeys.containsKey(clean)) {
            return restoredEcdhPrivateKeys[clean]!!
        }
        synchronized(this) { ensureEcdhKeyPairLocked(accountId) }
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val alias = getKeyAlias(accountId)
        val key = keyStore.getKey(alias, null)
            ?: if (accountId.isNullOrBlank()) keyStore.getKey(KEY_ALIAS, null) else null
            ?: throw IllegalStateException("Private key not found for alias: $alias")
        return key as PrivateKey
    }

    private fun getMySigningPrivateKey(accountId: String? = null): PrivateKey {
        val clean = accountId?.trim().orEmpty()
        if (clean.isNotBlank() && restoredSigningPrivateKeys.containsKey(clean)) {
            return restoredSigningPrivateKeys[clean]!!
        }
        synchronized(this) { ensureSigningKeyPairLocked(accountId) }
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val alias = getSigningKeyAlias(accountId)
        val key = keyStore.getKey(alias, null)
            ?: if (accountId.isNullOrBlank()) keyStore.getKey(SIGNING_KEY_ALIAS, null) else null
            ?: throw IllegalStateException("Signing private key not found for alias: $alias")
        return key as PrivateKey
    }

    /**
     * Wipes byte array memory to mitigate forensic memory dumps.
     */
    fun zeroize(bytes: ByteArray?) {
        if (bytes != null) {
            Arrays.fill(bytes, 0.toByte())
        }
    }

    /**
     * Derives a 256-bit deterministic symmetric key for encrypting personal saved messages / notes to self.
     * Uses HMAC-SHA256 initialized from AndroidKeyStore over a fixed domain separator.
     * Strictly isolated per-account using hardware-backed Android KeyStore alias.
     */
    fun deriveSelfStorageSecret(accountId: String? = null): ByteArray {
        val clean = accountId?.trim().orEmpty()
        if (clean.isNotBlank() && restoredSelfStorageSecrets.containsKey(clean)) {
            return restoredSelfStorageSecrets[clean]!!.copyOf()
        }
        synchronized(this) { ensureSelfHmacKeyLocked(accountId) }
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val alias = getSelfHmacAlias(accountId)
        val key = keyStore.getKey(alias, null)
            ?: if (accountId.isNullOrBlank()) keyStore.getKey(SELF_STORAGE_HMAC_ALIAS, null) else null
            ?: throw IllegalStateException("Self-storage HMAC key not found for alias: $alias")
        val secretKey = key as javax.crypto.SecretKey
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(secretKey)
        val domainSeparator = "HEXSHARD_DETERMINISTIC_SELF_STORAGE_V3".toByteArray(Charsets.UTF_8)
        return mac.doFinal(domainSeparator)
    }

    /**
     * Derives shared secret with ANOTHER user's public key using ECDH.
     * Intermediate buffers are safely zeroized.
     * Keypair is strictly scoped to the requesting accountId.
     */
    fun deriveSharedSecret(otherPublicKey: PublicKey, accountId: String? = null): ByteArray {
        val myPublicKey = getMyPublicKey(accountId)
        if (otherPublicKey.encoded.contentEquals(myPublicKey.encoded)) {
            throw IllegalArgumentException(
                "SECURITY VIOLATION: Cannot derive shared secret using your own public key! " +
                "This breaks E2E encryption. Use the RECIPIENT's public key."
            )
        }

        val keyAgreement = KeyAgreement.getInstance(KEY_AGREEMENT_ALGORITHM)
        keyAgreement.init(getMyPrivateKey(accountId))
        keyAgreement.doPhase(otherPublicKey, true)
        val rawSecret = keyAgreement.generateSecret()
        
        return try {
            val messageDigest = MessageDigest.getInstance(HASH_ALGORITHM)
            messageDigest.digest(rawSecret)
        } finally {
            zeroize(rawSecret)
        }
    }

    /**
     * Derives a unique per-message ephemeral key using HMAC-SHA256 from the ECDH shared secret.
     * Provides per-message domain separation and nonce binding.
     * Note: Per-message key derivation from static ECDH shared secret; not a Double Ratchet PFS implementation.
     */
    fun deriveMessageKey(masterSecret: ByteArray, messageNonce: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(masterSecret, "HmacSHA256"))
        mac.update("HEXSHARD_MSG_KEY_V2".toByteArray(Charsets.UTF_8))
        return mac.doFinal(messageNonce.toByteArray(Charsets.UTF_8))
    }

    /**
     * v3 key schedule: separate AES-GCM encryption key with its own domain separator.
     * Never falls back to the raw shared secret — the KDF round is unconditional.
     */
    fun deriveEncryptionKey(masterSecret: ByteArray, messageNonce: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(masterSecret, "HmacSHA256"))
        mac.update("HEXSHARD_ENC_KEY_V3".toByteArray(Charsets.UTF_8))
        return mac.doFinal(messageNonce.toByteArray(Charsets.UTF_8))
    }

    /**
     * v3 key schedule: separate HMAC (integrity) key — one key must never serve both
     * GCM encryption and HMAC (v2 reused a single key for both).
     */
    fun deriveMacKey(masterSecret: ByteArray, messageNonce: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(masterSecret, "HmacSHA256"))
        mac.update("HEXSHARD_MAC_KEY_V3".toByteArray(Charsets.UTF_8))
        return mac.doFinal(messageNonce.toByteArray(Charsets.UTF_8))
    }

    /**
     * Signs data using the sender's private ECDSA key in hardware KeyStore.
     * Strictly uses the accountId-scoped signing key.
     */
    fun signData(data: ByteArray, accountId: String? = null): ByteArray {
        val signer = Signature.getInstance(SIGNING_ALGORITHM)
        signer.initSign(getMySigningPrivateKey(accountId))
        signer.update(data)
        return signer.sign()
    }

    /**
     * Verifies sender signature using the sender's public ECDSA key.
     */
    fun verifySignature(data: ByteArray, signature: ByteArray, senderPublicKey: PublicKey): Boolean {
        return try {
            val verifier = Signature.getInstance(SIGNING_ALGORITHM)
            verifier.initVerify(senderPublicKey)
            verifier.update(data)
            verifier.verify(signature)
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Encrypts data using AES-256-GCM with a random 96-bit IV.
     * Returns (IV, CipherText) pair. IV must be transmitted with ciphertext.
     * NEVER reuse the same IV with the same key!
     */
    fun encryptData(data: ByteArray, sharedSecret: ByteArray): Pair<ByteArray, ByteArray> {
        return encryptData(data, sharedSecret, null)
    }

    /**
     * AES-256-GCM with optional Additional Authenticated Data. The AAD is authenticated
     * by the GCM tag without being part of the ciphertext — use it to bind the payload
     * to its context (chat id, sender, recipient, message id).
     */
    fun encryptData(data: ByteArray, sharedSecret: ByteArray, aad: ByteArray?): Pair<ByteArray, ByteArray> {
        if (sharedSecret.size != 32) {
            throw IllegalArgumentException("Shared secret must be 256 bits (32 bytes), got ${sharedSecret.size}")
        }

        val secretKey = SecretKeySpec(sharedSecret, 0, 32, "AES")
        val cipher = Cipher.getInstance(ENCRYPTION_ALGORITHM)

        // Generate cryptographically secure random 96-bit IV (12 bytes)
        val iv = ByteArray(12)
        SecureRandom().nextBytes(iv)

        val spec = GCMParameterSpec(128, iv)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, spec)
        if (aad != null) cipher.updateAAD(aad)
        val cipherText = cipher.doFinal(data)

        return Pair(iv, cipherText)
    }

    /**
     * Decrypts data encrypted with encryptData().
     * Throws exception on authentication failure (GCM tag mismatch = tampering detected).
     */
    fun decryptData(iv: ByteArray, cipherText: ByteArray, sharedSecret: ByteArray): ByteArray {
        return decryptData(iv, cipherText, sharedSecret, null)
    }

    /** AES-256-GCM decryption with optional AAD; must mirror the encryption call exactly. */
    fun decryptData(iv: ByteArray, cipherText: ByteArray, sharedSecret: ByteArray, aad: ByteArray?): ByteArray {
        if (iv.size != 12) {
            throw IllegalArgumentException("IV must be 96 bits (12 bytes), got ${iv.size}")
        }
        if (sharedSecret.size != 32) {
            throw IllegalArgumentException("Shared secret must be 256 bits (32 bytes), got ${sharedSecret.size}")
        }

        val secretKey = SecretKeySpec(sharedSecret, 0, 32, "AES")
        val cipher = Cipher.getInstance(ENCRYPTION_ALGORITHM)
        val spec = GCMParameterSpec(128, iv)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
        if (aad != null) cipher.updateAAD(aad)

        // Will throw AEADBadTagException if tag verification fails (message tampered)
        return cipher.doFinal(cipherText)
    }

    fun encryptMessage(plainText: String, sharedSecret: ByteArray): Pair<ByteArray, ByteArray> {
        return encryptData(plainText.toByteArray(Charsets.UTF_8), sharedSecret)
    }

    /** v3: encrypt with context binding (AAD). */
    fun encryptMessage(plainText: String, sharedSecret: ByteArray, aad: ByteArray): Pair<ByteArray, ByteArray> {
        return encryptData(plainText.toByteArray(Charsets.UTF_8), sharedSecret, aad)
    }

    fun decryptMessage(iv: ByteArray, cipherText: ByteArray, sharedSecret: ByteArray): String {
        val plainTextBytes = decryptData(iv, cipherText, sharedSecret)
        return String(plainTextBytes, Charsets.UTF_8)
    }

    /** v3: decrypt with context binding (AAD). */
    fun decryptMessage(iv: ByteArray, cipherText: ByteArray, sharedSecret: ByteArray, aad: ByteArray): String {
        val plainTextBytes = decryptData(iv, cipherText, sharedSecret, aad)
        return String(plainTextBytes, Charsets.UTF_8)
    }

    fun toBase64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    fun fromBase64(str: String): ByteArray = Base64.getDecoder().decode(str)

    /**
     * Creates HMAC-SHA256 over combined (IV + CipherText).
     */
    fun createHMAC(data: ByteArray, key: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /**
     * Constant-time verification of HMAC to prevent timing side-channel attacks.
     */
    fun verifyHMAC(data: ByteArray, hmac: ByteArray, key: ByteArray): Boolean {
        val computed = createHMAC(data, key)
        return MessageDigest.isEqual(computed, hmac)
    }

    /**
     * Securely deletes cryptographic keypairs from AndroidKeyStore upon account deletion.
     * Also wipes the in-memory restored-key caches: getMyPrivateKey prefers them over
     * the keystore, so without this wipe exported keys would keep working after logout.
     */
    fun deleteKeys(accountId: String? = null) {
        synchronized(this) {
            try {
                val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                val aliasesToDelete = mutableListOf<String>()
                if (!accountId.isNullOrBlank()) {
                    aliasesToDelete.add(getKeyAlias(accountId))
                    aliasesToDelete.add(getSigningKeyAlias(accountId))
                    aliasesToDelete.add(getSelfHmacAlias(accountId))
                } else {
                    aliasesToDelete.add(KEY_ALIAS)
                    aliasesToDelete.add(SIGNING_KEY_ALIAS)
                    aliasesToDelete.add(SELF_STORAGE_HMAC_ALIAS)
                }
                for (alias in aliasesToDelete.distinct()) {
                    if (keyStore.containsAlias(alias)) {
                        keyStore.deleteEntry(alias)
                    }
                }
            } catch (e: Exception) {
                timber.log.Timber.w(e, "Error deleting cryptographic keys from AndroidKeyStore")
            } finally {
                // Wipe restored/exported key material from memory (account-scoped or all)
                if (accountId.isNullOrBlank()) {
                    restoredEcdhPrivateKeys.clear()
                    restoredEcdhPublicKeys.clear()
                    restoredSigningPrivateKeys.clear()
                    restoredSigningPublicKeys.clear()
                    restoredSelfStorageSecrets.values.forEach { zeroize(it) }
                    restoredSelfStorageSecrets.clear()
                } else {
                    val clean = accountId.trim()
                    restoredEcdhPrivateKeys.remove(clean)
                    restoredEcdhPublicKeys.remove(clean)
                    restoredSigningPrivateKeys.remove(clean)
                    restoredSigningPublicKeys.remove(clean)
                    restoredSelfStorageSecrets.remove(clean)?.let { zeroize(it) }
                }
            }
        }
    }
}
