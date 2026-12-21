package com.cerulite.music.player

import android.util.Base64
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.tan

/**
 * QMC v2 流密码解密器（酷我 mflac / QQ 音乐 qmcflac2 通用）。
 *
 * 算法与开源 QMCDecode / unlock-music 一致，已用真实 ekey + 加密样本验证可解出 fLaC 头：
 *   1) ekey(base64) -> TEA(CBC 变体) 派生出 512 字节 originKey
 *   2) 音频按绝对偏移流式解密：前 128 字节用首段异或，其后按 5120 字节分段走 RC4 变体
 * 纯 Kotlin 实现，不依赖任何原生 so / 第三方库。
 */
internal object QmcDecryptor {

    private const val DELTA = 0x9E3779B9L
    private const val MASK = 0xFFFFFFFFL
    private const val FIRST_SEGMENT = 0x80          // 128
    private const val SEGMENT = 0x1400              // 5120
    private const val SALT_LENGTH = 2
    private const val ZERO_LENGTH = 7

    /** 从 base64 ekey 构造可按偏移解密的 cipher；失败返回 null。 */
    fun cipher(ekeyBase64: String?): Rc4Cipher? {
        if (ekeyBase64.isNullOrBlank()) return null
        return try {
            val key = deriveKey(ekeyBase64)
            if (key.isEmpty()) null else Rc4Cipher(key)
        } catch (_: Exception) {
            null
        }
    }

    private fun simpleMakeKey(seed: Int, length: Int): ByteArray =
        ByteArray(length) { i -> (abs(tan(seed + i * 0.1) * 100.0)).toLong().toByte() }

    private fun teaDecryptBlock(src: ByteArray, key: ByteArray): ByteArray {
        var v0 = be32(src, 0)
        var v1 = be32(src, 4)
        val k0 = be32(key, 0); val k1 = be32(key, 4)
        val k2 = be32(key, 8); val k3 = be32(key, 12)
        var sum = (DELTA * 16L) and MASK
        repeat(16) {
            val t1 = ((((v0 shl 4) and MASK) + k2) and MASK) xor
                    ((v0 + sum) and MASK) xor
                    ((((v0 shr 5) and MASK) + k3) and MASK)
            v1 = (v1 - t1) and MASK
            val t0 = ((((v1 shl 4) and MASK) + k0) and MASK) xor
                    ((v1 + sum) and MASK) xor
                    ((((v1 shr 5) and MASK) + k1) and MASK)
            v0 = (v0 - t0) and MASK
            sum = (sum - DELTA) and MASK
        }
        val out = ByteArray(8)
        putBe32(out, 0, v0); putBe32(out, 4, v1)
        return out
    }

    private fun deriveKey(ekeyBase64: String): ByteArray {
        val raw = Base64.decode(ekeyBase64.trim(), Base64.DEFAULT)
        if (raw.size < 16) return ByteArray(0)

        val simple = simpleMakeKey(106, 8)
        val teaKey = ByteArray(16)
        for (i in 0 until 8) {
            teaKey[i * 2] = simple[i]
            teaKey[i * 2 + 1] = raw[i]
        }

        val inbuf = raw.copyOfRange(8, raw.size)
        var temp = teaDecryptBlock(inbuf.copyOfRange(0, 8), teaKey)
        val padding = temp[0].toInt() and 0x7
        val outputLength = inbuf.size - 1 - padding - SALT_LENGTH - ZERO_LENGTH
        if (outputLength <= 0) return ByteArray(0)

        var ivPrev = ByteArray(8)
        var ivCur = inbuf.copyOfRange(0, 8)
        var pos = 8

        fun cryptBlock() {
            ivPrev = ivCur
            ivCur = inbuf.copyOfRange(pos, pos + 8)
            for (j in 0 until 8) temp[j] = (temp[j].toInt() xor ivCur[j].toInt()).toByte()
            temp = teaDecryptBlock(temp, teaKey)
            pos += 8
        }

        val out = ByteArray(outputLength)
        var idx = 1 + padding
        var saltIndex = 1
        while (saltIndex <= SALT_LENGTH) {
            if (idx < 8) { idx++; saltIndex++ } else { cryptBlock(); idx = 0 }
        }
        var opos = 0
        while (opos < outputLength) {
            if (idx < 8) {
                out[opos] = (temp[idx].toInt() xor ivPrev[idx].toInt()).toByte()
                opos++; idx++
            } else {
                cryptBlock(); idx = 0
            }
        }
        // newKey = raw[0..7] + subBuffer
        val result = ByteArray(8 + outputLength)
        System.arraycopy(raw, 0, result, 0, 8)
        System.arraycopy(out, 0, result, 8, outputLength)
        return result
    }

