package com.cerulite.music.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.R
import com.cerulite.music.data.AudioDspSettings
import com.cerulite.music.ui.MiniPlayerHeight
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.ui.theme.BorderMuted
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.ui.theme.Ink
import com.cerulite.music.ui.theme.InkMuted
import com.cerulite.music.ui.theme.InkSubtle
import com.cerulite.music.util.AppToast
import kotlin.math.abs
import kotlin.math.round

private const val TAB_EFFECTS = 0
private const val TAB_EQUALIZER = 1
private const val TAB_ADVANCED = 2

private val TAB_LABELS = listOf("音效", "均衡器", "高级音效")

/** 均衡器滑杆固定可见频段数（按样图一屏 7 轨道）。 */
private const val EQ_VISIBLE_BANDS = 7

/** 混响节点 main_gain / wet_gain 归一化后的干湿权重。 */
private fun reverbWeightSum(effect: AudioDspSettings.SoundEffect): Int =
    if (effect.reverbIr.isNotBlank()) effect.reverbMainGain + effect.reverbWetGain else 0

private fun reverbDry(effect: AudioDspSettings.SoundEffect): Float {
    val sum = reverbWeightSum(effect)
    return if (sum > 0) effect.reverbMainGain.toFloat() / sum else 1f
}

private fun reverbWet(effect: AudioDspSettings.SoundEffect): Float {
    val sum = reverbWeightSum(effect)
    return if (sum > 0) effect.reverbWetGain.toFloat() / sum else 0f
}

private fun gainsEqual(a: FloatArray, b: FloatArray): Boolean {
    if (a.size != b.size) return false
    return a.indices.all { abs(a[it] - b[it]) < 0.05f }
}

/** 仅比较需要「保存」的均衡器与高级音效参数；推荐音效操作会同步更新基线。 */
private fun sameSnapshot(a: AudioDspSettings.Snapshot, b: AudioDspSettings.Snapshot): Boolean =
    a.eqEnabled == b.eqEnabled &&
        gainsEqual(a.gains, b.gains) &&
        a.presetName == b.presetName &&
        a.bassEnabled == b.bassEnabled &&
        abs(a.bassGain - b.bassGain) < 0.05f &&
        a.balanceEnabled == b.balanceEnabled &&
        abs(a.balanceValue - b.balanceValue) < 0.001f &&
        a.loudnessEnabled == b.loudnessEnabled &&
        a.loudnessTarget == b.loudnessTarget

private fun eqChanged(a: AudioDspSettings.Snapshot, b: AudioDspSettings.Snapshot): Boolean =
    a.eqEnabled != b.eqEnabled || !gainsEqual(a.gains, b.gains) || a.presetName != b.presetName

private fun advancedChanged(a: AudioDspSettings.Snapshot, b: AudioDspSettings.Snapshot): Boolean =
    a.bassEnabled != b.bassEnabled ||
        abs(a.bassGain - b.bassGain) >= 0.05f ||
        a.balanceEnabled != b.balanceEnabled ||
        abs(a.balanceValue - b.balanceValue) >= 0.001f ||
        a.loudnessEnabled != b.loudnessEnabled ||
        a.loudnessTarget != b.loudnessTarget

