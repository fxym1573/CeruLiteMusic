package com.cerulite.music.player.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * RBJ Audio EQ Cookbook 双二阶滤波器（peaking / lowshelf），
 * 转置直接型 II，各声道独立状态，与 Web Audio BiquadFilterNode 行为一致。
 */
class BiquadFilter {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var z1 = DoubleArray(2)
    private var z2 = DoubleArray(2)

    fun configureChannels(channels: Int) {
        if (z1.size != channels) {
            z1 = DoubleArray(channels)
            z2 = DoubleArray(channels)
        }
    }

    fun setPeaking(sampleRate: Float, freqHz: Float, q: Float, gainDb: Float) {
        val sr = sampleRate.toDouble().coerceAtLeast(8_000.0)
        val fc = freqHz.toDouble().coerceIn(20.0, sr * 0.45)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * fc / sr
        val alpha = sin(w0) / (2.0 * q.toDouble().coerceAtLeast(0.1))
        val cosw = cos(w0)
        setCoefficients(
            1.0 + alpha * a,
            -2.0 * cosw,
            1.0 - alpha * a,
            1.0 + alpha / a,
            -2.0 * cosw,
            1.0 - alpha / a,
        )
    }

    fun setLowShelf(sampleRate: Float, freqHz: Float, gainDb: Float) {
        // Web Audio lowshelf 使用 RBJ 公式、S=1，即 alpha = sin(w0)/2 * sqrt(2)
        val sr = sampleRate.toDouble().coerceAtLeast(8_000.0)
        val fc = freqHz.toDouble().coerceIn(20.0, sr * 0.45)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * fc / sr
        val alpha = sin(w0) / 2.0 * sqrt(2.0)
        val cosw = cos(w0)
        val sqrtA = sqrt(a)
        setCoefficients(
            a * ((a + 1.0) - (a - 1.0) * cosw + 2.0 * sqrtA * alpha),
            2.0 * a * ((a - 1.0) - (a + 1.0) * cosw),
            a * ((a + 1.0) - (a - 1.0) * cosw - 2.0 * sqrtA * alpha),
            (a + 1.0) + (a - 1.0) * cosw + 2.0 * sqrtA * alpha,
            -2.0 * ((a - 1.0) + (a + 1.0) * cosw),
            (a + 1.0) + (a - 1.0) * cosw - 2.0 * sqrtA * alpha,
        )
    }

    fun setHighpass(sampleRate: Float, freqHz: Float, q: Float = 0.70710678f) {
        val sr = sampleRate.toDouble().coerceAtLeast(8_000.0)
        val fc = freqHz.toDouble().coerceIn(10.0, sr * 0.45)
        val w0 = 2.0 * PI * fc / sr
        val alpha = sin(w0) / (2.0 * q.toDouble().coerceAtLeast(0.1))
        val cosw = cos(w0)
        setCoefficients(
            (1.0 + cosw) / 2.0, -(1.0 + cosw), (1.0 + cosw) / 2.0,
            1.0 + alpha, -2.0 * cosw, 1.0 - alpha,
        )
    }

    fun setLowpass(sampleRate: Float, freqHz: Float, q: Float = 0.70710678f) {
        val sr = sampleRate.toDouble().coerceAtLeast(8_000.0)
        val fc = freqHz.toDouble().coerceIn(10.0, sr * 0.45)
        val w0 = 2.0 * PI * fc / sr
        val alpha = sin(w0) / (2.0 * q.toDouble().coerceAtLeast(0.1))
        val cosw = cos(w0)
        setCoefficients(
            (1.0 - cosw) / 2.0, 1.0 - cosw, (1.0 - cosw) / 2.0,
            1.0 + alpha, -2.0 * cosw, 1.0 - alpha,
        )
    }

    /** 单声道单样本处理（用于 M/S 支路）。 */
    fun processSample(x: Float, ch: Int = 0): Float {
        val v = x.toDouble()
        val y = b0 * v + z1[ch]
        z1[ch] = b1 * v - a1 * y + z2[ch]
        z2[ch] = b2 * v - a2 * y
        return y.toFloat()
    }

    private fun setCoefficients(
        rawB0: Double,
        rawB1: Double,
        rawB2: Double,
        rawA0: Double,
        rawA1: Double,
        rawA2: Double,
    ) {
        b0 = rawB0 / rawA0
        b1 = rawB1 / rawA0
        b2 = rawB2 / rawA0
        a1 = rawA1 / rawA0
        a2 = rawA2 / rawA0
    }

    fun reset() {
        z1.fill(0.0)
        z2.fill(0.0)
    }

    /** 原地处理交错 PCM，frames 为帧数（每帧 channels 个样点）。 */
    fun processInterleaved(data: FloatArray, frames: Int, channels: Int) {
        for (i in 0 until frames) {
            val base = i * channels
            for (c in 0 until channels) {
                val x = data[base + c].toDouble()
                val y = b0 * x + z1[c]
                z1[c] = b1 * x - a1 * y + z2[c]
                z2[c] = b2 * x - a2 * y
                data[base + c] = y.toFloat()
            }
        }
    }
}
