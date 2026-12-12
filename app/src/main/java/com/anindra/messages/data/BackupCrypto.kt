package com.anindra.messages.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Three formats, one file shape:
 *  - PIN-protected v2 (new): `"MSP\x02" | iterations(4, BE) | salt | iv | AES-256-GCM`
 *    Key = PBKDF2(pin, salt, iterations). Portable — survives reinstall / new device.
 *  - PIN-protected v1 (legacy, decrypt only): `"MSP\x01" | salt | iv | AES-256-GCM`
 *    Fixed [V1_ITERATIONS]; a 4-digit PIN from an old backup still imports.
 *  - Legacy device-bound: `iv | AES-256-GCM ciphertext`, key = Android Keystore.
 *    Kept so backups made before the PIN feature still import.
 *
 * New backups require a 6-digit PIN ([isValidPin]); decrypt accepts any PIN
 * string, because the GCM tag, not a length check, decides correctness — that
 * is what keeps v1 backups with a 4-digit PIN readable.
 */
object BackupCrypto {

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "messages_backup_key"
    private const val GCM_IV_LENGTH = 12
    private const val GCM_TAG_LENGTH = 128
    private const val PIN_MAGIC_LENGTH = 4
    private const val PIN_SALT_LENGTH = 16
    private const val PIN_MAX_DIGITS = 16

    /** Minimum PIN length for a NEW backup. Import has no minimum (above). */
    const val PIN_MIN_DIGITS = 6

    /** PBKDF2 iterations written into every new (v2) backup. */
    const val CURRENT_ITERATIONS = 600_000

    private const val V1_ITERATIONS = 120_000

    // A stored count outside this band is a corrupt/hostile header, not a
    // backup: refusing it keeps a crafted file from pinning a core forever.
    private const val MIN_STORED_ITERATIONS = 100_000
    private const val MAX_STORED_ITERATIONS = 5_000_000

    private val PIN_MAGIC_V1 = byteArrayOf('M'.code.toByte(), 'S'.code.toByte(), 'P'.code.toByte(), 1)
    private val PIN_MAGIC_V2 = byteArrayOf('M'.code.toByte(), 'S'.code.toByte(), 'P'.code.toByte(), 2)
    // Retained name for the current format; isPinMagic accepts v1 too (below).
    private val PIN_MAGIC = PIN_MAGIC_V2
    private val secureRandom = SecureRandom()

    fun isValidPin(pin: String): Boolean =
        pin.length in PIN_MIN_DIGITS..PIN_MAX_DIGITS && pin.all { it.isDigit() }

    fun isV1PinMagic(magic: ByteArray): Boolean =
        magic.size == PIN_MAGIC_LENGTH && magic.contentEquals(PIN_MAGIC_V1)

    fun isV2PinMagic(magic: ByteArray): Boolean =
        magic.size == PIN_MAGIC_LENGTH && magic.contentEquals(PIN_MAGIC_V2)

    /** True for either PIN format, so format sniffing routes both to PIN. */
    fun isPinMagic(magic: ByteArray): Boolean = isV1PinMagic(magic) || isV2PinMagic(magic)

    private fun readFully(input: InputStream, target: ByteArray): Boolean {
        var read = 0
        while (read < target.size) {
            val n = input.read(target, read, target.size - read)
            if (n <= 0) return false
            read += n
        }
        return true
    }

    /** Bytes written, so a truncated export can be reported rather than saved. */
    fun encryptWithPin(input: InputStream, output: OutputStream, pin: String): Long {
        require(isValidPin(pin)) { "PIN must be at least $PIN_MIN_DIGITS digits" }
        val salt = ByteArray(PIN_SALT_LENGTH).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(pin, salt, CURRENT_ITERATIONS))
        var written = 0L
        fun emit(bytes: ByteArray?) {
            if (bytes == null) return
            output.write(bytes)
            written += bytes.size
        }
        emit(PIN_MAGIC)
        emit(
            byteArrayOf(
                (CURRENT_ITERATIONS ushr 24).toByte(),
                (CURRENT_ITERATIONS ushr 16).toByte(),
                (CURRENT_ITERATIONS ushr 8).toByte(),
                CURRENT_ITERATIONS.toByte(),
            )
        )
        emit(salt)
        emit(cipher.iv)
        val buf = ByteArray(8192)
        var read: Int
        while (input.read(buf).also { read = it } != -1) {
            emit(cipher.update(buf, 0, read))
        }
        // GCM emits nothing on doFinal() when input was fully flushed by
        // update() (provider returns null instead of an empty array).
        emit(cipher.doFinal())
        return written
    }

    /** False when the stream is not PIN-encrypted, is truncated, or the PIN is
     *  wrong (GCM auth rejects the tag). Accepts both the v2 and the v1 header. */
    fun decryptWithPin(input: InputStream, output: OutputStream, pin: String): Boolean {
        return try {
            val magic = ByteArray(PIN_MAGIC_LENGTH)
            if (!readFully(input, magic)) return false
            val iterations: Int
            when {
                isV2PinMagic(magic) -> {
                    val count = ByteArray(4)
                    if (!readFully(input, count)) return false
                    iterations = ((count[0].toInt() and 0xFF) shl 24) or
                        ((count[1].toInt() and 0xFF) shl 16) or
                        ((count[2].toInt() and 0xFF) shl 8) or
                        (count[3].toInt() and 0xFF)
                    if (iterations !in MIN_STORED_ITERATIONS..MAX_STORED_ITERATIONS) return false
                }
                isV1PinMagic(magic) -> iterations = V1_ITERATIONS
                else -> return false
            }
            val salt = ByteArray(PIN_SALT_LENGTH)
            if (!readFully(input, salt)) return false
            val iv = ByteArray(GCM_IV_LENGTH)
            if (!readFully(input, iv)) return false
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                deriveKey(pin, salt, iterations),
                GCMParameterSpec(GCM_TAG_LENGTH, iv)
            )
            val buf = ByteArray(8192 + GCM_TAG_LENGTH)
            var read: Int
            while (input.read(buf).also { read = it } != -1) {
                cipher.update(buf, 0, read)?.let { output.write(it) }
            }
            cipher.doFinal()?.let { output.write(it) }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun deriveKey(pin: String, salt: ByteArray, iterations: Int): SecretKey {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
        val secret = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec)
        return SecretKeySpec(secret.encoded, "AES")
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        keyStore.getEntry(KEY_ALIAS, null)?.let {
            return (it as KeyStore.SecretKeyEntry).secretKey
        }
        val kg = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE
        )
        kg.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    /** Legacy Keystore-bound decrypt for pre-PIN backups. */
    fun decrypt(input: InputStream, output: OutputStream): Boolean {
        return try {
            val iv = ByteArray(GCM_IV_LENGTH)
            if (input.read(iv) != GCM_IV_LENGTH) return false
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val spec = GCMParameterSpec(GCM_TAG_LENGTH, iv)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), spec)
            val buf = ByteArray(8192 + GCM_TAG_LENGTH)
            var read: Int
            while (input.read(buf).also { read = it } != -1) {
                cipher.update(buf, 0, read)?.let { output.write(it) }
            }
            cipher.doFinal()?.let { output.write(it) }
            true
        } catch (_: Exception) {
            false
        }
    }
}
