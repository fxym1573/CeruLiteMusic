package com.cerulite.music.player.dsp

import com.cerulite.music.data.AudioDspSettings.CompressorParams
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max

/**
 * OPPO 音乐 compressor 节点实现（RMS 软膝压缩器，支持 M/S 独立压缩）。
 *
 * 参数全部来自 OPPO Graph：threshold、ratio、knee_width、attack_time、release_time、
 * input_gain、output_gain、makeup_gain、ms_mode。
 * - input_gain 施加在检测侧（等效于侧链预增益）；
 * - output_gain + makeup_gain 作为输出微调，限制在 [-6, 0] dB：input_gain 仅用于
 *   侧链检测、不衰减主信号，因此不能再叠加 OPPO 用于补偿输入增益的正 makeup
 *   （如 -35.9 dB / +11.7 dB 会让本机输出放大 2 倍并硬削波）；
 * - 未启用 OPPO 的 enable_soft_limiting（用户此前要求全局删除软限幅）。
 * 音频线程零对象分配。
 */
class OppoCompressor(private val params: CompressorParams) {
    private var attackCoeff = 0f
    private var releaseCoeff = 0f
    private var detectorGain = 1f
    private var outputTrim = 1f
    private var sampleRate = 0

    // 普通立体声联动模式：单个 RMS 包络
    private var envLink = 0f
    // M/S 模式：中置与侧声道各自包络
    private var envMid = 0f
    private var envSide = 0f

    fun configure(sr: Float) {
        val target = sr.toInt()
        if (target == sampleRate) return
        sampleRate = target
        reset()
    }

    fun reset() {
        envLink = 0f
        envMid = 0f
        envSide = 0f
        detectorGain = Math.pow(10.0, (params.inputGainDb / 20.0).toDouble()).toFloat()
        val trimDb = (params.outputGainDb + params.makeupGainDb).coerceIn(-6f, 0f)
        outputTrim = Math.pow(10.0, (trimDb / 20.0).toDouble()).toFloat()
        val sr = sampleRate.toFloat()
        if (sr > 0f) {
            val atk = max(params.attackSec, 0.0005f)
            val rel = max(params.releaseSec, 0.005f)
            attackCoeff = exp(-1.0 / (atk * sr)).toFloat()
            releaseCoeff = exp(-1.0 / (rel * sr)).toFloat()
        }
    }

    /** 对交错立体声 PCM 就地压缩；单声道或未 configure 时按联动单声道处理。 */
    fun processInterleaved(pcm: FloatArray, frames: Int, channels: Int) {
        if (sampleRate == 0) return
        if (params.msMode && channels >= 2) {
            for (f in 0 until frames) {
                val i = f * channels
                val l = pcm[i]
                val r = pcm[i + 1]
                val m = (l + r) * 0.5f
                val s = (l - r) * 0.5f
                envMid = smooth(envMid, m * m * detectorGain * detectorGain, attackCoeff, releaseCoeff)
                envSide = smooth(envSide, s * s * detectorGain * detectorGain, attackCoeff, releaseCoeff)
                val gMid = gainFor(envMid) * outputTrim
                val gSide = gainFor(envSide) * outputTrim
                val mo = m * gMid
                val so = s * gSide
                pcm[i] = mo + so
                pcm[i + 1] = mo - so
            }
        } else {
            for (f in 0 until frames) {
                val i = f * channels
                val pw = if (channels >= 2) {
                    0.5f * (pcm[i] * pcm[i] + pcm[i + 1] * pcm[i + 1])
                } else {
                    pcm[i] * pcm[i]
                }
                envLink = smooth(envLink, pw * detectorGain * detectorGain, attackCoeff, releaseCoeff)
                val g = gainFor(envLink) * outputTrim
                for (c in 0 until channels) pcm[i + c] *= g
            }
        }
    }

    private fun smooth(env: Float, power: Float, atk: Float, rel: Float): Float {
        val c = if (power > env) atk else rel
        return c * env + (1f - c) * power
    }

    /** 软膝增益（线性），threshold / ratio / knee_width 单位 dB。 */
    private fun gainFor(env: Float): Float {
        val levelDb = 10f * log10(max(env, 1e-12f))
        val over = levelDb - params.thresholdDb
        val knee = max(params.kneeWidth, 0f)
        val slope = 1f - 1f / max(params.ratio, 1f)
        val reductionDb = if (knee <= 0.01f) {
            max(0f, over) * slope
        } else if (2f * over <= -knee) {
            0f
        } else if (2f * over >= knee) {
            over * slope
        } else {
            val t = 2f * over + knee
            slope * t * t / (8f * knee)
        }
        return Math.pow(10.0, (-reductionDb / 20.0).toDouble()).toFloat()
    }
}
