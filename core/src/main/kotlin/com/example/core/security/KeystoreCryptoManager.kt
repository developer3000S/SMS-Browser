package com.example.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore cryptography manager for TDLib session encryption keys,
 * encrypted database backups, and salted admin PIN verification.
 */
class KeystoreCryptoManager(
  private val keyAlias: String = "sms_browser_master_aes_key",
) {
  private val secureRandom = SecureRandom()

  fun encrypt(plaintext: ByteArray): String {
    val key = getOrCreateAesKey()
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key)
    val iv = cipher.iv
    val ciphertext = cipher.doFinal(plaintext)
    val combined = ByteArray(1 + iv.size + ciphertext.size)
    combined[0] = iv.size.toByte()
    System.arraycopy(iv, 0, combined, 1, iv.size)
    System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
    return Base64.encodeToString(combined, Base64.NO_WRAP)
  }

  fun decrypt(encodedPayload: String): ByteArray {
    val combined = Base64.decode(encodedPayload, Base64.NO_WRAP)
    val ivLen = combined[0].toInt() and 0xFF
    val iv = combined.copyOfRange(1, 1 + ivLen)
    val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
    val key = getOrCreateAesKey()
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
    return cipher.doFinal(ciphertext)
  }

  fun generateOrLoadTdLibEncryptionKey(existingEncryptedKey: String?): Pair<ByteArray, String> {
    if (!existingEncryptedKey.isNullOrBlank()) {
      return runCatching {
        val raw = decrypt(existingEncryptedKey)
        raw to existingEncryptedKey
      }.getOrNull() ?: createNewTdKey()
    }
    return createNewTdKey()
  }

  private fun createNewTdKey(): Pair<ByteArray, String> {
    val raw = ByteArray(32)
    secureRandom.nextBytes(raw)
    val wrapped = encrypt(raw)
    return raw to wrapped
  }

  fun createSaltedPinHash(pin: String): Pair<String, String> {
    val salt = ByteArray(16)
    secureRandom.nextBytes(salt)
    val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
    val hash = hashWithSalt(pin, salt)
    return hash to saltB64
  }

  fun verifyPin(pin: String, expectedHash: String, saltB64: String): Boolean {
    val salt = Base64.decode(saltB64, Base64.NO_WRAP)
    val candidate = hashWithSalt(pin, salt)
    return MessageDigest.isEqual(candidate.toByteArray(), expectedHash.toByteArray())
  }

  private fun hashWithSalt(pin: String, salt: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256")
    var input = salt + pin.toByteArray(Charsets.UTF_8)
    repeat(1_000) {
      input = digest.digest(input)
    }
    return Base64.encodeToString(input, Base64.NO_WRAP)
  }

  private fun getOrCreateAesKey(): SecretKey {
    val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    val existing = keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
    if (existing != null) return existing.secretKey

    val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    val spec = KeyGenParameterSpec.Builder(
      keyAlias,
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
