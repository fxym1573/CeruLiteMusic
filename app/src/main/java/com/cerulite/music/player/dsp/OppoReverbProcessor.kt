package com.cerulite.music.player.dsp

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * OPPO 音乐混响 IR 卷积处理器（均匀分区频域延迟线，UP-FDL）。
 *
 * 脉冲响应来自 OPPO 在线音效配置 zip 中的 .mec（IRDT 段，44.1kHz/16bit/立体声明文 PCM），
 * 已按每声道单位能量归一化打包到 assets/reverb/oppo_ir.bin（CIRV 头）。
 * 干声与湿声按 OPPO Graph 的 main_gain / wet_gain 权重归一化混合：
 *   dry = main_gain / (main_gain + wet_gain),  wet = wet_gain / (main_gain + wet_gain)
 *
 * 算法：FFT_SIZE=4096、HOP=2048，IR 按 HOP 分成最多 96 段（覆盖 4.1s @48k）。
 * 每输入块只做 1 次前向 FFT + 1 次逆 FFT/声道，其余为频域乘加；音频线程无对象分配。
 * 湿声相对干声有 HOP 样本（约 42.7ms @48k）的固定块延迟，不改变干声定位。
 */
class OppoReverbProcessor(
    private val irL: FloatArray,
    private val irR: FloatArray,
    private val sourceRate: Int,
) {
    companion object {
        private const val ASSET_PATH = "reverb/oppo_ir.bin"
        const val FFT_SIZE = 4096
        const val HOP = FFT_SIZE / 2
        const val MAX_PARTITIONS = 96

        /** 从 assets 读取指定名称的 IR；找不到时返回 null。 */
        fun load(context: Context, name: String): OppoReverbProcessor? = runCatching {
            context.assets.open(ASSET_PATH).use { stream ->
                val bb = ByteBuffer.wrap(stream.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
                val magic = ByteArray(4)
                bb.get(magic)
                require(String(magic, Charsets.US_ASCII) == "CIRV")
                val version = bb.int
                val sampleRate = bb.int
                val channels = bb.int
                val count = bb.int
                require(version == 1 && channels == 2 && sampleRate > 0 && count in 1..32)
                repeat(count) {
                    val nm = ByteArray(32)
                    bb.get(nm)
                    val irName = String(nm, Charsets.US_ASCII).trimEnd('\u0000')
                    val frames = bb.int
                    require(frames in 16..1_000_000)
                    require(bb.remaining() >= frames * channels * 2)
                    if (irName == name) {
                        val pcm = ShortArray(frames * channels) { bb.short }
                        val l = FloatArray(frames) { pcm[it * 2] / 32768f }
                        val r = FloatArray(frames) { pcm[it * 2 + 1] / 32768f }
                        return OppoReverbProcessor(l, r, sampleRate)
                    }
                    // 未命中时只跳过一次 IR 数据块，不能先读再跳（会双重消耗字节导致后续 IR 全部错位）
                    bb.position(bb.position() + frames * channels * 2)
                }
                null
            }
        }.getOrNull()
    }

    private val specLRe = Array(MAX_PARTITIONS) { FloatArray(FFT_SIZE) }
    private val specLIm = Array(MAX_PARTITIONS) { FloatArray(FFT_SIZE) }
    private val specRRe = Array(MAX_PARTITIONS) { FloatArray(FFT_SIZE) }
    private val specRIm = Array(MAX_PARTITIONS) { FloatArray(FFT_SIZE) }
    private val fdlLRe = Array(MAX_PARTITIONS) { FloatArray(FFT_SIZE) }
    private val fdlLIm = Array(MAX_PARTITIONS) { FloatArray(FFT_SIZE) }
    private val fdlRRe = Array(MAX_PARTITIONS) { FloatArray(FFT_SIZE) }
    private val fdlRIm = Array(MAX_PARTITIONS) { FloatArray(FFT_SIZE) }
    private val frameLRe = FloatArray(FFT_SIZE)
    private val frameLIm = FloatArray(FFT_SIZE)
    private val frameRRe = FloatArray(FFT_SIZE)
    private val frameRIm = FloatArray(FFT_SIZE)
    private val convLRe = FloatArray(FFT_SIZE)
    private val convLIm = FloatArray(FFT_SIZE)
    private val convRRe = FloatArray(FFT_SIZE)
    private val convRIm = FloatArray(FFT_SIZE)
    private val inL = FloatArray(HOP)
    private val inR = FloatArray(HOP)
    private val outL = FloatArray(HOP)
    private val outR = FloatArray(HOP)
    private val tailL = FloatArray(HOP)
    private val tailR = FloatArray(HOP)

    private var partitions = 0
    private var cursor = 0
    private var inCount = 0
    private var outPos = HOP
    private var currentRate = 0

    fun configure(sampleRate: Float) {
        val target = sampleRate.toInt()
        if (target == currentRate) return
        currentRate = target
        val (l, r) = if (target == sourceRate) {
            irL to irR
        } else {
            resample(irL, sourceRate, target) to resample(irR, sourceRate, target)
        }
        val maxLen = minOf(l.size, MAX_PARTITIONS * HOP)
        partitions = (maxLen + HOP - 1) / HOP
        for (k in 0 until MAX_PARTITIONS) {
            specLRe[k].fill(0f); specLIm[k].fill(0f)
            specRRe[k].fill(0f); specRIm[k].fill(0f)
        }
        for (k in 0 until partitions) {
            val off = k * HOP
            val len = minOf(HOP, maxLen - off)
            System.arraycopy(l, off, specLRe[k], 0, len)
            System.arraycopy(r, off, specRRe[k], 0, len)
            fft(specLRe[k], specLIm[k], false)
            fft(specRRe[k], specRIm[k], false)
        }
        reset()
    }

    fun reset() {
        cursor = 0
        inCount = 0
        outPos = HOP
        inL.fill(0f); inR.fill(0f)
        outL.fill(0f); outR.fill(0f)
        tailL.fill(0f); tailR.fill(0f)
        for (k in 0 until partitions) {
            fdlLRe[k].fill(0f); fdlLIm[k].fill(0f)
            fdlRRe[k].fill(0f); fdlRIm[k].fill(0f)
        }
    }

    /** 对交错立体声 PCM 就地做干湿混合；单声道或未 configure 时只应用干声系数。 */
    fun processInterleaved(
        pcm: FloatArray,
        frames: Int,
        channels: Int,
        dryGain: Float,
        wetGain: Float,
    ) {
        if (channels < 2 || wetGain <= 0.0001f || partitions == 0 || currentRate == 0) {
            if (dryGain != 1f) {
                for (i in 0 until frames * channels) pcm[i] *= dryGain
            }
            return
        }
        for (f in 0 until frames) {
            val i = f * channels
            inL[inCount] = pcm[i]
            inR[inCount] = pcm[i + 1]
            inCount++
            if (inCount == HOP) {
                renderFrame()
                inCount = 0
                outPos = 0
            }
            if (outPos < HOP) {
                pcm[i] = dryGain * pcm[i] + wetGain * outL[outPos]
                pcm[i + 1] = dryGain * pcm[i + 1] + wetGain * outR[outPos]
                outPos++
            }
        }
    }

    private fun renderFrame() {
        frameLRe.fill(0f); frameLIm.fill(0f)
        frameRRe.fill(0f); frameRIm.fill(0f)
        System.arraycopy(inL, 0, frameLRe, 0, HOP)
        System.arraycopy(inR, 0, frameRRe, 0, HOP)
        fft(frameLRe, frameLIm, false)
        fft(frameRRe, frameRIm, false)

        for (k in 0 until partitions) {
            val slot = (cursor + k) % partitions
            val slRe = specLRe[k]; val slIm = specLIm[k]
            val srRe = specRRe[k]; val srIm = specRIm[k]
            val dlRe = fdlLRe[slot]; val dlIm = fdlLIm[slot]
            val drRe = fdlRRe[slot]; val drIm = fdlRIm[slot]
            for (n in 0 until FFT_SIZE) {
                val flRe = frameLRe[n]; val flIm = frameLIm[n]
                dlRe[n] += flRe * slRe[n] - flIm * slIm[n]
                dlIm[n] += flRe * slIm[n] + flIm * slRe[n]
                val frRe = frameRRe[n]; val frIm = frameRIm[n]
                drRe[n] += frRe * srRe[n] - frIm * srIm[n]
                drIm[n] += frRe * srIm[n] + frIm * srRe[n]
            }
        }

        val cur = cursor
        System.arraycopy(fdlLRe[cur], 0, convLRe, 0, FFT_SIZE)
        System.arraycopy(fdlLIm[cur], 0, convLIm, 0, FFT_SIZE)
        System.arraycopy(fdlRRe[cur], 0, convRRe, 0, FFT_SIZE)
        System.arraycopy(fdlRIm[cur], 0, convRIm, 0, FFT_SIZE)
        fdlLRe[cur].fill(0f); fdlLIm[cur].fill(0f)
        fdlRRe[cur].fill(0f); fdlRIm[cur].fill(0f)
        fft(convLRe, convLIm, true)
        fft(convRRe, convRIm, true)

        for (j in 0 until HOP) {
            outL[j] = tailL[j] + convLRe[j]
            outR[j] = tailR[j] + convRRe[j]
            tailL[j] = convLRe[HOP + j]
            tailR[j] = convRRe[HOP + j]
        }
        cursor = (cursor + 1) % partitions
    }

    private fun resample(src: FloatArray, fromRate: Int, toRate: Int): FloatArray {
        val n = (src.size.toLong() * toRate / fromRate).toInt().coerceAtLeast(2)
        val out = FloatArray(n) { i ->
            val pos = i.toDouble() * (src.size - 1) / (n - 1)
            val lo = pos.toInt()
            val hi = minOf(lo + 1, src.size - 1)
            val t = (pos - lo).toFloat()
            src[lo] * (1f - t) + src[hi] * t
        }
        val energy = sqrt(out.sumOf { (it * it).toDouble() })
        if (energy > 0f) for (i in out.indices) out[i] /= energy.toFloat()
        return out
    }

    /** 原地基 2 Cooley-Tukey FFT，in-place。 */
    private fun fft(re: FloatArray, im: FloatArray, inverse: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = (2.0 * PI / len) * if (inverse) 1.0 else -1.0
            val wlenRe = cos(ang).toFloat()
            val wlenIm = sin(ang).toFloat()
            val half = len shr 1
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val xRe = re[i + k + half]
                    val xIm = im[i + k + half]
                    val vRe = xRe * wRe - xIm * wIm
                    val vIm = xRe * wIm + xIm * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextRe = wRe * wlenRe - wIm * wlenIm
                    wIm = wRe * wlenIm + wIm * wlenRe
                    wRe = nextRe
                }
                i += len
            }
            len *= 2
        }
        if (inverse) {
            val invN = 1f / n
            for (i in 0 until n) {
                re[i] *= invN
                im[i] *= invN
            }
        }
    }
}
