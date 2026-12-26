package com.cerulite.music.player.dsp

import android.content.Context
import com.cerulite.music.data.AudioDspSettings.SpatialParams
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * OPPO 音乐 spatial_enhancer 节点近似实现（三频段 M/S 扩展 + KEMAR 侧向 FIR）。
 *
 * 使用 OPPO 配置中的全部频带/双耳参数：low_cut_hz、high_cut_hz、itd_ms、ild_db、
 * high_widen_db、hrtf_angle_deg、center_factor、enhancement_factor。
 * HRTF 侧向内核来自 MIT KEMAR 30°/45° 实测 HRIR 的 (L-R)/2 差分
 * （assets/hrtf/kemar_spatial.bin），经谱白化保留 ITD/ILD/耳廓凹陷相位，
 * 再叠加 OPPO 的 ITD 延迟与 ILD 增益；对中心信号 M 叠加反对称侧向分量时单声道和为 0，
 * 不破坏中心定位，也不会因相位抵消造成音量塌陷。
 *
 * 链路：
 *   M = (L+R)/2, S = (L-R)/2
 *   S_enh = S_low + (1 + 0.35*(enh-1))·S_mid + 10^(high_widen_db/20)·S_high
 *   lat = conv(M_mid, D_angle) · 0.16·enh
 *   L' = dryCenter·M + S_enh + lat,  R' = dryCenter·M - S_enh - lat
 *   dryCenter = 0.45 + 0.55·center_factor
 *
 * 与 OPPO 私有实现的关系：参数全部取自 OPPO Graph，算法为基于实测 HRIR 的等效近似，
 * 未复刻其 BuildSimpleHRTF / ProcessMonoSpeaker 的逐样本实现；未启用软限幅。
 * 音频线程零对象分配；卷积用 4096 点 FFT / 2048 hop 的 overlap-add。
 */
