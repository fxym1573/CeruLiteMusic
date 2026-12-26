package com.cerulite.music.player.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import com.cerulite.music.data.AudioDspSettings
import com.cerulite.music.data.AudioDspSettings.BAND_COUNT
import com.cerulite.music.data.AudioDspSettings.BASS_FREQUENCY
import com.cerulite.music.data.AudioDspSettings.EQ_FREQUENCIES
import com.cerulite.music.data.AudioDspSettings.EQ_Q
import com.cerulite.music.data.AudioDspSettings.LOUDNESS_GENTLE
import com.cerulite.music.data.AudioDspSettings.LOUDNESS_STRONG
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/**
 * Media3 全局音效处理器：10 段 peaking EQ → 200Hz lowshelf 低音增强
 * → 等功率声道平衡 → RMS 软膝压缩器 + makeup gain。
 *
 * 链路顺序与桌面端 audioManager.ts 一致；编码支持 16-bit 与 Float32 PCM，
 * 不依赖 setEnableFloatOutput，因此兼容所有设备输出模式。
 *
 * isActive 在编码受支持时恒为 true，保证运行中开关音效即时生效（Media3 只在 configure
 * 阶段读取 isActive）；所有效果为中性值时直接原样透传，不做任何 DSP 运算。
 */
class GlobalAudioEffectsProcessor : BaseAudioProcessor() {
    companion object {
        private const val TAG = "CeruDsp"
    }

    private val eqFilters = Array(BAND_COUNT) { BiquadFilter() }
    private val bassFilter = BiquadFilter()
    private val panner = StereoPanner()
    private val compressor = DynamicsCompressor()
    private val spatial: OppoSpatialEnhancer? by lazy {
        AudioDspSettings.appContext?.let { OppoSpatialEnhancer.load(it) }
    }
    private val reverbs = HashMap<String, OppoReverbProcessor>()
    private val effectCompressors = HashMap<String, OppoCompressor>()
    private val smoothedEq = FloatArray(BAND_COUNT)

