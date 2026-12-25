package com.cerulite.music.update

import java.math.BigInteger
import java.security.MessageDigest

/**
 * RFC 8032 Ed25519 验签，仅用 JDK 自带的 BigInteger / SHA-512，零第三方依赖，兼容 minSdk 24。
 * Android 13+ 的原生 Ed25519 SPI 只服务 AndroidKeyStore，无法从 X509EncodedKeySpec 导入外部公钥，
 * 因此这里直接实现纯软件验签以校验 MirrorHub 的 active-nodes.sig。
 */
internal object Ed25519Verifier {
    private val P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val D = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val L = BigInteger.ONE.shiftLeft(252)
        .add(BigInteger("27742317777372353535851937790883648493"))
    private val EXP = P.subtract(BigInteger.valueOf(5)).shiftRight(3)
    private val SQRT_M1 = BigInteger.valueOf(2).modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)
    private val BASE_Y = BigInteger.valueOf(4)
        .multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)

    fun verify(publicKey: ByteArray, signature: ByteArray, message: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) return false
        val s = leToInt(signature.copyOfRange(32, 64))
        if (s >= L) return false
        val a = decode(publicKey) ?: return false
        val r = decode(signature.copyOfRange(0, 32)) ?: return false

        val digest = MessageDigest.getInstance("SHA-512")
        digest.update(signature, 0, 32)
        digest.update(publicKey)
        digest.update(message)
        val k = leToInt(digest.digest()).mod(L)

        val baseBytes = intToLe(BASE_Y, 32)
        baseBytes[31] = (baseBytes[31].toInt() and 0x7f).toByte()
        val baseXY = decode(baseBytes) ?: return false
        val baseX = if (baseXY[0].testBit(0)) mod(P.subtract(baseXY[0])) else baseXY[0]
        val base = extended(baseX, baseXY[1])
        val aPoint = extended(a[0], a[1])
        val rPoint = extended(r[0], r[1])

        val left = mul(base, s)
        val right = add(rPoint, mul(aPoint, k))
        val l = toAffine(left)
        val rr = toAffine(right)
        return l[0] == rr[0] && l[1] == rr[1]
    }

    private fun extended(x: BigInteger, y: BigInteger): Array<BigInteger> =
        arrayOf(x, y, BigInteger.ONE, mod(x.multiply(y)))

    private fun toAffine(p: Array<BigInteger>): Array<BigInteger> {
        val invZ = p[2].modInverse(P)
        return arrayOf(mod(p[0].multiply(invZ)), mod(p[1].multiply(invZ)))
    }

    /** 扩展 Edwards 坐标点加（a=-1 的 complete addition 公式）。 */
    private fun add(p: Array<BigInteger>, q: Array<BigInteger>): Array<BigInteger> {
        val (x1, y1, z1, t1) = p
        val (x2, y2, z2, t2) = q
        val a = mod(mod(y1.subtract(x1)).multiply(mod(y2.subtract(x2))))
        val b = mod(mod(y1.add(x1)).multiply(mod(y2.add(x2))))
        val c = mod(D.multiply(t1).multiply(t2).shiftLeft(1))
        val d = mod(z1.multiply(z2).shiftLeft(1))
        val e = mod(b.subtract(a))
        val f = mod(d.subtract(c))
        val g = mod(d.add(c))
        val h = mod(b.add(a))
        return arrayOf(mod(e.multiply(f)), mod(g.multiply(h)), mod(f.multiply(g)), mod(e.multiply(h)))
    }

    private fun mul(p: Array<BigInteger>, k: BigInteger): Array<BigInteger> {
        var result = arrayOf(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
        for (i in k.bitLength() - 1 downTo 0) {
            result = add(result, result)
            if (k.testBit(i)) result = add(result, p)
        }
        return result
    }

    private fun decode(encoded: ByteArray): Array<BigInteger>? {
        if (encoded.size != 32) return null
        val sign = (encoded[31].toInt() ushr 7) and 1
        val copy = encoded.copyOf()
        copy[31] = (copy[31].toInt() and 0x7f).toByte()
        val y = leToInt(copy)
        if (y >= P) return null
        var x = recoverX(y) ?: return null
        if (x == BigInteger.ZERO && sign == 1) return null
        if (((if (x.testBit(0)) 1 else 0) != sign)) x = mod(P.subtract(x))
        return arrayOf(x, y)
    }

    /** RFC 8032 推荐的平方根求解：x = u*v^3 * (u*v^7)^((p-5)/8)，必要时乘 sqrt(-1)。 */
    private fun recoverX(y: BigInteger): BigInteger? {
        val y2 = mod(y.multiply(y))
        val u = mod(y2.subtract(BigInteger.ONE))
        val v = mod(D.multiply(y2).add(BigInteger.ONE))
        val v3 = v.modPow(BigInteger.valueOf(3), P)
        val v7 = mod(v3 * v.modPow(BigInteger.valueOf(4), P))
        var x = mod(u.multiply(v3).multiply(mod(u.multiply(v7)).modPow(EXP, P)))
        if (mod(x.multiply(x).multiply(v).subtract(u)) != BigInteger.ZERO) {
            x = mod(x.multiply(SQRT_M1))
        }
        if (mod(x.multiply(x).multiply(v).subtract(u)) != BigInteger.ZERO) return null
        return x
    }

    private fun leToInt(bytes: ByteArray): BigInteger {
        var value = BigInteger.ZERO
        for (i in bytes.indices.reversed()) {
            value = value.shiftLeft(8).or(BigInteger.valueOf((bytes[i].toInt() and 0xff).toLong()))
        }
        return value
    }

    private fun intToLe(value: BigInteger, length: Int): ByteArray {
        var v = value
        val out = ByteArray(length)
        for (i in 0 until length) {
            out[i] = (v.toInt() and 0xff).toByte()
            v = v.shiftRight(8)
        }
        return out
    }

    private fun mod(value: BigInteger): BigInteger = value.mod(P)
}