class OppoSpatialEnhancer(
    private val params: SpatialParams,
    private val kernels: Array<FloatArray>,
    private val kernelAngles: FloatArray,
    private val sourceRate: Int,
) {
    companion object {
        private const val ASSET_PATH = "hrtf/kemar_spatial.bin"
        const val CONV_FFT = 4096
        const val CONV_HOP = CONV_FFT / 2

        /** 从 assets 读取 30°/45° 侧向差分 HRIR 内核。 */
        fun load(context: Context): OppoSpatialEnhancer? = runCatching {
            context.assets.open(ASSET_PATH).use { stream ->
                val bb = ByteBuffer.wrap(stream.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
                val magic = ByteArray(4)
                bb.get(magic)
                require(String(magic, Charsets.US_ASCII) == "KSPH")
                val version = bb.int
                val sampleRate = bb.int
                val taps = bb.int
                val groups = bb.int
                require(version == 1 && groups in 1..8 && taps in 16..2048 && sampleRate > 0)
                require(bb.remaining() >= groups * 4 + groups * taps * 4)
                val angles = FloatArray(groups) { bb.float }
                val ks = Array(groups) { FloatArray(taps) { bb.float } }
                OppoSpatialEnhancer(SpatialParams(), ks, angles, sampleRate)
            }
        }.getOrNull()
    }

    private val lpLow = BiquadFilter()
    private val lpHigh = BiquadFilter()
    private val hpLow = BiquadFilter()
    private val hpHigh = BiquadFilter()
    private val hRe = FloatArray(CONV_FFT)
    private val hIm = FloatArray(CONV_FFT)
    private val fRe = FloatArray(CONV_FFT)
    private val fIm = FloatArray(CONV_FFT)
    private val inM = FloatArray(CONV_HOP)
    private val outLat = FloatArray(CONV_HOP)
    private val tail = FloatArray(CONV_HOP)

    private var inCount = 0
    private var outPos = CONV_HOP
    private var currentRate = 0
    private var dryCenter = 1f
    private var midSideGain = 1f
    private var highSideGain = 1f
    private var lateralGain = 0f

    /** 更新 OPPO 参数；采样率不变时也立即重算滤波器与侧向内核。 */
    fun setParams(next: SpatialParams) {
        params.lowCutHz = next.lowCutHz
        params.highCutHz = next.highCutHz
        params.itdMs = next.itdMs
        params.ildDb = next.ildDb
        params.highWidenDb = next.highWidenDb
        params.hrtfAngleDeg = next.hrtfAngleDeg
        params.centerFactor = next.centerFactor
        params.enhancementFactor = next.enhancementFactor
        if (currentRate != 0) configure(currentRate.toFloat(), force = true)
    }

    fun configure(sampleRate: Float, force: Boolean = false) {
        val target = sampleRate.toInt()
        if (target == currentRate && !force) return
        currentRate = target
        if (target <= 0) return

        val lowCut = params.lowCutHz.coerceIn(20f, target * 0.4f)
        val highCut = params.highCutHz.coerceIn(lowCut + 20f, target * 0.45f)
        lpLow.setLowpass(target.toFloat(), lowCut)
        lpHigh.setLowpass(target.toFloat(), highCut)
        hpLow.setHighpass(target.toFloat(), lowCut)
        hpHigh.setHighpass(target.toFloat(), highCut)
        dryCenter = 0.45f + 0.55f * params.centerFactor
        midSideGain = 1f + 0.35f * (params.enhancementFactor - 1f)
        highSideGain = Math.pow(10.0, (params.highWidenDb / 20.0).toDouble()).toFloat()
        lateralGain = 0.16f * params.enhancementFactor

        // 选择最接近的实测角度（30° / 45°）
        var best = 0
        for (i in kernelAngles.indices) {
            if (kotlin.math.abs(kernelAngles[i] - params.hrtfAngleDeg) <
                kotlin.math.abs(kernelAngles[best] - params.hrtfAngleDeg)
            ) best = i
        }
        val resampled = if (target == sourceRate) kernels[best] else resample(kernels[best], sourceRate, target)
        val taps = min(resampled.size, CONV_HOP)
        val re = FloatArray(CONV_FFT)
        System.arraycopy(resampled, 0, re, 0, taps)
        val im = FloatArray(CONV_FFT)
        fft(re, im, false)

        // 谱白化：保留 ITD/ILD/耳廓凹陷相位，均衡各频段侧向增益
        val bins = CONV_FFT / 2 + 1
        val mag = FloatArray(bins) { k -> sqrt(re[k] * re[k] + im[k] * im[k]) }
        val smooth = FloatArray(bins)
        val radius = 8
        for (k in 0 until bins) {
            var sum = 0f
            var cnt = 0
            for (j in max(0, k - radius)..min(bins - 1, k + radius)) {
                sum += mag[j]
                cnt++
            }
            smooth[k] = max(sum / cnt, 0.05f)
        }
        for (k in 0 until bins) {
            val norm = min(2f, mag[k] / smooth[k])
            val scale = if (mag[k] > 1e-6f) norm / mag[k] else 0f
            re[k] *= scale
            im[k] *= scale
            if (k > 0 && k < CONV_FFT / 2) {
                val mk = CONV_FFT - k
                re[mk] = re[k]
                im[mk] = -im[k]
            }
        }
        fft(re, im, true)

        // 叠加 OPPO 的 ITD（分数延迟）与 ILD 增益，并做尾部淡出
        val angleRad = params.hrtfAngleDeg.toDouble() * PI / 180.0
        val sinA = sin(angleRad).toFloat()
        val delay = params.itdMs * sinA / 1000f * target
        val ildGain = Math.pow(10.0, (params.ildDb * sinA / 20.0).toDouble()).toFloat()
        val kernel = FloatArray(taps)
        for (i in 0 until taps) {
            val pos = i - delay
            val lo = kotlin.math.floor(pos).toInt()
            val frac = pos - lo
            val a = if (lo in 0 until taps) re[lo] else 0f
            val b = if (lo + 1 in 0 until taps) re[lo + 1] else 0f
            val fade = if (i > taps - 128) (taps - i) / 128f else 1f
            kernel[i] = (a * (1f - frac) + b * frac) * ildGain * lateralGain * fade
        }
        // hRe/hIm 为复用成员数组：先整体清零，避免上一次 configure 的频域残留与本次时域内核混合
        hRe.fill(0f)
        hIm.fill(0f)
        System.arraycopy(kernel, 0, hRe, 0, taps)
        fft(hRe, hIm, false)
        reset()
    }

    fun reset() {
        inCount = 0
        outPos = CONV_HOP
        inM.fill(0f)
        outLat.fill(0f)
        tail.fill(0f)
        lpLow.reset(); lpHigh.reset(); hpLow.reset(); hpHigh.reset()
    }

    /** 对交错立体声 PCM 就地施加空间增强；单声道或未 configure 时直接返回。 */
    fun processInterleaved(pcm: FloatArray, frames: Int, channels: Int) {
        if (channels < 2 || currentRate == 0) return
        for (f in 0 until frames) {
            val i = f * channels
            val l = pcm[i]
            val r = pcm[i + 1]
            val m = (l + r) * 0.5f
            val s = (l - r) * 0.5f

            val sLow = lpLow.processSample(s)
            val sHigh = hpHigh.processSample(s)
            val sMid = s - sLow - sHigh
            val sEnh = sLow + midSideGain * sMid + highSideGain * sHigh

            val mMid = hpLow.processSample(lpHigh.processSample(m))
            inM[inCount] = mMid
            inCount++
            if (inCount == CONV_HOP) {
                renderConv()
                inCount = 0
                outPos = 0
            }
            val lat = if (outPos < CONV_HOP) outLat[outPos++] else 0f
            val center = dryCenter * m
            pcm[i] = center + sEnh + lat
            pcm[i + 1] = center - sEnh - lat
        }
    }

    private fun renderConv() {
        fRe.fill(0f); fIm.fill(0f)
        System.arraycopy(inM, 0, fRe, 0, CONV_HOP)
        fft(fRe, fIm, false)
        for (k in 0 until CONV_FFT) {
            val ar = fRe[k]; val ai = fIm[k]
            val br = hRe[k]; val bi = hIm[k]
            fRe[k] = ar * br - ai * bi
            fIm[k] = ar * bi + ai * br
        }
        fft(fRe, fIm, true)
        for (j in 0 until CONV_HOP) {
            outLat[j] = tail[j] + fRe[j]
            tail[j] = fRe[CONV_HOP + j]
        }
    }

    private fun resample(src: FloatArray, fromRate: Int, toRate: Int): FloatArray {
        val n = (src.size.toLong() * toRate / fromRate).toInt().coerceAtLeast(2)
        val out = FloatArray(n) { i ->
            val pos = i.toDouble() * (src.size - 1) / (n - 1)
            val lo = pos.toInt()
            val hi = min(lo + 1, src.size - 1)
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