/** 按设计稿实现的「音效 / 均衡器 / 高级音效」三标签界面，颜色全部跟随当前主题色。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioDspScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    // 同步初始化，保证首次组合读到的就是磁盘快照，不依赖 LiveData 异步回推导致首帧不高亮「关闭」
    AudioDspSettings.init(context)
    val version by AudioDspSettings.changeVersion.observeAsState(AudioDspSettings.changeVersion.value ?: 0)
    @Suppress("UNUSED_VARIABLE")
    val rev = version
    val snap = AudioDspSettings.snapshot

    var tab by rememberSaveable { mutableStateOf(TAB_EFFECTS) }
    // 进入页面时的基线；未保存的均衡器/高级音效调节在返回时回滚，点「保存」才把当前快照确认为基线。
    var saved by remember { mutableStateOf(snap) }

    fun apply(transform: (AudioDspSettings.Snapshot) -> AudioDspSettings.Snapshot) {
        AudioDspSettings.update(context, transform)
    }

    fun commit() {
        saved = AudioDspSettings.snapshot
        AppToast.show(context, "已保存音效设置", AppToast.SHORT)
    }

    /** 切换预设或拖动滑杆都即时生效；commitBaseline=true 表示预设点击，无需保存、不回滚。 */
    fun applyEqGains(gains: FloatArray, presetName: String, commitBaseline: Boolean) {
        val eqOn = gains.any { g -> abs(g) > 0.01f }
        apply {
            it.copy(
                eqEnabled = eqOn,
                gains = gains.copyOf(),
                presetName = presetName,
                effectName = if (eqOn) "" else it.effectName,
                effectGains = if (eqOn) FloatArray(AudioDspSettings.BAND_COUNT) else it.effectGains,
                effectBassGain = if (eqOn) 0f else it.effectBassGain,
                effectLoudness = if (eqOn) false else it.effectLoudness,
                effectReverbIr = if (eqOn) "" else it.effectReverbIr,
                effectReverbDry = if (eqOn) 1f else it.effectReverbDry,
                effectReverbWet = if (eqOn) 0f else it.effectReverbWet,
                effectPan = if (eqOn) 0f else it.effectPan,
                effectSpatial = if (eqOn) "" else it.effectSpatial,
                effectCompressor = if (eqOn) "" else it.effectCompressor,
            )
        }
        if (commitBaseline) saved = AudioDspSettings.snapshot
    }

    /** 保存均衡器数据只写入「自定义」项，不修改任何内置预设。 */
    fun saveEqCustom() {
        val gains = AudioDspSettings.snapshot.gains.copyOf()
        val eqOn = gains.any { g -> abs(g) > 0.01f }
        apply {
            it.copy(
                eqEnabled = eqOn,
                gains = gains,
                presetName = AudioDspSettings.CUSTOM_EQ_NAME,
                hasCustomEq = true,
                customEq = gains.copyOf(),
                effectName = if (eqOn) "" else it.effectName,
                effectGains = if (eqOn) FloatArray(AudioDspSettings.BAND_COUNT) else it.effectGains,
                effectBassGain = if (eqOn) 0f else it.effectBassGain,
                effectLoudness = if (eqOn) false else it.effectLoudness,
                effectReverbIr = if (eqOn) "" else it.effectReverbIr,
                effectReverbDry = if (eqOn) 1f else it.effectReverbDry,
                effectReverbWet = if (eqOn) 0f else it.effectReverbWet,
                effectPan = if (eqOn) 0f else it.effectPan,
                effectSpatial = if (eqOn) "" else it.effectSpatial,
                effectCompressor = if (eqOn) "" else it.effectCompressor,
            )
        }
        saved = AudioDspSettings.snapshot
        AppToast.show(context, "已保存到「自定义」", AppToast.SHORT)
    }

    val backWithRollback = {
        val current = AudioDspSettings.snapshot
        if (!sameSnapshot(current, saved)) {
            AudioDspSettings.update(context) { saved }
        }
        onBack()
    }

    // 推荐音效与均衡器互斥：启用音效时均衡器归位「关闭」，启用均衡器时自动关闭推荐音效。
    val masterOn = snap.effectName.isNotBlank()

    fun applyEffect(effect: AudioDspSettings.SoundEffect) {
        apply {
            it.copy(
                eqEnabled = false,
                gains = FloatArray(AudioDspSettings.BAND_COUNT),
                presetName = AudioDspSettings.EQ_DISPLAY_PRESETS.first().name,
                effectName = effect.name,
                lastEffectName = effect.name,
                effectGains = effect.gains.copyOf(),
                effectBassGain = effect.bassGain,
                effectLoudness = effect.loudness,
                effectReverbIr = effect.reverbIr,
                effectReverbDry = reverbDry(effect),
                effectReverbWet = reverbWet(effect),
                effectPan = effect.effectPan,
                effectSpatial = effect.spatial,
                effectCompressor = effect.compressor,
            )
        }
        // 音效与均衡器归位都直接生效，不进入「保存/回滚」流程
        saved = AudioDspSettings.snapshot
    }

    fun toggleMaster(enabled: Boolean) {
        if (enabled) {
            val target = snap.lastEffectName.ifBlank { AudioDspSettings.RECOMMENDED_EFFECTS.first().name }
            val effect = AudioDspSettings.RECOMMENDED_EFFECTS.firstOrNull { it.name == target }
                ?: AudioDspSettings.RECOMMENDED_EFFECTS.first()
            applyEffect(effect)
        } else {
            apply {
                it.copy(
                    effectName = "",
                    effectGains = FloatArray(AudioDspSettings.BAND_COUNT),
                    effectBassGain = 0f,
                    effectLoudness = false,
                    effectReverbIr = "",
                    effectReverbDry = 1f,
                    effectReverbWet = 0f,
                    effectPan = 0f,
                    effectSpatial = "",
                    effectCompressor = "",
                )
            }
            saved = AudioDspSettings.snapshot
        }
    }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background),
        ) {
            DspTabBar(selected = tab, onSelect = { tab = it }, onBack = backWithRollback)

            when (tab) {
                TAB_EFFECTS -> EffectsTab(
                    recommendedEffectName = snap.lastEffectName.ifBlank {
                        AudioDspSettings.RECOMMENDED_EFFECTS.first().name
                    },
                    activeEffectName = snap.effectName,
                    masterOn = masterOn,
                    onUseEffect = ::applyEffect,
                    onToggleMaster = ::toggleMaster,
                )

                TAB_EQUALIZER -> EqualizerTab(
                    snap = snap,
                    showSave = eqChanged(snap, saved),
                    onPreset = { preset ->
                        val gains = if (preset.name == AudioDspSettings.CUSTOM_EQ_NAME) {
                            snap.customEq
                        } else {
                            preset.gains
                        }
                        applyEqGains(gains, preset.name, commitBaseline = true)
                    },
                    onGainChange = { index, gain ->
                        val next = AudioDspSettings.snapshot.gains.copyOf()
                        next[index] = gain
                        val matched = AudioDspSettings.EQ_DISPLAY_PRESETS.firstOrNull { p -> gainsEqual(p.gains, next) }
                        applyEqGains(next, matched?.name ?: AudioDspSettings.CUSTOM_EQ_NAME, commitBaseline = false)
                    },
                    onSave = ::saveEqCustom,
                )

                else -> AdvancedTab(
                    snap = snap,
                    showSave = advancedChanged(snap, saved),
                    onUpdate = { transform ->
                        apply(transform)
                    },
                    onSave = ::commit,
                )
            }
        }
    }
}