    private var sampleRate = 48_000f
    private var channels = 2
    private var floatOutput = false
    private var configured = false
    private var smoothedBass = 0f
    private var spatialEncoded = ""
    private var peakGuard = 1f
    private var lastLogNs = 0L

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_16BIT
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        sampleRate = inputAudioFormat.sampleRate.toFloat()
        channels = inputAudioFormat.channelCount
        floatOutput = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        configured = true
        eqFilters.forEach { it.configureChannels(channels) }
        bassFilter.configureChannels(channels)
        compressor.configure(sampleRate)
        spatial?.configure(sampleRate)
        reverbs.values.forEach { it.configure(sampleRate) }
        effectCompressors.values.forEach { it.configure(sampleRate) }
        syncSmoothedInstantly()
        Log.d(TAG, "onConfigure enc=${inputAudioFormat.encoding} sr=${inputAudioFormat.sampleRate} " +
            "ch=${inputAudioFormat.channelCount} float=$floatOutput")
        return inputAudioFormat
    }

    override fun isActive(): Boolean = configured

    override fun queueInput(inputBuffer: ByteBuffer) {
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val bytesPerSample = if (floatOutput) 4 else 2
        val frameBytes = bytesPerSample * channels
        val frames = inputBuffer.remaining() / frameBytes
        if (frames <= 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }
        val output = replaceOutputBuffer(frames * frameBytes)
        val snap = AudioDspSettings.snapshot
        val now = System.nanoTime()
        if (now - lastLogNs > 1_000_000_000L) {
            lastLogNs = now
            Log.d(TAG, "tick frames=$frames sr=${sampleRate.toInt()} ch=$channels float=$floatOutput " +
                "active=${snap.anyActive} effect=${snap.effectName} " +
                "rev=${snap.effectReverbIr} sp=${snap.effectSpatial} cp=${snap.effectCompressor}")
        }
        if (!snap.anyActive) {
            // 必须真正消费 inputBuffer：Media3 AudioProcessingPipeline 会依据 queueInput 后的
            // remaining() 判断输入是否已被消费，未消费会让同一块 PCM 重复进入下游处理器，产生电流声。
            output.put(inputBuffer)
            output.flip()
            return
        }

        val pcm = FloatArray(frames * channels)
        if (floatOutput) {
            for (i in pcm.indices) pcm[i] = inputBuffer.float
        } else {
            for (i in pcm.indices) pcm[i] = inputBuffer.short.toFloat() / 32768f
        }
        // 丢弃不足一帧的残余字节，保证 inputBuffer 被完整消费
        inputBuffer.position(inputBuffer.limit())

        applyDsp(pcm, frames, snap, frames.toFloat() / sampleRate)

        if (floatOutput) {
            for (v in pcm) output.putFloat(v)
        } else {
            for (v in pcm) output.putShort((v.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        }
        output.flip()
    }

    private fun applyDsp(
        pcm: FloatArray,
        frames: Int,
        snap: AudioDspSettings.Snapshot,
        blockSec: Float,
    ) {
        val step = (blockSec / 0.02f).coerceIn(0.05f, 1f)
        val effectOn = snap.effectName.isNotBlank()
        var eqRunning = false
        for (i in 0 until BAND_COUNT) {
            val target = eqTarget(snap, i)
            smoothedEq[i] += (target - smoothedEq[i]) * step
            if (abs(target - smoothedEq[i]) < 0.01f) smoothedEq[i] = target
            if (abs(smoothedEq[i]) > 0.01f) eqRunning = true
            eqFilters[i].setPeaking(sampleRate, EQ_FREQUENCIES[i], EQ_Q, smoothedEq[i])
        }
        if (eqRunning) {
            for (i in 0 until BAND_COUNT) eqFilters[i].processInterleaved(pcm, frames, channels)
        }

        val bassTarget = bassTarget(snap)
        smoothedBass += (bassTarget - smoothedBass) * step
        if (abs(bassTarget - smoothedBass) < 0.01f) smoothedBass = bassTarget
        if (abs(smoothedBass) > 0.01f) {
            bassFilter.setLowShelf(sampleRate, BASS_FREQUENCY, smoothedBass)
            bassFilter.processInterleaved(pcm, frames, channels)
        }
        if (effectOn && snap.effectReverbWet > 0.001f && snap.effectReverbIr.isNotBlank() && channels >= 2) {
            reverb(snap.effectReverbIr)?.processInterleaved(
                pcm, frames, channels, snap.effectReverbDry, snap.effectReverbWet,
            )
        }

        panner.targetPan = targetPan(snap)
        if (channels >= 2) panner.processInterleaved(pcm, frames, blockSec)

        if (effectOn && snap.effectSpatial.isNotBlank() && channels >= 2) {
            val sp = spatial
            if (sp != null) {
                if (spatialEncoded != snap.effectSpatial) {
                    AudioDspSettings.SpatialParams.decode(snap.effectSpatial)?.let { sp.setParams(it) }
                    sp.configure(sampleRate)
                    spatialEncoded = snap.effectSpatial
                }
                sp.processInterleaved(pcm, frames, channels)
            }
        }

        if (effectOn && snap.effectCompressor.isNotBlank()) {
            effectCompressor(snap.effectCompressor)?.processInterleaved(pcm, frames, channels)
        }

        if (snap.loudnessEnabled || (effectOn && snap.effectLoudness)) {
            val preset = when (snap.loudnessTarget) {
                LOUDNESS_GENTLE -> LoudnessPreset(-18f, 2f, 24f, 1.15f)
                LOUDNESS_STRONG -> LoudnessPreset(-26f, 4f, 16f, 1.55f)
                else -> LoudnessPreset(-22f, 3f, 20f, 1.35f)
            }
            compressor.processInterleaved(
                pcm, frames, channels,
                preset.thresholdDb, preset.ratio, preset.kneeDb, preset.makeup,
            )
        }

        // 透明峰值保护：正常电平下增益恒为 1，仅当峰值将超 0 dBFS 时对该块做线性等比缩放，
        // 替代 16-bit 写出级的硬削波；不做压缩或软限幅，不改变频响与音色。
        var peak = 0f
        for (v in pcm) {
            val a = abs(v)
            if (a > peak) peak = a
        }
        val needed = min(1f, 0.99f / maxOf(peak, 1e-6f))
        peakGuard = if (needed < peakGuard) {
            needed
        } else if (peakGuard < needed) {
            val release = exp(-blockSec.toDouble() / 0.08).toFloat()
            min(needed, peakGuard + (needed - peakGuard) * (1f - release))
        } else peakGuard
        if (peakGuard < 0.999f) {
            for (i in pcm.indices) pcm[i] *= peakGuard
        }
    }

    private data class LoudnessPreset(
        val thresholdDb: Float,
        val ratio: Float,
        val kneeDb: Float,
        val makeup: Float,
    )

    /** 均衡器与推荐音效叠加后的目标增益，两者状态完全独立。 */
    private fun eqTarget(snap: AudioDspSettings.Snapshot, index: Int): Float {
        val eq = if (snap.eqEnabled) snap.gains[index] else 0f
        val effect = if (snap.effectName.isNotBlank()) snap.effectGains[index] else 0f
        return (eq + effect).coerceIn(-24f, 24f)
    }

    private fun bassTarget(snap: AudioDspSettings.Snapshot): Float {
        val eq = if (snap.bassEnabled) snap.bassGain else 0f
        val effect = if (snap.effectName.isNotBlank()) snap.effectBassGain else 0f
        return (eq + effect).coerceIn(-24f, 24f)
    }

    /** 按需加载并缓存指定 IR 的混响处理器（音频线程单线程访问）。 */
    private fun reverb(name: String): OppoReverbProcessor? {
        reverbs[name]?.let { return it }
        val ctx = AudioDspSettings.appContext ?: return null
        val created = OppoReverbProcessor.load(ctx, name) ?: return null
        created.configure(sampleRate)
        reverbs[name] = created
        return created
    }

    /** 按需加载并缓存指定 OPPO 压缩器（音频线程单线程访问）。 */
    private fun effectCompressor(encoded: String): OppoCompressor? {
        val existing = effectCompressors[encoded]
        if (existing != null) return existing
        val params = AudioDspSettings.CompressorParams.decode(encoded) ?: return null
        val created = OppoCompressor(params)
        created.configure(sampleRate)
        effectCompressors[encoded] = created
        return created
    }

    private fun targetPan(snap: AudioDspSettings.Snapshot): Float =
        ((if (snap.balanceEnabled) snap.balanceValue else 0f) +
            (if (snap.effectName.isNotBlank()) snap.effectPan else 0f)).coerceIn(-1f, 1f)

    private fun syncSmoothedInstantly() {
        val snap = AudioDspSettings.snapshot
        for (i in 0 until BAND_COUNT) smoothedEq[i] = eqTarget(snap, i)
        smoothedBass = bassTarget(snap)
        panner.targetPan = targetPan(snap)
        panner.reset()
        compressor.reset()
        spatial?.reset()
        effectCompressors.values.forEach { it.reset() }
    }

    override fun onFlush() {
        // seek / 切歌必须清空滤波器与包络状态，避免残响串台或爆音
        eqFilters.forEach { it.reset() }
        bassFilter.reset()
        compressor.reset()
        spatial?.reset()
        reverbs.values.forEach { it.reset() }
        effectCompressors.values.forEach { it.reset() }
        val snap = AudioDspSettings.snapshot
        panner.targetPan = targetPan(snap)
        panner.reset()
        peakGuard = 1f
    }

    override fun onReset() {
        configured = false
        peakGuard = 1f
        eqFilters.forEach { it.reset() }
        bassFilter.reset()
        compressor.reset()
        spatial?.reset()
        reverbs.values.forEach { it.reset() }
        effectCompressors.values.forEach { it.reset() }
    }
}
