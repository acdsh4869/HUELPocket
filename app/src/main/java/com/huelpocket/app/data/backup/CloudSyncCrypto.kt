package com.huelpocket.app.data.backup

import kotlinx.serialization.Serializable
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 端到端加密云同步的本地密码学原语。
 *
 * 设计要点：
 * - 恢复码由 16 位无歧义 Base32 字符构成（80 bit 真随机熵），格式 `HP-XXXX-XXXX-XXXX-XXXX`。
 * - 由恢复码通过域隔离 SHA-256 派生三把互不相关的密钥：
 *   1. `syncId`：服务端主键（URL 路径）；
 *   2. `authToken`：服务端鉴权令牌（放 Header，服务端仅存其 SHA-256 摘要）；
 *   3. `aesKeyBytes`：256-bit AES-GCM 加密密钥，**永远不离开本机**。
 * - 明文 JSON 先 GZIP 压缩再 AES-256-GCM 加密，体积缩小约 5～10 倍且防篡改。
 */
object CloudSyncCrypto {

    private const val ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val CODE_LENGTH = 16
    private const val MIN_NORMALIZED_LENGTH = 12
    private const val MAX_NORMALIZED_LENGTH = 64
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    const val ENVELOPE_VERSION = 1
    const val ENVELOPE_ALG = "AES-256-GCM+GZIP"

    private val secureRandom = SecureRandom()

    data class DerivedKeys(
        val canonicalCode: String,
        val displayCode: String,
        val syncId: String,
        val authToken: String,
        val aesKeyBytes: ByteArray,
    )

    @Serializable
    data class EncryptedEnvelope(
        val v: Int = ENVELOPE_VERSION,
        val alg: String = ENVELOPE_ALG,
        val iv: String,
        val ct: String,
        val clientUpdatedAt: Long = 0L,
        val serverUpdatedAt: Long = 0L,
        val sizeBytes: Int = 0,
    )

    /** 生成新的高熵恢复码：`HP-XXXX-XXXX-XXXX-XXXX` */
    fun generateRecoveryCode(random: SecureRandom = secureRandom): String {
        val sb = StringBuilder(CODE_LENGTH)
        repeat(CODE_LENGTH) {
            sb.append(ALPHABET[random.nextInt(ALPHABET.length)])
        }
        return formatRecoveryCode(sb.toString())
    }

    /**
     * 归一化用户粘贴/手输的恢复码：去空白与连字符、转大写、去可选 `HP` 前缀。
     * 不合法返回 `null`。
     */
    fun normalizeRecoveryCode(raw: String): String? {
        val stripped = buildString {
            raw.trim().uppercase().forEach { ch ->
                if (ch.isLetterOrDigit()) append(ch)
            }
        }
        val withoutPrefix = if (stripped.startsWith("HP") && stripped.length >= CODE_LENGTH + 2) {
            stripped.removePrefix("HP")
        } else {
            stripped
        }
        if (withoutPrefix.length !in MIN_NORMALIZED_LENGTH..MAX_NORMALIZED_LENGTH) return null
        return withoutPrefix
    }

    /** 格式化展示：16 位标准码按 `HP-XXXX-XXXX-XXXX-XXXX` 分组 */
    fun formatRecoveryCode(normalized: String): String {
        if (normalized.length == CODE_LENGTH) {
            return "HP-" + normalized.chunked(4).joinToString("-")
        }
        return normalized
    }

    /** 脱敏展示，例如 `HP-••••-••••-••••-9X2A` */
    fun maskRecoveryCode(code: String): String {
        val normalized = normalizeRecoveryCode(code) ?: return "••••"
        val tail = normalized.takeLast(4)
        return if (normalized.length == CODE_LENGTH) {
            "HP-••••-••••-••••-$tail"
        } else {
            "••••$tail"
        }
    }

    fun deriveKeys(rawRecoveryCode: String): DerivedKeys {
        val canonical = normalizeRecoveryCode(rawRecoveryCode)
            ?: throw IllegalArgumentException("恢复码格式不正确（请粘贴完整的 HP-XXXX-... 恢复码）")
        val syncId = sha256Hex("huelpocket-sync-id-v1:$canonical")
        val authToken = sha256Hex("huelpocket-sync-auth-v1:$canonical")
        val aesKey = sha256Bytes("huelpocket-sync-aes-v1:$canonical")
        return DerivedKeys(
            canonicalCode = canonical,
            displayCode = formatRecoveryCode(canonical),
            syncId = syncId,
            authToken = authToken,
            aesKeyBytes = aesKey,
        )
    }

    fun encryptPayload(
        plaintextJson: String,
        aesKeyBytes: ByteArray,
        clientUpdatedAt: Long = System.currentTimeMillis(),
        random: SecureRandom = secureRandom,
    ): EncryptedEnvelope {
        val compressed = gzip(plaintextJson.toByteArray(Charsets.UTF_8))
        val iv = ByteArray(GCM_IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(aesKeyBytes, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, iv),
        )
        val ciphertext = cipher.doFinal(compressed)
        val b64 = Base64.getEncoder()
        return EncryptedEnvelope(
            v = ENVELOPE_VERSION,
            alg = ENVELOPE_ALG,
            iv = b64.encodeToString(iv),
            ct = b64.encodeToString(ciphertext),
            clientUpdatedAt = clientUpdatedAt,
        )
    }

    @Throws(GeneralSecurityException::class)
    fun decryptPayload(
        envelope: EncryptedEnvelope,
        aesKeyBytes: ByteArray,
    ): String {
        require(envelope.v == ENVELOPE_VERSION) { "不支持的云备份版本 v${envelope.v}" }
        val decoder = Base64.getDecoder()
        val iv = decoder.decode(envelope.iv)
        val ciphertext = decoder.decode(envelope.ct)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(aesKeyBytes, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, iv),
        )
        val plainBytes = cipher.doFinal(ciphertext)
        val jsonBytes = if (envelope.alg.contains("GZIP", ignoreCase = true)) {
            gunzip(plainBytes)
        } else {
            plainBytes
        }
        return jsonBytes.toString(Charsets.UTF_8)
    }

    private fun gzip(input: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(input) }
        return bos.toByteArray()
    }

    private fun gunzip(input: ByteArray): ByteArray {
        return GZIPInputStream(ByteArrayInputStream(input)).use { it.readBytes() }
    }

    private fun sha256Bytes(text: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))

    private fun sha256Hex(text: String): String =
        sha256Bytes(text).joinToString("") { "%02x".format(it) }
}