    private fun be32(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFF) shl 24) or
        ((b[off + 1].toLong() and 0xFF) shl 16) or
        ((b[off + 2].toLong() and 0xFF) shl 8) or
        (b[off + 3].toLong() and 0xFF)

    private fun putBe32(b: ByteArray, off: Int, v: Long) {
        b[off] = ((v shr 24) and 0xFF).toByte()
        b[off + 1] = ((v shr 16) and 0xFF).toByte()
        b[off + 2] = ((v shr 8) and 0xFF).toByte()
        b[off + 3] = (v and 0xFF).toByte()
    }

    /** RC4 变体分段流密码，支持从任意绝对偏移解密。 */
    internal class Rc4Cipher(private val key: ByteArray) : StreamCipher {
        private val n = key.size
        private val seedBox = ByteArray(n)
        private val hashValue: Long

        init {
            for (i in 0 until n) seedBox[i] = (i and 0xFF).toByte()
            var tmp = 0
            for (i in 0 until n) {
                tmp = ((seedBox[i].toInt() and 0xFF) + tmp + (key[i % n].toInt() and 0xFF)) % n
                val t = seedBox[i]; seedBox[i] = seedBox[tmp]; seedBox[tmp] = t
            }
            var h = 1L
            for (b in key) {
                val byte = b.toInt() and 0xFF
                if (byte == 0) continue
                val next = (h * byte) and MASK
                if (next == 0L || next <= h) break
                h = next
            }
            hashValue = h
        }

        private fun segmentKey(index: Int): Int {
            val seed = key[index % n].toInt() and 0xFF
            if (seed == 0) return 0
            val ratio = (hashValue.toDouble() / ((index + 1).toDouble() * seed.toDouble())) * 100.0
            return floor(ratio).toLong().let { (it % n).toInt() }
        }

        /** 就地解密 buffer[offset, offset+length)，absolutePosition 为该段在音频文件中的绝对偏移。 */
        override fun decryptInto(buffer: ByteArray, offset: Int, length: Int, absolutePosition: Long) {
            if (length <= 0) return
            var processed = 0
            var toProcess = length
            var newOffset = absolutePosition

            if (newOffset < FIRST_SEGMENT) {
                val plen = minOf(toProcess, (FIRST_SEGMENT - newOffset).toInt())
                for (i in 0 until plen) {
                    buffer[offset + i] = (buffer[offset + i].toInt() xor
                            (key[segmentKey((i + newOffset).toInt())].toInt() and 0xFF)).toByte()
                }
                processed += plen; toProcess -= plen; newOffset += plen
                if (toProcess == 0) return
            }

            if (newOffset % SEGMENT != 0L) {
                val plen = minOf((SEGMENT - (newOffset % SEGMENT)).toInt(), toProcess)
                encodeAll(buffer, offset + processed, plen, newOffset)
                processed += plen; toProcess -= plen; newOffset += plen
                if (toProcess == 0) return
            }

            while (toProcess > SEGMENT) {
                encodeAll(buffer, offset + processed, SEGMENT, newOffset)
                processed += SEGMENT; toProcess -= SEGMENT; newOffset += SEGMENT
            }
            if (toProcess > 0) encodeAll(buffer, offset + processed, toProcess, newOffset)
        }

        private fun encodeAll(buffer: ByteArray, start: Int, length: Int, absoluteOffset: Long) {
            val box = seedBox.copyOf()
            val skip = ((absoluteOffset % SEGMENT) + segmentKey((absoluteOffset / SEGMENT).toInt())).toInt()
            var left = 0
            var right = 0
            var i = -skip
            while (i < length) {
                left = (left + 1) % n
                right = ((box[left].toInt() and 0xFF) + right) % n
                val t = box[right]; box[right] = box[left]; box[left] = t
                if (i >= 0) {
                    val sv = (box[left].toInt() and 0xFF) + (box[right].toInt() and 0xFF)
                    buffer[start + i] = (buffer[start + i].toInt() xor (box[sv % n].toInt() and 0xFF)).toByte()
                }
                i++
            }
        }
    }
}
