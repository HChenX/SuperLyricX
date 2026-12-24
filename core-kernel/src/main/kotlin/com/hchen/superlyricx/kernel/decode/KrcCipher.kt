package com.hchen.superlyricx.kernel.decode

/**
 * KuGou KRC payload decryptor (magic "krc1" + 16-byte XOR + zlib).
 */
object KrcCipher {
    private val KRC_KEY = byteArrayOf(
        0x40, 0x47, 0x61, 0x77, 0x5e, 0x32, 0x74, 0x47,
        0x51, 0x36, 0x31, 0x2d, 0xce.toByte(), 0xd2.toByte(), 0x6e, 0x69,
    )
    private val KRC_MAGIC = byteArrayOf(0x6b, 0x72, 0x63, 0x31)

    @JvmStatic
    fun hasKrcMagic(bytes: ByteArray?): Boolean {
        if (bytes == null || bytes.size <= KRC_MAGIC.size) return false
        for (i in KRC_MAGIC.indices) {
            if (bytes[i] != KRC_MAGIC[i]) return false
        }
        return true
    }

    @JvmStatic
    @Throws(DecodeException::class)
    fun decrypt(krcBytes: ByteArray?): String {
        if (krcBytes == null || krcBytes.isEmpty()) {
            throw DecodeException("empty krc payload")
        }
        if (!hasKrcMagic(krcBytes)) {
            return String(krcBytes, Charsets.UTF_8)
        }
        val payload = ByteArray(krcBytes.size - KRC_MAGIC.size)
        for (i in payload.indices) {
            payload[i] = (krcBytes[i + KRC_MAGIC.size].toInt() xor KRC_KEY[i % KRC_KEY.size].toInt()).toByte()
        }
        return Zlib.inflateToString(payload)
    }
}