/** 顶部返回箭头 + 三标签胶囊（音效 / 均衡器 / 高级音效）。 */
@Composable
private fun DspTabBar(selected: Int, onSelect: (Int) -> Unit, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(76.dp)
            .padding(start = 18.dp, end = 20.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = Ink,
                modifier = Modifier.size(24.dp),
            )
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 300.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TAB_LABELS.forEachIndexed { index, label ->
                    val active = selected == index
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (active) MaterialTheme.colorScheme.surface else Color.Transparent)
                            .clickable { onSelect(index) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            fontSize = 15.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) Ink else InkMuted,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.size(24.dp))
    }
}

/** 音效页：推荐音效 2 列卡片网格 + 底部常驻「推荐使用」总开关。 */
@Composable
private fun EffectsTab(
    recommendedEffectName: String,
    activeEffectName: String,
    masterOn: Boolean,
    onUseEffect: (AudioDspSettings.SoundEffect) -> Unit,
    onToggleMaster: (Boolean) -> Unit,
) {
    val effects = AudioDspSettings.RECOMMENDED_EFFECTS
    var showSystemTip by remember { mutableStateOf(false) }
    val tipBlue = Color(0xFF117AFF)
    val brandColor = Brand
    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("推荐音效", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Ink)
                Spacer(Modifier.weight(1f))
                Row(
                    modifier = Modifier.clickable { showSystemTip = !showSystemTip },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("系统音效", fontSize = 13.sp, color = Brand)
                    Spacer(Modifier.width(4.dp))
                    Canvas(modifier = Modifier.size(15.dp)) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val unit = size.minDimension / 15f
                        drawCircle(color = brandColor, radius = size.minDimension / 2f)
                        val stroke = 1.5f * unit
                        drawLine(
                            color = Color.White,
                            start = Offset(cx, cy - 3.5f * unit),
                            end = Offset(cx, cy + 0.5f * unit),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round,
                        )
                        drawCircle(
                            color = Color.White,
                            radius = stroke / 2f,
                            center = Offset(cx, cy + 3f * unit),
                        )
                    }
                }
            }

            Box(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .padding(bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    for (row in 0 until (effects.size + 1) / 2) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            for (col in 0..1) {
                                val index = row * 2 + col
                                if (index < effects.size) {
                                    val effect = effects[index]
                                    val active = masterOn && activeEffectName == effect.name
                                    SoundEffectCard(
                                        effect = effect,
                                        active = active,
                                        onUse = { onUseEffect(effect) },
                                        modifier = Modifier.weight(1f),
                                    )
                                } else {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                        .height(60.dp)
                        .shadow(elevation = 6.dp, shape = RoundedCornerShape(16.dp))
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RecommendedEffectIcon()
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "推荐使用：$recommendedEffectName",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    DspSwitch(checked = masterOn, onCheckedChange = onToggleMaster)
                }
            }
        }

        if (showSystemTip) {
            // 点击气泡外任意处或关闭按钮即可收起
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { showSystemTip = false },
            ) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 54.dp, start = 12.dp, end = 14.dp),
                ) {
                    Canvas(
                        modifier = Modifier
                            .size(18.dp, 10.dp)
                            .align(Alignment.End)
                            .padding(end = 26.dp),
                    ) {
                        val w = size.width
                        val h = size.height
                        drawPath(
                            Path().apply {
                                moveTo(0f, h)
                                lineTo(w, 0f)
                                lineTo(w, h)
                                close()
                            },
                            color = tipBlue,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .shadow(elevation = 6.dp, shape = RoundedCornerShape(16.dp))
                            .clip(RoundedCornerShape(16.dp))
                            .background(tipBlue)
                            .padding(start = 18.dp, end = 14.dp, top = 18.dp, bottom = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "为了保证App新的音效体验，请您先关闭系统音效后再试听，避免音频失真(操作方法:在系统音效界面点击关闭杜比全景声或切换到原声)。",
                            fontSize = 16.sp,
                            lineHeight = 24.sp,
                            color = Color.White,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.28f))
                                .clickable { showSystemTip = false },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "×",
                                fontSize = 20.sp,
                                color = Color.White,
                                lineHeight = 20.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 底部常驻条左侧的圆形波形图标。 */
@Composable
private fun RecommendedEffectIcon() {
    val iconColor = Ink
    Canvas(modifier = Modifier.size(24.dp)) {
        val stroke = 1.6.dp.toPx()
        val r = size.minDimension / 2f - stroke
        drawCircle(color = iconColor, radius = r, style = Stroke(width = stroke))
        val cy = size.height / 2f
        val w = size.width
        val p = Path().apply {
            moveTo(w * 0.20f, cy)
            lineTo(w * 0.32f, cy)
            lineTo(w * 0.40f, cy - size.height * 0.18f)
            lineTo(w * 0.50f, cy + size.height * 0.20f)
            lineTo(w * 0.60f, cy - size.height * 0.12f)
            lineTo(w * 0.68f, cy)
            lineTo(w * 0.80f, cy)
        }
        drawPath(p, color = iconColor, style = Stroke(width = stroke, cap = StrokeCap.Round))
    }
}

@Composable
private fun SoundEffectCard(
    effect: AudioDspSettings.SoundEffect,
    active: Boolean,
    onUse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .height(200.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.fillMaxWidth().height(22.dp))
        if (effect.iconRes != 0) {
            Image(
                painter = painterResource(effect.iconRes),
                contentDescription = effect.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape),
            )
        } else {
            Text(effect.icon, fontSize = 34.sp, lineHeight = 42.sp)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            effect.name,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            effect.desc,
            fontSize = 11.sp,
            color = InkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .width(78.dp)
                .height(34.dp)
                .clip(RoundedCornerShape(17.dp))
                .background(if (active) Brand else MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(onClick = onUse),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (active) "使用中" else "使用",
                fontSize = 13.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) AppTheme.palette.onAccent else Ink,
            )
        }
    }
}

