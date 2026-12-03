package com.aline.jier.jier

import android.util.Base64
import com.aline.esa.crypto.SecureMessageCipher
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class VaultCipher(
    private val secureRandom: SecureRandom = SecureRandom(),
    private val legacyCipher: SecureMessageCipher = SecureMessageCipher()
) {
    fun encrypt(payload: String, passphrase: String): String {
        require(payload.isNotBlank()) { "原文不能为空。" }
        require(passphrase.isNotBlank()) { "口令不能为空。" }

        val salt = ByteArray(SALT_LENGTH).also(secureRandom::nextBytes)
        val iv = ByteArray(IV_LENGTH).also(secureRandom::nextBytes)
        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        val encrypted = cipher.doFinal(payload.toByteArray(StandardCharsets.UTF_8))
        val packed = ByteArray(salt.size + iv.size + encrypted.size)
        salt.copyInto(packed, 0)
        iv.copyInto(packed, salt.size)
        encrypted.copyInto(packed, salt.size + iv.size)
        return PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    fun decrypt(cipherText: String, passphrase: String): String {
        require(cipherText.isNotBlank()) { "密文不能为空。" }
        require(passphrase.isNotBlank()) { "口令不能为空。" }

        return if (cipherText.startsWith(PREFIX)) {
            decryptStandard(cipherText.removePrefix(PREFIX), passphrase)
        } else {
            legacyCipher.decryptFromTraditionalChinese(cipherText, passphrase)
        }
    }

    private fun decryptStandard(encodedPayload: String, passphrase: String): String {
        val packed = Base64.decode(encodedPayload, Base64.NO_WRAP)
        require(packed.size > SALT_LENGTH + IV_LENGTH + MIN_CIPHER_LENGTH) { "密文结构不完整。" }
        val salt = packed.copyOfRange(0, SALT_LENGTH)
        val iv = packed.copyOfRange(SALT_LENGTH, SALT_LENGTH + IV_LENGTH)
        val encrypted = packed.copyOfRange(SALT_LENGTH + IV_LENGTH, packed.size)
        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        return String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val factory = runCatching {
            SecretKeyFactory.getInstance(PBKDF2_SHA256)
        }.getOrElse {
            SecretKeyFactory.getInstance(PBKDF2_SHA1)
        }
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        return SecretKeySpec(factory.generateSecret(spec).encoded, KEY_ALGORITHM)
    }

    // ── Mode 2 Zero-Knowledge Key Envelope & Recovery Private Key ─────────

    data class GeneratedKeyBundle(
        val masterKey: String,
        val recoveryKey: String,
        val wrappedByPassword: String,
        val wrappedByRecovery: String,
        val recoveryAuthToken: String,
    )

    fun generateMasterKey(): String {
        val raw = ByteArray(32).also(secureRandom::nextBytes)
        return Base64.encodeToString(raw, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun generateRecoveryKey(): String {
        val bytes = ByteArray(40).also(secureRandom::nextBytes)
        val chars = CharArray(bytes.size) { i ->
            RECOVERY_ALPHABET[(bytes[i].toInt() and 0xFF) % RECOVERY_ALPHABET.length]
        }
        return (0 until chars.size step 5).joinToString("-", prefix = "ZZRK-") { start ->
            String(chars, start, 5)
        }
    }

    fun normalizeRecoveryKey(raw: String): String {
        val cleaned = raw.trim().uppercase().replace(Regex("[^A-Z0-9]"), "")
        val body = if (cleaned.startsWith("ZZRK")) cleaned.removePrefix("ZZRK") else cleaned
        require(body.length >= 32) { "恢复私钥格式不正确（应为 ZZRK- 开头完整私钥）" }
        return "ZZRK-$body"
    }

    private fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { b -> "%02x".format(b) }
    }

    private fun derivePasswordWrapSecret(password: String): String =
        sha256Hex("zz-local-pass-kek-v1:$password")

    fun deriveRecoverySecrets(recoveryKey: String): Pair<String, String> {
        val norm = normalizeRecoveryKey(recoveryKey)
        val wrapSecret = sha256Hex("zz-rec-wrap-v1:$norm")
        val authToken = sha256Hex("zz-rec-auth-v1:$norm")
        return wrapSecret to authToken
    }

    fun wrapMasterKeyWithPassword(masterKey: String, password: String): String {
        val payload = JSONObject().put("v", 1).put("k", masterKey).toString()
        return encrypt(payload, derivePasswordWrapSecret(password))
    }

    fun unwrapMasterKeyWithPassword(wrappedByPassword: String, password: String): String {
        return runCatching {
            val plain = decrypt(wrappedByPassword, derivePasswordWrapSecret(password))
            JSONObject(plain).getString("k").takeIf { it.isNotBlank() } ?: error("Empty key")
        }.getOrElse {
            throw IllegalStateException("无法用登录密码解封本地主密钥")
        }
    }

    fun unwrapMasterKeyWithRecoveryKey(wrappedByRecovery: String, recoveryKey: String): String {
        val (wrapSecret, _) = deriveRecoverySecrets(recoveryKey)
        return runCatching {
            val plain = decrypt(wrappedByRecovery, wrapSecret)
            JSONObject(plain).getString("k").takeIf { it.isNotBlank() } ?: error("Empty key")
        }.getOrElse {
            throw IllegalStateException("恢复私钥解密失败，请核对是否完整输入")
        }
    }

    fun createAccountKeyBundle(password: String): GeneratedKeyBundle {
        val masterKey = generateMasterKey()
        val recoveryKey = generateRecoveryKey()
        val (wrapSecret, authToken) = deriveRecoverySecrets(recoveryKey)
        val wrappedByPassword = wrapMasterKeyWithPassword(masterKey, password)
        val wrappedByRecovery = encrypt(JSONObject().put("v", 1).put("k", masterKey).toString(), wrapSecret)
        return GeneratedKeyBundle(
            masterKey = masterKey,
            recoveryKey = recoveryKey,
            wrappedByPassword = wrappedByPassword,
            wrappedByRecovery = wrappedByRecovery,
            recoveryAuthToken = authToken,
        )
    }

    private companion object {
        const val RECOVERY_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
        const val PREFIX = "cx2:"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_ALGORITHM = "AES"
        const val PBKDF2_SHA256 = "PBKDF2WithHmacSHA256"
        const val PBKDF2_SHA1 = "PBKDF2WithHmacSHA1"
        const val PBKDF2_ITERATIONS = 210_000
        const val KEY_LENGTH_BITS = 256
        const val GCM_TAG_LENGTH_BITS = 128
        const val SALT_LENGTH = 16
        const val IV_LENGTH = 12
        const val MIN_CIPHER_LENGTH = 16
    }
}
