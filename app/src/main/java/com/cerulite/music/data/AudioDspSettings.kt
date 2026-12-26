package com.cerulite.music.data

import android.content.Context
import androidx.lifecycle.MutableLiveData
import com.cerulite.music.R
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max

/**
 * 全局音频 DSP 设置：10 段均衡器 + 低音增强 + 声道平衡 + 响度均衡。
 * 参数与桌面端 CeruMusic 的 store/Equalizer.ts、store/AudioEffects.ts 保持一致。
 *
 * 音频线程只读取 [snapshot] 这一份不可变快照，UI 写设置只替换快照并持久化，
 * 不重建 ExoPlayer 或 AudioSink，避免打断播放。
 */
object AudioDspSettings {
    const val BAND_COUNT = 10
    val EQ_FREQUENCIES = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    const val EQ_Q = 1.0f
    const val BASS_FREQUENCY = 200f
    const val LOUDNESS_GENTLE = "gentle"
    const val LOUDNESS_STANDARD = "standard"
    const val LOUDNESS_STRONG = "strong"
    /** 均衡器页唯一自定义项，固定位于「关闭」与「重低音」之间。 */
    const val CUSTOM_EQ_NAME = "自定义"

    data class Preset(val name: String, val gains: FloatArray)

    /** OPPO spatial_enhancer 节点参数（逗号分隔字符串持久化）。 */
    class SpatialParams(
        var lowCutHz: Float = 100f,
        var highCutHz: Float = 1000f,
        var itdMs: Float = 0.6f,
        var ildDb: Float = 3f,
        var highWidenDb: Float = 2f,
        var hrtfAngleDeg: Float = 30f,
        var centerFactor: Float = 0.75f,
        var enhancementFactor: Float = 1.5f,
        var hopLength: Int = 1024,
    ) {
        fun encode(): String = listOf(
            lowCutHz, highCutHz, itdMs, ildDb, highWidenDb, hrtfAngleDeg,
            centerFactor, enhancementFactor, hopLength.toFloat(),
        ).joinToString(",") { String.format(java.util.Locale.US, "%.3f", it) }

        companion object {
            fun decode(raw: String?): SpatialParams? {
                if (raw.isNullOrBlank()) return null
                return runCatching {
                    val v = raw.split(",").map { it.toFloat() }
                    if (v.size != 9) return null
                    SpatialParams(
                        v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8].toInt(),
                    )
                }.getOrNull()
            }
        }
    }

    /** OPPO compressor 节点参数（逗号分隔字符串持久化）。 */
    class CompressorParams(
        var thresholdDb: Float = -7.3f,
        var ratio: Float = 2.8f,
        var kneeWidth: Float = 2.8f,
        var attackSec: Float = 0.008f,
        var releaseSec: Float = 0.1f,
        var inputGainDb: Float = 0f,
        var outputGainDb: Float = 0f,
        var makeupGainDb: Float = 0f,
        var msMode: Boolean = false,
    ) {
        fun encode(): String = listOf(
            thresholdDb, ratio, kneeWidth, attackSec, releaseSec,
            inputGainDb, outputGainDb, makeupGainDb, if (msMode) 1f else 0f,
        ).joinToString(",") { String.format(java.util.Locale.US, "%.4f", it) }

        companion object {
            fun decode(raw: String?): CompressorParams? {
                if (raw.isNullOrBlank()) return null
                return runCatching {
                    val v = raw.split(",").map { it.toFloat() }
                    if (v.size != 9) return null
                    CompressorParams(
                        v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8] >= 0.5f,
                    )
                }.getOrNull()
            }
        }
    }

    val BUILTIN_PRESETS: List<Preset> = listOf(
        Preset("Flat(原声)", floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
        Preset("Pop(流行)", floatArrayOf(4f, 3f, 2f, 0f, -2f, -2f, 0f, 2f, 3f, 4f)),
        Preset("Rock(摇滚)", floatArrayOf(5f, 4f, 3f, 1f, -1f, -1f, 1f, 3f, 4f, 5f)),
        Preset("Jazz(爵士)", floatArrayOf(3f, 2f, 1f, 2f, -2f, -2f, 0f, 2f, 3f, 4f)),
        Preset("Classical(古典)", floatArrayOf(4f, 3f, 2f, 1f, -1f, -1f, 0f, 2f, 3f, 4f)),
        Preset("Bass Boost(低音增强)", floatArrayOf(6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f)),
        Preset("Vocal Boost(人声增强)", floatArrayOf(-2f, -2f, -1f, 1f, 4f, 4f, 2f, 1f, 0f, -1f)),
        Preset("Treble Boost(高音增强)", floatArrayOf(0f, 0f, 0f, 0f, 0f, 1f, 3f, 5f, 6f, 7f)),
    )

    /** 均衡器页横滑展示的中文预设，10 段默认增益按预设参数表设置（31~16000Hz，单位 dB）。 */
    val EQ_DISPLAY_PRESETS: List<Preset> = listOf(
        Preset("关闭", floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
        Preset("重低音", floatArrayOf(7f, 5f, 3f, 2f, 0f, 0f, 0f, 0f, 0f, 0f)),
        Preset("流行", floatArrayOf(6f, 5f, -3f, -2f, 5f, 4f, -4f, -3f, 6f, 4f)),
        Preset("摇滚", floatArrayOf(7f, 6f, 2f, 1f, -3f, -4f, 2f, 1f, 4f, 5f)),
        Preset("人声", floatArrayOf(-5f, -6f, -4f, -3f, 3f, 4f, 5f, 4f, -3f, -3f)),
        Preset("电子", floatArrayOf(6f, 5f, 0f, -5f, -4f, 0f, 6f, 8f, 8f, 7f)),
        Preset("扬声器", floatArrayOf(-6f, -4f, -2f, 3f, 4f, 6f, 4f, 0f, -4f, -8f)),
        Preset("古典", floatArrayOf(6f, 7f, 1f, 2f, -1f, 1f, -4f, -6f, -7f, -8f)),
        Preset("慢歌", floatArrayOf(5f, 4f, 2f, 0f, -2f, 0f, 3f, 6f, 7f, 8f)),
        Preset("柔和", floatArrayOf(-5f, -4f, -4f, -4f, 3f, 2f, 4f, 4f, 0f, 0f)),
        Preset("舞曲", floatArrayOf(4f, 3f, -4f, -6f, 0f, 0f, 3f, 4f, 4f, 5f)),
    )

    /** 均衡器页横滑展示的预设：仅当已保存过自定义数据时，才在「关闭」与「重低音」之间插入「自定义」。 */
    fun displayEqPresets(snapshot: Snapshot): List<Preset> {
        val list = mutableListOf<Preset>()
        list.add(EQ_DISPLAY_PRESETS.first())
        if (snapshot.hasCustomEq) list.add(Preset(CUSTOM_EQ_NAME, snapshot.customEq.copyOf()))
        list.addAll(EQ_DISPLAY_PRESETS.drop(1))
        return list
    }

    /** 音效页「推荐音效」卡片，每一项映射到实际的 EQ / 低音 / 响度参数。 */
    data class SoundEffect(
        val name: String,
        val icon: String,
        val desc: String,
        val badge: String? = null,
        val gains: FloatArray,
        val bassGain: Float = 0f,
        val loudness: Boolean = false,
        /** 真实音效图标资源；0 时回退到 emoji。 */
        val iconRes: Int = 0,
        /** OPPO 混响 IR 名称（assets/reverb/oppo_ir.bin 中的 8 种 IR），空表示无混响。 */
        val reverbIr: String = "",
        /** OPPO Graph 混响节点 main_gain（0~300，与 wet_gain 归一化后作为干声权重）。 */
        val reverbMainGain: Int = 0,
        /** OPPO Graph 混响节点 wet_gain（0~300，与 main_gain 归一化后作为湿声权重）。 */
        val reverbWetGain: Int = 0,
        /** OPPO panner 节点等功率声像（-1 左 ~ +1 右），0 表示无偏移。 */
        val effectPan: Float = 0f,
        /** OPPO spatial_enhancer 节点参数编码；空表示无空间增强。 */
        val spatial: String = "",
        /** OPPO compressor 节点参数编码；空表示无压缩。 */
        val compressor: String = "",
    )

    val RECOMMENDED_EFFECTS: List<SoundEffect> = listOf(
        SoundEffect("DJ音效", "🎵", "丰富DJ音乐感", iconRes = R.drawable.dsp_effect_36, gains = floatArrayOf(4.91f, 4.92f, -1.34f, -0.83f, 3.7f, 2.95f, 1.26f, 3.37f, 4.63f, -0.05f), spatial = "370,2600,0.600,3,2,30,0.950,1.500,1024"),
        SoundEffect("3D环绕", "🎵", "声场拓宽，身临其境", iconRes = R.drawable.dsp_effect_11, gains = floatArrayOf(4.22f, 3.35f, 4.32f, 2.25f, -2f, 0f, 3f, 6f, 7f, 8f), reverbIr = "plate", reverbMainGain = 159, reverbWetGain = 65, spatial = "100,2500,0.600,4.100,2,43,1,1.300,2048", compressor = "0.000,20.000,4.000,0.200,1.600,0.200,0.000,-25.700,0"),
        SoundEffect("通用车载音效", "🎵", "还原车载环绕声场", iconRes = R.drawable.dsp_effect_18, gains = floatArrayOf(4f, 4.12f, 3.83f, 5.27f, 2.58f, 0f, 3f, 4f, 4f, 5f), spatial = "230,4000,0.600,3,2,30,0.700,1.500,1024", compressor = "-7.300,2.800,2.800,0.008,0.100,0.000,0.000,0.000,0"),
        SoundEffect("臻享环绕", "🎵", "如临现场般从四周流动而来", iconRes = R.drawable.dsp_effect_38, gains = floatArrayOf(0f, 3.39f, -1.2f, -1.7f, -1.92f, -3.2f, 6.45f, 0f, 2.2f, 4.54f), reverbIr = "plate", reverbMainGain = 300, reverbWetGain = 50, spatial = "200,8000,0.600,3,2,30,0.900,1.600,1024"),
        SoundEffect("古典音效", "🎵", "置身维也纳大厅，不再平淡", iconRes = R.drawable.dsp_effect_37, gains = floatArrayOf(6.46f, 3.9f, 0f, -0.61f, 2.37f, 3.98f, 4.38f, -0.29f, -3.73f, 0f), reverbIr = "theater", reverbMainGain = 130, reverbWetGain = 45),
        SoundEffect("纯净人声", "🎵", "超强近距离，感受人声之细腻", iconRes = R.drawable.dsp_effect_08, gains = floatArrayOf(-1.09f, -0.41f, 3.37f, 4.49f, 4.51f, 8.9f, 10.5f, 10.06f, 0f, 0f)),
        SoundEffect("哈曼卡顿音效", "🎵", "还原经典哈曼卡顿声场", iconRes = R.drawable.dsp_effect_35, gains = floatArrayOf(6f, 7.05f, 5f, -9f, -8.9f, 0.03f, 3.1f, 4f, 2f, -10f), reverbIr = "cardiod", reverbMainGain = 100, reverbWetGain = 42, spatial = "230,8000,0.600,3,2,30,1,2.500,1024"),
        SoundEffect("立体感音效", "🎵", "拓宽立体声层次感", iconRes = R.drawable.dsp_effect_34, gains = floatArrayOf(0f, 0f, 0.71f, 4.06f, 3.47f, 3.12f, 2.98f, -1.02f, 1.97f, -1.52f), spatial = "290,15000,0.600,3,2,30,0.800,2.500,1024"),
        SoundEffect("中国风", "🎵", "乐器与人声清晰交融", iconRes = R.drawable.dsp_effect_01, gains = floatArrayOf(4.6f, 2.65f, 1.91f, 0.31f, -0.89f, 0f, 3f, 6f, 7f, 8f), reverbIr = "theater", reverbMainGain = 300, reverbWetGain = 44),
        SoundEffect("超重低音", "🎵", "适合快节奏歌曲", iconRes = R.drawable.dsp_effect_02, gains = floatArrayOf(7f, 5.09f, 3f, 2f, 0f, 0f, 0f, 0f, 0f, 0f), compressor = "-40.100,1.000,0.000,0.038,0.440,-0.400,-0.700,0.000,1"),
        SoundEffect("复古留声机", "🎵", "体验经典之声", iconRes = R.drawable.dsp_effect_03, gains = floatArrayOf(6f, 6.95f, 1f, 2f, -1f, 1f, -4f, -6f, -7f, -8f), reverbIr = "telephone", reverbMainGain = 0, reverbWetGain = 240),
        SoundEffect("纯净ACG", "🎵", "适合动漫游戏音乐", iconRes = R.drawable.dsp_effect_04, gains = floatArrayOf(3.47f, 3.97f, 7.67f, 5.9f, 0f, 8.2f, 7.27f, 8.6f, 7.68f, 5.32f), reverbIr = "cinema", reverbMainGain = 109, reverbWetGain = 68),
        SoundEffect("极光英伦", "🎵", "更柔和的均衡混响", iconRes = R.drawable.dsp_effect_05, gains = floatArrayOf(5f, 4.05f, 2f, 0f, -2f, 0f, 3f, 6f, 7f, 8f), reverbIr = "plate", reverbMainGain = 100, reverbWetGain = 200),
        SoundEffect("沉浸演唱会", "🎵", "近距离演唱会听感", iconRes = R.drawable.dsp_effect_06, gains = floatArrayOf(7f, 6.05f, 2f, 1f, -3f, -4f, 2f, 1f, 4f, 5f), reverbIr = "cardiod", reverbMainGain = 100, reverbWetGain = 141),
        SoundEffect("次世代Remix", "🎵", "前卫炸场，重构电音", iconRes = R.drawable.dsp_effect_07, gains = floatArrayOf(5f, 4.05f, 2f, 0f, -2f, 0f, 3f, 6f, 7f, 8f), reverbIr = "magnetic", reverbMainGain = 188, reverbWetGain = 47),
        SoundEffect("摇滚经典", "🎵", "复刻摇滚现场张力", iconRes = R.drawable.dsp_effect_09, gains = floatArrayOf(7f, 6.05f, 2f, 1f, -3f, -4f, 2f, 1f, 4f, 5f)),
        SoundEffect("动感扬声器", "🎵", "适合手机外放歌曲", iconRes = R.drawable.dsp_effect_10, gains = floatArrayOf(-6f, -4.09f, -2f, 3f, 4f, 6f, 4f, 0f, -4f, -8f)),
        SoundEffect("全景环绕", "🎵", "立体包裹，沉浸感拉满", iconRes = R.drawable.dsp_effect_12, gains = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f), effectPan = -0.204f, spatial = "120,2800,0.600,3,2,30,0.750,2.800,1024"),
        SoundEffect("动感脉冲", "🎵", "鼓点节拍直击心跳", iconRes = R.drawable.dsp_effect_13, gains = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f), reverbIr = "magnetic", reverbMainGain = 170, reverbWetGain = 63, spatial = "100,2900,0.600,3,2,30,0.750,1.700,2048", compressor = "0.000,14.600,10.400,0.072,0.090,-35.900,0.000,11.700,1"),
        SoundEffect("环绕电竞场", "🎵", "电音节奏，游戏时光", iconRes = R.drawable.dsp_effect_14, gains = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f), reverbIr = "church", reverbMainGain = 154, reverbWetGain = 58, spatial = "100,2900,0.600,3,2,30,0.700,1.500,2048"),
        SoundEffect("空灵音乐厅", "🎵", "仿佛置身于小型音乐厅", iconRes = R.drawable.dsp_effect_15, gains = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f), reverbIr = "cinema", reverbMainGain = 171, reverbWetGain = 87, spatial = "140,3700,0.600,3,2,30,0.900,2.600,2048"),
        SoundEffect("录音棚立体声", "🎵", "模拟棚内混响体验", iconRes = R.drawable.dsp_effect_16, gains = floatArrayOf(3.49f, 3.94f, 3.42f, 3.25f, 0f, 0f, 0f, 0f, 0f, 0f), reverbIr = "church", reverbMainGain = 154, reverbWetGain = 41, spatial = "100,2900,0.600,3,2,30,0.750,1.700,2048", compressor = "0.000,14.600,10.400,0.072,0.090,-35.900,0.000,11.700,1"),
        SoundEffect("黑胶唱片", "🎵", "复刻经典黑胶质感", iconRes = R.drawable.dsp_effect_17, gains = floatArrayOf(5f, 4.05f, 2f, 0f, -2f, 0f, 3f, 6f, 7f, 8f), spatial = "230,4000,0.600,3,2,30,0.700,1.500,1024", compressor = "-7.300,2.800,2.800,0.008,0.100,0.000,0.000,0.000,0"),
        SoundEffect("澎湃低音", "🎵", "澎湃低音直击耳膜", iconRes = R.drawable.dsp_effect_19, gains = floatArrayOf(7.4f, 10.49f, 3.01f, 2.13f, 1.06f, 0f, 0.01f, 2.69f, 6.13f, 6.81f)),
        SoundEffect("狂嗨live", "🎵", "现场狂嗨一秒上头", iconRes = R.drawable.dsp_effect_20, gains = floatArrayOf(0f, 0f, -2.17f, -1.55f, 0f, 0.03f, 2.78f, 0f, 2.71f, 2.79f), reverbIr = "church", reverbMainGain = 97, reverbWetGain = 130, spatial = "120,1000,0.600,3,2,30,1,1.500,1024"),
        SoundEffect("临场人声", "🎵", "人声近距清晰还原", iconRes = R.drawable.dsp_effect_21, gains = floatArrayOf(0f, 0f, 0f, 1.09f, 2.09f, -1.38f, 1.6f, 3.02f, 0.75f, 2.79f)),
        SoundEffect("空间环绕", "🎵", "声音空间立体环绕", iconRes = R.drawable.dsp_effect_22, gains = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f), spatial = "20,1000,0.600,3,2,30,0.950,2.500,1024"),
        SoundEffect("浴室音效", "🎵", "私享环绕 一秒沉浸", iconRes = R.drawable.dsp_effect_23, gains = floatArrayOf(0f, 1.57f, 1.22f, 1.37f, 2.38f, 0.83f, 0f, 0f, -0.07f, -1.41f), reverbIr = "cardiod", reverbMainGain = 64, reverbWetGain = 88),
        SoundEffect("外放增强音效", "🎵", "不带耳机也能听", iconRes = R.drawable.dsp_effect_24, gains = floatArrayOf(1.24f, 1.53f, 0f, -3.4f, -3.35f, 5.68f, 4.46f, 2.87f, 2.04f, 7.26f), reverbIr = "bedding_room", reverbMainGain = 150, reverbWetGain = 125),
        SoundEffect("ktv包房", "🎵", "还原沉浸式欢唱氛围", iconRes = R.drawable.dsp_effect_25, gains = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 3.54f), reverbIr = "cardiod", reverbMainGain = 100, reverbWetGain = 77),
        SoundEffect("电音音效", "🎵", "律动拉满，沉浸动感旋律", iconRes = R.drawable.dsp_effect_26, gains = floatArrayOf(5f, 4.05f, 0f, -1f, -1f, 0f, 6f, 6f, 6f, 2f), spatial = "20,1000,0.600,3,2,30,1,2,1024"),
        SoundEffect("教堂音效", "🎵", "穹顶之下的空灵回响", iconRes = R.drawable.dsp_effect_27, gains = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f), reverbIr = "magnetic", reverbMainGain = 80, reverbWetGain = 56),
        SoundEffect("楼梯间音效", "🎵", "学生时代在楼道听歌的情怀场面", iconRes = R.drawable.dsp_effect_28, gains = floatArrayOf(-5.23f, -2.16f, -0.35f, 0.92f, 4.17f, 6.55f, 5.82f, 6.31f, 6.26f, 10.17f), reverbIr = "church", reverbMainGain = 131, reverbWetGain = 120, spatial = "90,5000,0.600,3,2,30,0.400,2,1024"),
        SoundEffect("50年代爵士", "🎵", "50年代复古蓝调爵士风格", iconRes = R.drawable.dsp_effect_29, gains = floatArrayOf(3.46f, 3.56f, 1.99f, 2.04f, 1.3f, -1.8f, -0.78f, 0.77f, 4.22f, 6.69f), spatial = "400,2700,0.600,3,2,30,0.500,2,1024"),
        SoundEffect("KPOP音效", "🎵", "平平的歌都变得有律动感", iconRes = R.drawable.dsp_effect_30, gains = floatArrayOf(7.55f, 7.86f, 0.85f, 1.52f, 6.48f, 6.86f, -0.13f, -0.8f, 5.49f, 9.32f), reverbIr = "cinema", reverbMainGain = 300, reverbWetGain = 40),
        SoundEffect("助眠音效", "🎵", "配合好歌，彻夜安眠", iconRes = R.drawable.dsp_effect_31, gains = floatArrayOf(0f, 0f, 0.09f, 7.72f, 4.32f, 0.02f, -0.43f, -4.82f, -3.82f, -4.69f), spatial = "20,14500,0.600,3,2,30,0.800,2.100,1024"),
        SoundEffect("沉浸式学习音效", "🎵", "不打扰的同时提高专注力", iconRes = R.drawable.dsp_effect_32, gains = floatArrayOf(1.5f, 5.47f, 2.24f, 0.78f, 0.2f, 0f, -3.49f, -4.1f, -4.61f, -6.55f), reverbIr = "bedding_room", reverbMainGain = 80, reverbWetGain = 12),
        SoundEffect("空灵音效", "🎵", "深邃开阔的听觉空间", iconRes = R.drawable.dsp_effect_33, gains = floatArrayOf(1.5f, 5.47f, 2.24f, 0.78f, 0.2f, 0f, -3.49f, -4.1f, -4.61f, -6.55f), reverbIr = "bedding_room", reverbMainGain = 80, reverbWetGain = 12),
    )


    data class Snapshot(
        val eqEnabled: Boolean = false,
        val gains: FloatArray = FloatArray(BAND_COUNT),
        val presetName: String = EQ_DISPLAY_PRESETS.first().name,
        /** 手动保存的「自定义」均衡器数据；未保存过时不显示该项。 */
        val hasCustomEq: Boolean = false,
        val customEq: FloatArray = FloatArray(BAND_COUNT),
        /** 当前启用的推荐音效名；与均衡器状态完全独立，空表示未启用音效。 */
        val effectName: String = "",
        /** 上一次使用的推荐音效名；总开关关闭后仍保留，供「推荐使用」展示与一键重开。 */
        val lastEffectName: String = "",
        val effectGains: FloatArray = FloatArray(BAND_COUNT),
        val effectBassGain: Float = 0f,
        val effectLoudness: Boolean = false,
        val effectReverbIr: String = "",
        val effectReverbDry: Float = 1f,
        val effectReverbWet: Float = 0f,
        val effectPan: Float = 0f,
        val effectSpatial: String = "",
        val effectCompressor: String = "",
        val bassEnabled: Boolean = false,
        val bassGain: Float = 0f,
        val balanceEnabled: Boolean = true,
        val balanceValue: Float = 0f,
        val loudnessEnabled: Boolean = false,
        val loudnessTarget: String = LOUDNESS_STANDARD,
    ) {
        /** 是否需要对 PCM 做实际处理；全部为中性值时处理器直接透传，零 CPU 开销。 */
        val anyActive: Boolean
            get() = (eqEnabled && gains.any { abs(it) > 0.01f }) ||
                (effectName.isNotBlank() && (
                    effectGains.any { abs(it) > 0.01f } ||
                        abs(effectBassGain) > 0.01f ||
                        effectLoudness ||
                        effectReverbWet > 0.001f ||
                        abs(effectPan) > 0.001f ||
                        effectSpatial.isNotBlank() ||
                        effectCompressor.isNotBlank()
                    )) ||
                (bassEnabled && abs(bassGain) > 0.01f) ||
                (balanceEnabled && abs(balanceValue) > 0.001f) ||
                loudnessEnabled
    }

    private const val PREFS_NAME = "audio_dsp_settings"
    private const val KEY_EQ_ENABLED = "eq_enabled"
    private const val KEY_EQ_GAIN = "eq_gain_"
    private const val KEY_EQ_PRESET = "eq_preset"
    private const val KEY_EQ_CUSTOM_EXISTS = "eq_custom_exists"
    private const val KEY_EQ_CUSTOM_GAIN = "eq_custom_gain_"
    private const val KEY_EFFECT_NAME = "effect_name"
    private const val KEY_LAST_EFFECT_NAME = "last_effect_name"
    private const val KEY_EFFECT_GAIN = "effect_gain_"
    private const val KEY_EFFECT_BASS_GAIN = "effect_bass_gain"
    private const val KEY_EFFECT_LOUDNESS = "effect_loudness"
    private const val KEY_EFFECT_REVERB_IR = "effect_reverb_ir"
    private const val KEY_EFFECT_REVERB_DRY = "effect_reverb_dry"
    private const val KEY_EFFECT_REVERB_WET = "effect_reverb_wet"
    private const val KEY_EFFECT_PAN = "effect_pan"
    private const val KEY_EFFECT_SPATIAL = "effect_spatial"
    private const val KEY_EFFECT_COMPRESSOR = "effect_compressor"
    private const val KEY_BASS_ENABLED = "bass_enabled"
    private const val KEY_BASS_GAIN = "bass_gain"
    private const val KEY_BALANCE_ENABLED = "balance_enabled"
    private const val KEY_BALANCE_VALUE = "balance_value"
    private const val KEY_LOUDNESS_ENABLED = "loudness_enabled"
    private const val KEY_LOUDNESS_TARGET = "loudness_target"
    private const val KEY_CUSTOM_PRESETS = "custom_presets"

    @Volatile
    private var current: Snapshot = Snapshot()
    @Volatile
    private var loaded = false
    /** 供音频 DSP 处理器懒加载 assets 中的 HRIR 系数。 */
    @Volatile
    var appContext: Context? = null
    val snapshot: Snapshot get() = current
    val changeVersion = MutableLiveData(0)

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun init(context: Context) {
        appContext = context.applicationContext
        if (loaded) return
        loaded = true
        val p = prefs(context)
        current = Snapshot(
            eqEnabled = p.getBoolean(KEY_EQ_ENABLED, false),
            gains = FloatArray(BAND_COUNT) { i ->
                p.getFloat("$KEY_EQ_GAIN$i", 0f).coerceIn(-12f, 12f)
            },
            presetName = p.getString(KEY_EQ_PRESET, EQ_DISPLAY_PRESETS.first().name)
                ?: EQ_DISPLAY_PRESETS.first().name,
            hasCustomEq = p.getBoolean(KEY_EQ_CUSTOM_EXISTS, false),
            customEq = FloatArray(BAND_COUNT) { i ->
                p.getFloat("$KEY_EQ_CUSTOM_GAIN$i", 0f).coerceIn(-12f, 12f)
            },
            effectName = p.getString(KEY_EFFECT_NAME, "") ?: "",
            lastEffectName = p.getString(KEY_LAST_EFFECT_NAME, "")?.takeIf { it.isNotBlank() }
                ?: (p.getString(KEY_EFFECT_NAME, "") ?: ""),
            effectGains = FloatArray(BAND_COUNT) { i ->
                p.getFloat("$KEY_EFFECT_GAIN$i", 0f).coerceIn(-12f, 12f)
            },
            effectBassGain = p.getFloat(KEY_EFFECT_BASS_GAIN, 0f).coerceIn(-12f, 12f),
            effectLoudness = p.getBoolean(KEY_EFFECT_LOUDNESS, false),
            effectReverbIr = p.getString(KEY_EFFECT_REVERB_IR, "") ?: "",
            effectReverbDry = p.getFloat(KEY_EFFECT_REVERB_DRY, 1f).coerceIn(0f, 2f),
            effectReverbWet = p.getFloat(KEY_EFFECT_REVERB_WET, 0f).coerceIn(0f, 2f),
            effectPan = p.getFloat(KEY_EFFECT_PAN, 0f).coerceIn(-1f, 1f),
            effectSpatial = p.getString(KEY_EFFECT_SPATIAL, "") ?: "",
            effectCompressor = p.getString(KEY_EFFECT_COMPRESSOR, "") ?: "",
            bassEnabled = p.getBoolean(KEY_BASS_ENABLED, false),
            bassGain = p.getFloat(KEY_BASS_GAIN, 0f).coerceIn(-12f, 12f),
            balanceEnabled = p.getBoolean(KEY_BALANCE_ENABLED, true),
            balanceValue = p.getFloat(KEY_BALANCE_VALUE, 0f).coerceIn(-1f, 1f),
            loudnessEnabled = p.getBoolean(KEY_LOUDNESS_ENABLED, false),
            loudnessTarget = p.getString(KEY_LOUDNESS_TARGET, LOUDNESS_STANDARD)
                ?: LOUDNESS_STANDARD,
        )
        changeVersion.postValue((changeVersion.value ?: 0) + 1)
    }

    @Synchronized
    fun update(context: Context, transform: (Snapshot) -> Snapshot) {
        init(context)
        val next = transform(current).let {
            it.copy(gains = it.gains.copyOf(), customEq = it.customEq.copyOf())
        }
        val p = prefs(context)
        p.edit().apply {
            putBoolean(KEY_EQ_ENABLED, next.eqEnabled)
            for (i in 0 until BAND_COUNT) putFloat("$KEY_EQ_GAIN$i", next.gains[i].coerceIn(-12f, 12f))
            putString(KEY_EQ_PRESET, next.presetName)
            putBoolean(KEY_EQ_CUSTOM_EXISTS, next.hasCustomEq)
            for (i in 0 until BAND_COUNT) putFloat("$KEY_EQ_CUSTOM_GAIN$i", next.customEq[i].coerceIn(-12f, 12f))
            putString(KEY_EFFECT_NAME, next.effectName)
            putString(KEY_LAST_EFFECT_NAME, next.lastEffectName)
            for (i in 0 until BAND_COUNT) putFloat("$KEY_EFFECT_GAIN$i", next.effectGains[i].coerceIn(-12f, 12f))
            putFloat(KEY_EFFECT_BASS_GAIN, next.effectBassGain.coerceIn(-12f, 12f))
            putBoolean(KEY_EFFECT_LOUDNESS, next.effectLoudness)
            putString(KEY_EFFECT_REVERB_IR, next.effectReverbIr)
            putFloat(KEY_EFFECT_REVERB_DRY, next.effectReverbDry)
            putFloat(KEY_EFFECT_REVERB_WET, next.effectReverbWet)
            putFloat(KEY_EFFECT_PAN, next.effectPan)
            putString(KEY_EFFECT_SPATIAL, next.effectSpatial)
            putString(KEY_EFFECT_COMPRESSOR, next.effectCompressor)
            putBoolean(KEY_BASS_ENABLED, next.bassEnabled)
            putFloat(KEY_BASS_GAIN, next.bassGain.coerceIn(-12f, 12f))
            putBoolean(KEY_BALANCE_ENABLED, next.balanceEnabled)
            putFloat(KEY_BALANCE_VALUE, next.balanceValue.coerceIn(-1f, 1f))
            putBoolean(KEY_LOUDNESS_ENABLED, next.loudnessEnabled)
            putString(KEY_LOUDNESS_TARGET, next.loudnessTarget)
            apply()
        }
        current = next
        changeVersion.postValue((changeVersion.value ?: 0) + 1)
    }

    fun customPresets(context: Context): List<Preset> {
        val raw = prefs(context).getString(KEY_CUSTOM_PRESETS, "") ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = obj.optString("name")
                val gainsArr = obj.optJSONArray("gains") ?: return@mapNotNull null
                if (name.isBlank() || gainsArr.length() != BAND_COUNT) return@mapNotNull null
                Preset(name, FloatArray(BAND_COUNT) { j -> gainsArr.optDouble(j, 0.0).toFloat().coerceIn(-12f, 12f) })
            }
        }.getOrDefault(emptyList())
    }

    fun saveCustomPreset(context: Context, name: String, gains: FloatArray) {
        val trimmed = name.trim()
        if (trimmed.isBlank() || gains.size != BAND_COUNT) return
        val list = customPresets(context).filterNot { it.name == trimmed }.toMutableList()
        list.add(Preset(trimmed, gains.copyOf()))
        writeCustomPresets(context, list)
    }

    fun deleteCustomPreset(context: Context, name: String) {
        writeCustomPresets(context, customPresets(context).filterNot { it.name == name })
    }

    private fun writeCustomPresets(context: Context, presets: List<Preset>) {
        val arr = JSONArray()
        presets.forEach { preset ->
            val obj = JSONObject()
            obj.put("name", preset.name)
            val gainsArr = JSONArray()
            preset.gains.forEach { gainsArr.put(it.toDouble()) }
            obj.put("gains", gainsArr)
            arr.put(obj)
        }
        prefs(context).edit().putString(KEY_CUSTOM_PRESETS, arr.toString()).apply()
        changeVersion.postValue((changeVersion.value ?: 0) + 1)
    }

    /** 导出全部 EQ 设置（含自定义预设）为 JSON，供备份或分享。 */
    fun exportJson(context: Context): String {
        val obj = JSONObject()
        obj.put("version", 1)
        obj.put("eqEnabled", current.eqEnabled)
        obj.put("gains", JSONArray().apply { current.gains.forEach { put(it.toDouble()) } })
        obj.put("presetName", current.presetName)
        val custom = JSONArray()
        customPresets(context).forEach { preset ->
            val item = JSONObject()
            item.put("name", preset.name)
            item.put("gains", JSONArray().apply { preset.gains.forEach { put(it.toDouble()) } })
            custom.put(item)
        }
        obj.put("customPresets", custom)
        return obj.toString(2)
    }

    fun importJson(context: Context, json: String): Boolean = runCatching {
        val obj = JSONObject(json)
        val gainsArr = obj.getJSONArray("gains")
        if (gainsArr.length() != BAND_COUNT) return false
        val gains = FloatArray(BAND_COUNT) { i -> gainsArr.optDouble(i, 0.0).toFloat().coerceIn(-12f, 12f) }
        val custom = mutableListOf<Preset>()
        obj.optJSONArray("customPresets")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val g = item.optJSONArray("gains") ?: continue
                if (g.length() != BAND_COUNT) continue
                custom.add(
                    Preset(
                        item.optString("name").ifBlank { "自定义 ${i + 1}" },
                        FloatArray(BAND_COUNT) { j -> g.optDouble(j, 0.0).toFloat().coerceIn(-12f, 12f) },
                    ),
                )
            }
        }
        writeCustomPresets(context, custom)
        update(context) { it.copy(
            eqEnabled = obj.optBoolean("eqEnabled", it.eqEnabled),
            gains = gains,
            presetName = obj.optString("presetName", "自定义"),
        ) }
        true
    }.getOrDefault(false)

    fun presetByName(context: Context, name: String): Preset? =
        BUILTIN_PRESETS.firstOrNull { it.name == name }
            ?: customPresets(context).firstOrNull { it.name == name }

    fun allPresets(context: Context): List<Preset> = BUILTIN_PRESETS + customPresets(context)
}