/** 均衡器页：预设横滑 + 频谱曲线 + 10 段竖滑杆 + 条件显示的保存栏。 */
@Composable
private fun EqualizerTab(
    snap: AudioDspSettings.Snapshot,
    showSave: Boolean,
    onPreset: (AudioDspSettings.Preset) -> Unit,
    onGainChange: (Int, Float) -> Unit,
    onSave: () -> Unit,
) {
    val presets = AudioDspSettings.displayEqPresets(snap)
    // 均衡器关闭时实际生效增益为全 0（与 DSP 一致），界面同步显示平直曲线与「关闭」高亮
    val effectiveGains = if (snap.eqEnabled) snap.gains else FloatArray(AudioDspSettings.BAND_COUNT)
    val activePresetIndex = when {
        // 自定义与某一内置预设增益相同时，优先高亮「自定义」
        snap.eqEnabled && snap.hasCustomEq && gainsEqual(snap.customEq, effectiveGains) -> 1
        else -> presets.indexOfFirst { gainsEqual(it.gains, effectiveGains) }.let {
            if (it >= 0) it else if (effectiveGains.all { g -> abs(g) < 0.05f }) 0 else -1
        }
    }
    val trackColor = BorderMuted
    val activeColor = Brand.copy(alpha = 0.35f)
    val thumbColor = Brand

    // 频谱高亮窗口与下方 7 轨道共用同一滚动状态
    val bandWidth = 40.dp
    val windowWidth = bandWidth * EQ_VISIBLE_BANDS
    val density = LocalDensity.current
    val bandPx = with(density) { bandWidth.toPx() }
    val eqScroll = rememberScrollState()
    val visibleStart = if (bandPx > 0f) {
        (round(eqScroll.value / bandPx).toInt()).coerceIn(0, AudioDspSettings.BAND_COUNT - EQ_VISIBLE_BANDS)
    } else 0
    LaunchedEffect(eqScroll.isScrollInProgress) {
        if (!eqScroll.isScrollInProgress) {
            val target = (round(eqScroll.value / bandPx) * bandPx)
                .toInt()
                .coerceIn(0, eqScroll.maxValue)
            eqScroll.animateScrollTo(target)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            itemsIndexed(presets) { index, preset ->
                val active = index == activePresetIndex
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .height(50.dp)
                        .clickable { onPreset(preset) },
                ) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        preset.name,
                        fontSize = 15.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) Ink else InkMuted,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (active) {
                        Box(
                            modifier = Modifier
                                .width(32.dp)
                                .height(2.5.dp)
                                .clip(RoundedCornerShape(1.dp))
                                .background(Brand),
                        )
                    }
                }
            }
        }

        // 按样图精确刻度：频谱 120dp、上留白 52dp、轨道 322dp（段间距 40dp、一屏 7 段）、
        // 标签间距 14dp、下留白 74dp；纵向不足时滚动，保证大留白不被压缩。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            SpectrumCurve(gains = effectiveGains, visibleStart = visibleStart)
            Spacer(Modifier.height(52.dp))
            Row(modifier = Modifier.fillMaxWidth()) {
                // 左侧 dB 刻度固定列，与 322dp 轨道上下对齐，不随滑杆横滑
                Column(
                    modifier = Modifier
                        .width(64.dp)
                        .height(322.dp)
                        .padding(start = 20.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("+12dB", fontSize = 13.sp, color = InkMuted)
                    Text("0dB", fontSize = 13.sp, color = InkMuted)
                    Text("-12dB", fontSize = 13.sp, color = InkMuted)
                }
                // 固定 7 列窗口，滑杆与标签同步横滑并吸附到整列，滑动前后都正好显示 7 个完整轨道
                Column(
                    modifier = Modifier
                        .width(windowWidth)
                        .horizontalScroll(eqScroll),
                ) {
                    Row(modifier = Modifier.height(322.dp)) {
                        AudioDspSettings.EQ_FREQUENCIES.forEachIndexed { index, _ ->
                            Column(
                                modifier = Modifier
                                    .width(bandWidth)
                                    .fillMaxHeight(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                VerticalEqSlider(
                                    gain = effectiveGains[index],
                                    onGainChange = { onGainChange(index, it) },
                                    trackColor = trackColor,
                                    activeColor = activeColor,
                                    thumbColor = thumbColor,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row {
                        AudioDspSettings.EQ_FREQUENCIES.forEach { freq ->
                            val label = if (freq >= 1000f) "${(freq / 1000f).toInt()}K" else freq.toInt().toString()
                            Box(
                                modifier = Modifier.width(bandWidth),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    label,
                                    fontSize = 13.sp,
                                    color = InkMuted,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(74.dp))
        }
        if (showSave) {
            SaveBar(onSave = onSave)
        }
    }
}

/** 主题色频谱背景 + 随滑杆同步的 3 段遮罩 + 清晰虚线 + 曲线 + 最下虚线之下的 dB 数值。 */
@Composable
private fun SpectrumCurve(gains: FloatArray, visibleStart: Int) {
    val shadeColor = MaterialTheme.colorScheme.background.copy(alpha = 0.5f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(120.dp)
            .background(
                Brush.horizontalGradient(
                    listOf(Brand, Brand.copy(alpha = 0.72f), Brand.copy(alpha = 0.38f)),
                ),
            ),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val step = w / AudioDspSettings.BAND_COUNT
            val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 5f))
            val gridColor = Color.White.copy(alpha = 0.78f)
            val dashColor = Color.White.copy(alpha = 0.62f)
            val topLine = h * 0.04f
            val bottomLine = h * 0.85f

            // 始终遮住当前 7 轨道窗口之外的 3 个频段，随下方轨道横滑同步移动
            val end = visibleStart + EQ_VISIBLE_BANDS
            for (i in gains.indices) {
                if (i < visibleStart || i >= end) {
                    drawRect(
                        color = shadeColor,
                        topLeft = Offset(step * i, 0f),
                        size = Size(step + 0.5f, h),
                    )
                }
            }

            // 竖线对齐每个频段中心，且只画到最后一条虚线为止，不延伸到数字区
            for (i in gains.indices) {
                val x = step * (i + 0.5f)
                drawLine(gridColor, Offset(x, 0f), Offset(x, bottomLine), strokeWidth = 1.3.dp.toPx())
            }
            // 与样图一致：5 条等距横线（间距约 24.3dp），中间 0.44h 为实线 0dB，
            // 最下虚线在 0.85h，数值紧贴其下方
            for (y in listOf(topLine, h * 0.24f, h * 0.64f, bottomLine)) {
                drawLine(
                    dashColor,
                    Offset(0f, y),
                    Offset(w, y),
                    strokeWidth = 1.2.dp.toPx(),
                    pathEffect = dash,
                )
            }
            // 第三条横线（0dB 中线）同样为虚线，略亮以便区分
            drawLine(
                Color.White.copy(alpha = 0.9f),
                Offset(0f, h * 0.44f),
                Offset(w, h * 0.44f),
                strokeWidth = 1.4.dp.toPx(),
                pathEffect = dash,
            )

            // +12dB 落在最上虚线，-12dB 落在最下虚线，其余 dB 线性均匀分布
            val points = gains.mapIndexed { i, gain ->
                val x = step * (i + 0.5f)
                val ratio = (12f - gain.coerceIn(-12f, 12f)) / 24f
                val y = topLine + ratio * (bottomLine - topLine)
                Offset(x, y)
            }
            val path = Path().apply {
                moveTo(0f, points.first().y)
                lineTo(points.first().x, points.first().y)
                for (i in 1 until points.size) {
                    val prev = points[i - 1]
                    val cur = points[i]
                    val midX = (prev.x + cur.x) / 2f
                    cubicTo(midX, prev.y, midX, cur.y, cur.x, cur.y)
                }
                lineTo(w, points.last().y)
            }
            drawPath(path, Color.White, style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round))
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .height(20.dp)
                .offset(y = (-2).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            gains.forEach { gain ->
                Text(
                    round(gain).toInt().toString(),
                    fontSize = 11.sp,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 10 段均衡器竖滑杆：拖动或点击定位，浅色已选从滑块位置向下延伸。 */
@Composable
private fun VerticalEqSlider(
    gain: Float,
    onGainChange: (Float) -> Unit,
    trackColor: Color,
    activeColor: Color,
    thumbColor: Color,
) {
    val callback = rememberUpdatedState(onGainChange)
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (change.pressed) {
                            val thumbR = 8.dp.toPx()
                            val usable = (size.height - thumbR * 2f).coerceAtLeast(1f)
                            val thumbY = (change.position.y - thumbR).coerceIn(0f, usable)
                            val value = 12f - (thumbY / usable) * 24f
                            callback.value((round(value * 2f) / 2f).coerceIn(-12f, 12f))
                            change.consume()
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        val h = size.height
        val cx = size.width / 2f
        val trackW = 4.dp.toPx()
        val thumbR = 8.dp.toPx()
        val usable = (h - thumbR * 2f).coerceAtLeast(1f)
        val ratio = (gain + 12f) / 24f
        val thumbY = (1f - ratio) * usable + thumbR
        val radius = CornerRadius(2.dp.toPx())

        drawRoundRect(
            color = trackColor,
            topLeft = Offset(cx - trackW / 2f, 0f),
            size = Size(trackW, h),
            cornerRadius = radius,
        )
        drawRoundRect(
            color = activeColor,
            topLeft = Offset(cx - trackW / 2f, thumbY),
            size = Size(trackW, (h - thumbY).coerceAtLeast(0f)),
            cornerRadius = radius,
        )
        drawCircle(color = thumbColor, radius = thumbR, center = Offset(cx, thumbY))
    }
}

/** 高级音效处理页：低音增强、声道平衡、响度均衡、环绕混响（规划中）。 */
@Composable
private fun AdvancedTab(
    snap: AudioDspSettings.Snapshot,
    showSave: Boolean,
    onUpdate: ((AudioDspSettings.Snapshot) -> AudioDspSettings.Snapshot) -> Unit,
    onSave: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("音效调节", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Ink)
            Spacer(Modifier.weight(1f))
            Text(
                "恢复默认",
                fontSize = 13.sp,
                color = Brand,
                modifier = Modifier.clickable {
                    onUpdate {
                        it.copy(
                            bassEnabled = false,
                            bassGain = 0f,
                            balanceEnabled = true,
                            balanceValue = 0f,
                            loudnessEnabled = false,
                            loudnessTarget = AudioDspSettings.LOUDNESS_STANDARD,
                        )
                    }
                },
            )
        }

        // 低音增强：开关 + 说明 + 增益滑杆 + 三档快捷
        DspCard {
            DspSwitchRow(
                title = "低音增强",
                desc = "200Hz 低架滤波，增强低频量感",
                checked = snap.bassEnabled,
            ) { enabled ->
                onUpdate {
                    it.copy(bassEnabled = enabled, bassGain = if (enabled && it.bassGain == 0f) 6f else it.bassGain)
                }
            }
            if (snap.bassEnabled) {
                Spacer(Modifier.height(10.dp))
                HorizontalSliderRow(
                    label = "低音增益",
                    valueText = "${if (snap.bassGain > 0) "+" else ""}${"%.1f".format(snap.bassGain)} dB",
                    value = snap.bassGain,
                    range = -12f..12f,
                    fromCenter = true,
                ) { v -> onUpdate { it.copy(bassGain = (round(v * 10f) / 10f).coerceIn(-12f, 12f)) } }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    listOf("轻度" to 3f, "中度" to 6f, "重度" to 9f).forEach { (name, gain) ->
                        val selected = abs(snap.bassGain - gain) < 0.05f
                        DspCapsuleButton(
                            modifier = Modifier.weight(1f),
                            selected = selected,
                            onClick = { onUpdate { it.copy(bassGain = gain) } },
                        ) {
                            Text(name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = capsuleText(selected))
                        }
                    }
                }
            }
        }

        // 声道平衡：开关 + 说明 + L/R 滑杆 + 居中校准
        DspCard {
            DspSwitchRow(
                title = "声道平衡",
                desc = "等功率声像，左右声道自由调节",
                checked = snap.balanceEnabled,
            ) { enabled -> onUpdate { it.copy(balanceEnabled = enabled, balanceValue = if (enabled) it.balanceValue else 0f) } }
            if (snap.balanceEnabled) {
                Spacer(Modifier.height(10.dp))
                HorizontalSliderRow(
                    label = null,
                    valueText = when {
                        abs(snap.balanceValue) < 0.001f -> "居中"
                        snap.balanceValue < 0f -> "左 ${"%.0f".format(-snap.balanceValue * 100)}%"
                        else -> "右 ${"%.0f".format(snap.balanceValue * 100)}%"
                    },
                    value = snap.balanceValue,
                    range = -1f..1f,
                    fromCenter = false,
                    leftLabel = "L",
                    rightLabel = "R",
                ) { v -> onUpdate { it.copy(balanceValue = (round(v * 20f) / 20f).coerceIn(-1f, 1f)) } }
                Spacer(Modifier.height(10.dp))
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    DspCapsuleButton(
                        modifier = Modifier.widthIn(min = 108.dp),
                        onClick = { onUpdate { it.copy(balanceValue = 0f) } },
                    ) {
                        Text("居中校准", fontSize = 13.sp, color = Ink)
                    }
                }
            }
        }

        // 响度均衡：开关 + 说明 + 三档 + 参数说明
        DspCard {
            DspSwitchRow(
                title = "响度均衡",
                desc = "软膝压缩 + 补偿增益，统一听感响度",
                checked = snap.loudnessEnabled,
            ) { enabled -> onUpdate { it.copy(loudnessEnabled = enabled) } }
            if (snap.loudnessEnabled) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    listOf(
                        "轻度" to AudioDspSettings.LOUDNESS_GENTLE,
                        "标准" to AudioDspSettings.LOUDNESS_STANDARD,
                        "强力" to AudioDspSettings.LOUDNESS_STRONG,
                    ).forEach { (label, key) ->
                        val selected = snap.loudnessTarget == key
                        DspCapsuleButton(
                            modifier = Modifier.weight(1f),
                            selected = selected,
                            onClick = { onUpdate { it.copy(loudnessTarget = key) } },
                        ) {
                            Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = capsuleText(selected))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                val paramText = when (snap.loudnessTarget) {
                    AudioDspSettings.LOUDNESS_GENTLE -> "-18dB · 2:1 · 补偿增益 ×1.15"
                    AudioDspSettings.LOUDNESS_STRONG -> "-26dB · 4:1 · 补偿增益 ×1.55"
                    else -> "-22dB · 3:1 · 补偿增益 ×1.35"
                }
                Text(paramText, fontSize = 12.sp, color = InkSubtle)
            }
        }

        // 规划中灰态
        DspCard(muted = true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "环绕混响",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = InkMuted,
                    modifier = Modifier.weight(1f),
                )
                DspSwitch(checked = false, enabled = false, onCheckedChange = {})
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "小房间 / 中厅堂 / 大教堂卷积混响（规划中）",
                fontSize = 12.sp,
                color = InkSubtle,
            )
        }
        Spacer(Modifier.height(8.dp))
    }
    if (showSave) {
        SaveBar(onSave = onSave)
    }
    }
}

@Composable
private fun capsuleText(selected: Boolean): Color =
    if (selected) AppTheme.palette.onAccent else Ink

@Composable
private fun DspCard(muted: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (muted) MaterialTheme.colorScheme.surfaceContainer
                else MaterialTheme.colorScheme.surface,
            )
            .padding(horizontal = 16.dp, vertical = 16.dp),
        content = content,
    )
}

