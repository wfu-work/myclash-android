package com.myclash.android.common.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object VaultCrypto {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KEY_BYTES = 32
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val MASTER_KEY_ALIAS = "com.myclash.android.vault.master.v1"

    private val secureRandom = SecureRandom()

    fun generateRawKey(): ByteArray = ByteArray(KEY_BYTES).also { secureRandom.nextBytes(it) }

    fun seal(rawKey32: ByteArray, plaintext: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        require(rawKey32.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(rawKey32, "AES"), GCMParameterSpec(TAG_BITS, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        return ByteArray(iv.size + ciphertext.size).also { out ->
            System.arraycopy(iv, 0, out, 0, iv.size)
            System.arraycopy(ciphertext, 0, out, iv.size, ciphertext.size)
        }
    }

    fun open(rawKey32: ByteArray, sealedBlob: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        require(rawKey32.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
        require(sealedBlob.size >= IV_BYTES + TAG_BITS / 8) { "Ciphertext blob truncated" }
        val iv = sealedBlob.copyOfRange(0, IV_BYTES)
        val ciphertext = sealedBlob.copyOfRange(IV_BYTES, sealedBlob.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(rawKey32, "AES"), GCMParameterSpec(TAG_BITS, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    /**
     * Loads or creates a 32-byte Data Encryption Key (DEK) wrapped by a non-exportable
     * Android Keystore hardware AES-256-GCM master key.
     */
    @Synchronized
    fun loadOrCreateHardwareWrappedDek(wrappedDekFile: File): ByteArray {
        val masterKey = getOrCreateKeystoreMasterKey()
        if (wrappedDekFile.exists()) {
            val wrapped = wrappedDekFile.readBytes()
            require(wrapped.size > IV_BYTES) { "Corrupted wrapped DEK file" }
            val iv = wrapped.copyOfRange(0, IV_BYTES)
            val enc = wrapped.copyOfRange(IV_BYTES, wrapped.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, masterKey, GCMParameterSpec(TAG_BITS, iv))
            return cipher.doFinal(enc)
        }

        val dek = generateRawKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, masterKey)
        val iv = cipher.iv
        val enc = cipher.doFinal(dek)
        val payload = ByteArray(iv.size + enc.size).also { out ->
            System.arraycopy(iv, 0, out, 0, iv.size)
            System.arraycopy(enc, 0, out, iv.size, enc.size)
        }
        wrappedDekFile.parentFile?.mkdirs()
        val tmpFile = File(wrappedDekFile.parentFile, "${wrappedDekFile.name}.tmp")
        tmpFile.writeBytes(payload)
        if (!tmpFile.renameTo(wrappedDekFile)) {
            wrappedDekFile.writeBytes(payload)
            tmpFile.delete()
        }
        return dek
    }

    private fun getOrCreateKeystoreMasterKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getEntry(MASTER_KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            MASTER_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }
}