@Composable
private fun DspSwitchRow(
    title: String,
    desc: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Spacer(Modifier.height(4.dp))
            Text(desc, fontSize = 12.sp, color = InkMuted)
        }
        Spacer(Modifier.width(10.dp))
        DspSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun DspSwitch(
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val track = if (checked) Brand else MaterialTheme.colorScheme.surfaceContainerHighest
    val thumb = if (enabled) Color.White else MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        modifier = Modifier
            .width(46.dp)
            .height(26.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(if (enabled) track else BorderMuted)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(thumb),
        )
    }
}

@Composable
private fun HorizontalSliderRow(
    label: String?,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    fromCenter: Boolean,
    leftLabel: String = "-12",
    rightLabel: String = "+12",
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (label != null || valueText.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (label != null) {
                    Text(label, fontSize = 13.sp, color = Ink, modifier = Modifier.weight(1f))
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (valueText.isNotBlank()) {
                    Text(valueText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Brand)
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(leftLabel, fontSize = 11.sp, color = InkMuted)
            Spacer(Modifier.width(8.dp))
            HorizontalTrack(
                value = value,
                range = range,
                fromCenter = fromCenter,
                onValueChange = onValueChange,
            )
            Spacer(Modifier.width(8.dp))
            Text(rightLabel, fontSize = 11.sp, color = InkMuted)
        }
    }
}

@Composable
private fun RowScope.HorizontalTrack(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    fromCenter: Boolean,
    onValueChange: (Float) -> Unit,
) {
    val callback = rememberUpdatedState(onValueChange)
    val ratio = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    val startRatio = if (fromCenter) 0.5f else 0f
    val left = minOf(startRatio, ratio)
    val width = abs(ratio - startRatio)
    val trackColor = BorderMuted
    val activeColor = Brand.copy(alpha = 0.35f)
    val thumbColor = Brand
    Canvas(
        modifier = Modifier
            .weight(1f)
            .height(22.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (change.pressed) {
                            val fraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            val v = range.start + fraction * (range.endInclusive - range.start)
                            callback.value(v)
                            change.consume()
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        val h = size.height
        val trackH = 6.dp.toPx()
        val y = (h - trackH) / 2f
        val thumbR = 11.dp.toPx()
        val thumbX = (ratio * (size.width - thumbR * 2f) + thumbR).coerceIn(thumbR, size.width - thumbR)
        val radius = CornerRadius(3.dp.toPx())
        drawRoundRect(color = trackColor, topLeft = Offset(0f, y), size = Size(size.width, trackH), cornerRadius = radius)
        if (width > 0.001f) {
            // 高亮从轨道左端（或中心）直达滑块，避免滑块半径造成的前段空白
            val fromX = if (fromCenter) left * size.width else 0f
            val toX = thumbX
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(fromX, y),
                size = Size((toX - fromX).coerceAtLeast(0f), trackH),
                cornerRadius = radius,
            )
        }
        drawCircle(color = thumbColor, radius = thumbR, center = Offset(thumbX, h / 2f))
    }
}

@Composable
private fun DspCapsuleButton(
    onClick: () -> Unit,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) Brand else MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        content = content,
    )
}

/** 底部保存栏：仅参数相对基线有变化时显示。 */
@Composable
private fun SaveBar(onSave: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(84.dp)
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 32.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Brand)
                .clickable(onClick = onSave),
            contentAlignment = Alignment.Center,
        ) {
            Text("保存", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.palette.onAccent)
        }
    }
}
