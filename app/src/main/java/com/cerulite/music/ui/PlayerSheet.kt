package com.cerulite.music.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.abs
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import coil.compose.AsyncImage
import com.cerulite.music.R
import com.cerulite.music.data.EmbeddedTagReader
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.LyricLine
import com.cerulite.music.data.LyricsParser
import com.cerulite.music.data.MusicRepository
import com.cerulite.music.data.PlaylistStore
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.data.QualityLabel
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongRegistry
import com.cerulite.music.data.SongSource
import com.cerulite.music.player.CrossSourceResolver
import com.cerulite.music.player.PlaybackResolver
import com.cerulite.music.player.PlayerRepository
import com.cerulite.music.ui.components.CoverImage
import com.cerulite.music.ui.components.PlayerQueuePanel
import com.cerulite.music.ui.components.SourceSwitchSheet
import com.cerulite.music.ui.components.rememberAudioQualities
import com.cerulite.music.ui.components.SongActionsDialog
import com.cerulite.music.ui.theme.AppTheme
import com.cerulite.music.ui.theme.Brand
import com.cerulite.music.ui.theme.BrandLight
import com.cerulite.music.util.AppLogger
import com.cerulite.music.util.PlatformNames
import com.cerulite.music.util.TimeUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerSheet(
    onClose: () -> Unit,
    initiallyShowQueue: Boolean = false,
    onOpenSongInfo: (Song) -> Unit = {},
) {
    val context = LocalContext.current
    val store = remember { PlaylistStore(context) }
    val snapshot by PlayerRepository.state.observeAsState(PlayerRepository.Snapshot())
    val positionMs by PlayerRepository.progressMs.observeAsState(0L)
    val song = snapshot.mediaId?.toLongOrNull()?.let { SongRegistry.find(it) }
    val colors = MaterialTheme.colorScheme
    val lyricMode by PlayerSettings.lyricMode.observeAsState(PlayerSettings.getLyricMode(context))
    val wordMode = lyricMode == PlayerSettings.LYRIC_MODE_WORD
    val lyricSize by PlayerSettings.playerLyricSize.observeAsState(PlayerSettings.playerLyricSize(context))
    val translationSize by PlayerSettings.playerTranslationSize.observeAsState(PlayerSettings.playerTranslationSize(context))
    val lyricDelay by PlayerSettings.playerLyricDelay.observeAsState(PlayerSettings.playerLyricDelay(context))
    val customCoverEnabled by PlayerSettings.customCoverEnabled.observeAsState(PlayerSettings.isCustomCoverEnabled(context))
    val customCoverUri by PlayerSettings.customCoverUri.observeAsState(PlayerSettings.customCoverUri(context))
    val providerLabels = remember {
        val map = linkedMapOf<String, String>()
        JsPluginRepository.all(context).forEach { plugin ->
            plugin.sources.forEachIndexed { index, source ->
                val declared = plugin.sourceLabels.getOrNull(index)
                val label = if (declared.isNullOrBlank()) source else declared
                map.putIfAbsent(source, label)
            }
        }
        map
    }
    val sourceLabel = when {
        song == null -> ""
        song.sourceType == SongSource.LOCAL -> "本地"
        else -> PlatformNames.map(providerLabels[song.providerId], song.providerId)
    }
    val pluginQualityCapsuleLabel = remember(song) {
        song?.takeIf { it.sourceType == SongSource.PLUGIN }?.let {
            // 优先显示插件从实际播放地址反推的真实档位（无损请求降级为标准时显示标准）；
            // 旧插件/未解析时回退到配置音质，保持原行为。
            val value = it.actualQuality.ifBlank { PlaybackResolver.configuredQuality(context, it).orEmpty() }
            value.takeIf { v -> v.isNotBlank() }?.let(QualityLabel::of)
        }.takeUnless { it.isNullOrBlank() }
    }
    val playerQualitySongs = remember(song?.id) { listOfNotNull(song) }
    val localQualityInfo = rememberAudioQualities(playerQualitySongs)
    val localQualityCapsuleLabel = song?.takeIf { it.sourceType == SongSource.LOCAL }
        ?.let { localQualityInfo[it.id]?.qualityLabel?.let(::playerQualityLabel) }
        ?.takeUnless { it.isNullOrBlank() }
    val qualityCapsuleLabel = if (song?.sourceType == SongSource.LOCAL) {
        localQualityCapsuleLabel
    } else {
        pluginQualityCapsuleLabel
    }

    var isFavorite by remember(song?.id) {
        mutableStateOf(song?.let { store.contains(PlaylistStore.FAVORITES_ID, it.id) } ?: false)
    }
    // 手动换源（播放界面顶栏入口）
    var showSourceSwitch by remember { mutableStateOf(false) }
    var sourceCandidates by remember { mutableStateOf<List<CrossSourceResolver.Candidate>>(emptyList()) }
    var sourceSwitchLoading by remember { mutableStateOf(false) }
    var menuSong by remember { mutableStateOf<Song?>(null) }
    var showQueue by remember { mutableStateOf(initiallyShowQueue) }
    var embeddedCover by remember { mutableStateOf<ByteArray?>(null) }
    var embeddedLyrics by remember { mutableStateOf<String?>(null) }

    var sideCarLyrics by remember { mutableStateOf<String?>(null) }
    var pluginLyrics by remember { mutableStateOf<com.cerulite.music.data.PluginLyrics?>(null) }
    LaunchedEffect(song?.id) {
        AppLogger.verbose(context, "PlayerSheet", "LaunchedEffect 触发 songId=${song?.id} source=${song?.sourceType}")
        embeddedCover = null
        embeddedLyrics = null
        sideCarLyrics = null
        pluginLyrics = null
        val current = song
        if (current != null && current.sourceType == SongSource.PLUGIN) {
            val cached = JsPluginRepository.cachedLyrics(current)
            if (cached != null) {
                pluginLyrics = cached
                AppLogger.verbose(context, "PlayerSheet", "使用预加载歌词《${current.title}》 lines=${cached.lines.size}")
                return@LaunchedEffect
            }
        }
        if (current != null && current.sourceType == SongSource.LOCAL) {
            val tags = withContext(Dispatchers.IO) { EmbeddedTagReader.read(context, current) }
            embeddedCover = tags.cover
            MusicRepository.rememberCover(current, tags.cover)
            embeddedLyrics = tags.lyrics
            sideCarLyrics = if (tags.lyrics.isNullOrBlank()) {
                withContext(Dispatchers.IO) { MusicRepository.sideCarLyrics(context, current) }
            } else {
                null
            }

            val coverResult = if (tags.cover != null) {
                "成功(${tags.cover.size} 字节，内嵌封面)"
            } else {
                "无内嵌封面，使用专辑封面回退"
            }
            val sideCar = sideCarLyrics
            val lyricResult = when {
                !tags.lyrics.isNullOrBlank() -> "成功(${tags.lyrics.length} 字符，内嵌歌词)"
                !sideCar.isNullOrBlank() -> "成功(${sideCar.length} 字符，同名 lrc)"
                else -> "失败：无内嵌歌词且无同名 lrc 文件"
            }
            AppLogger.verbose(context, "PlayerSheet", "读取《${current.title}》内嵌封面$coverResult；内嵌歌词$lyricResult")
        } else if (current != null && current.sourceType == SongSource.PLUGIN) {
            val songId = current.id
            var result: com.cerulite.music.data.PluginLyrics? = null
            for (attempt in 1..2) {
                if (song?.id != songId) break
                result = withContext(Dispatchers.IO) {
                    try {
                        JsPluginRepository.prefetchLyrics(context, current)
                    } catch (e: Exception) {
                        val className = e.javaClass.name
                        val compositionCancelled = className.contains("ForgottenCoroutineScopeException") ||
                            className.contains("LeftCompositionCancellationException")
                        if (!compositionCancelled) {
                            AppLogger.error(context, "PlayerSheet", "插件歌词加载失败 attempt=$attempt", e)
                        }
                        null
                    }
                }
                if (result != null && result.lines.isNotEmpty()) break
                if (song?.id != songId) break
                AppLogger.verbose(
                    context,
                    "PlayerSheet",
                    "插件歌词《${current.title}》 attempt=$attempt result=${result?.lines?.size ?: 0}，重试中...",
                )
                if (attempt < 2) delay(500)
            }
            if (song?.id == songId) {
                pluginLyrics = result
            }
            val timedCount = result?.lines?.count { it.timeMs >= 0 } ?: 0
            val firstLine = result?.lines?.firstOrNull()
            AppLogger.verbose(
                context,
                "PlayerSheet",
                "插件歌词《${current.title}》 result=${result?.lines?.size ?: 0} timed=$timedCount firstTime=${firstLine?.timeMs} first=${firstLine?.text}",
            )
        }
    }

    val lyrics = remember(song?.id, embeddedLyrics, sideCarLyrics, pluginLyrics) {
        val plugin = pluginLyrics
        val raw = when {
            plugin != null && plugin.lines.isNotEmpty() -> {
                val timed = plugin.lines.filter { it.timeMs >= 0 }
                if (timed.isNotEmpty()) {
                    timed.map { LyricLine(it.timeMs, it.text, it.words, it.translation) }
                } else {
                    plugin.lines.mapIndexed { index, line -> LyricLine(index.toLong() * 1000L, line.text, line.words, line.translation) }
                }
            }
            !embeddedLyrics.isNullOrBlank() -> LyricsParser.parse(embeddedLyrics)
            else -> LyricsParser.parse(sideCarLyrics)
        }
        // 仅保留歌词源真实提供的字级时间戳；无逐字数据时不生成近似时间，按整行显示。
        raw
    }
    // seek 状态需先定义：拖动进度条时用 seekValue 预览位置，让歌词高亮与滚动实时跟随手指，
    // 而不是等 seekTo 回调更新 positionMs（拖动期间 positionMs 是旧的，会导致高亮卡住）。
    var seeking by remember { mutableStateOf(false) }
    var seekValue by remember { mutableFloatStateOf(0f) }
    // seekTo 是异步的：松手瞬间 positionMs 仍是旧值。若直接切回 positionMs，
    // displayPositionMs 会先回跳到旧位置 -> 高亮行与列表一起滚回旧行（表现为"高亮行往下跑"）。
    // 用 pendingSeekMs 顶住目标位置，等 positionMs 追上后再平滑交还。
    var pendingSeekMs by remember { mutableStateOf(-1L) }
    val displayPositionMs = when {
        seeking -> (seekValue * snapshot.durationMs).toLong().coerceIn(0L, snapshot.durationMs)
        pendingSeekMs >= 0L -> pendingSeekMs
        else -> positionMs
    }
    LaunchedEffect(positionMs, pendingSeekMs) {
        if (pendingSeekMs >= 0L && kotlin.math.abs(positionMs - pendingSeekMs) < 500L) {
            pendingSeekMs = -1L
        }
    }
    val lyricPositionMs = (displayPositionMs + (lyricDelay * 1000f).toLong()).coerceAtLeast(0L)
    val lyricIndex = LyricsParser.indexAt(lyrics, lyricPositionMs)
    val queueSongs = remember(snapshot.queueSongs, snapshot.mediaId) {
        val result = if (snapshot.queueSongs.isNotEmpty()) {
            snapshot.queueSongs
        } else {
            listOfNotNull(snapshot.mediaId?.toLongOrNull()?.let { SongRegistry.find(it) })
        }
        com.cerulite.music.util.AppLogger.verbose(
            context,
            "PlayerSheet",
            "queueSongs snapQueue=${snapshot.queueSongs.size} snapIds=${snapshot.queueIds.size} result=${result.size} first=${result.firstOrNull()?.title}",
        )
        result
    }
    val progress = if (snapshot.durationMs > 0L) {
        (positionMs.toFloat() / snapshot.durationMs).coerceIn(0f, 1f)
    } else 0f

    val lyricListState = rememberLazyListState()
    // 动态测量歌词视口高度：scrollToItem 会把目标行顶部对齐到"视口顶 + contentPadding.top"，
    // 所以 padding.top 必须等于视口高度的一半，高亮行才会落在正中。硬编码 200.dp 在封面占
    // 400.dp 后歌词视口只剩约 250.dp 时会把高亮行顶到视口下方（表现为"高亮行在下一行"）。
    var lyricViewportPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val lyricCenterPadding: androidx.compose.ui.unit.Dp = if (lyricViewportPx > 0) {
        with(density) { (lyricViewportPx / 2f).toDp() }
    } else {
        200.dp
    }

    // 歌曲切换时：等歌词真正就绪后定位到"当前进度对应的行"，而不是盲目滚到 0。
    // 关键：歌词是异步加载的（pluginLyrics 由 LaunchedEffect 后置写入）。
    // 切走再回来时 remember 状态被清空，若此时 scrollToItem(0) 先于歌词就绪执行，
    // 列表会停在顶部 200.dp 的 contentPadding 空白区 -> 看起来"歌词空白"。
    // 用 lyrics 作为 key，确保歌词就绪后重新定位到当前播放行。
    LaunchedEffect(song?.id, lyrics) {
        if (lyrics.isEmpty()) return@LaunchedEffect
        val target = LyricsParser.indexAt(lyrics, lyricPositionMs)
        if (target >= 0) {
            lyricListState.scrollToItem(target)
        }
    }

    LaunchedEffect(lyricIndex, seeking) {
        if (lyricIndex < 0) return@LaunchedEffect
        // 诊断日志：记录真机上高亮行、视口、padding、目标行实际位置，用于精确校正居中。
        val dbgInfo = lyricListState.layoutInfo
        val dbgItem = dbgInfo.visibleItemsInfo.firstOrNull { it.index == lyricIndex }
        com.cerulite.music.util.AppLogger.verbose(
            context,
            "LyricScrollDiag",
            "idx=$lyricIndex seeking=$seeking vpPx=$lyricViewportPx pad=$lyricCenterPadding " +
                "vpStart=${dbgInfo.viewportStartOffset} vpEnd=${dbgInfo.viewportEndOffset} " +
                "itemOffset=${dbgItem?.offset} itemSize=${dbgItem?.size}",
        )
        // 每次高亮行变化都无条件把它滚到视口中央：contentPadding.top 已设为视口高度的一半，
        // scrollToItem(index) 会把该行顶部对齐到 padding.top，即正好落在视口中央。
        if (seeking) {
            lyricListState.scrollToItem(lyricIndex)
        } else {
            lyricListState.animateScrollToItem(lyricIndex)
        }
    }

    val palette = AppTheme.palette
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .background(
                if (palette.style == com.cerulite.music.data.AppStyle.ORIGINAL) {
                    Brush.verticalGradient(listOf(colors.background, colors.background))
                } else {
                    Brush.verticalGradient(palette.rootGradient)
                },
            ),
    ) {
        AsyncImage(
            model = if (customCoverEnabled) {
                customCoverUri?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() }
                    ?: embeddedCover ?: song?.coverUrl ?: R.drawable.default_cover
            } else {
                embeddedCover ?: song?.coverUrl ?: R.drawable.default_cover
            },
            contentDescription = null,
            placeholder = painterResource(R.drawable.default_cover),
            error = painterResource(R.drawable.default_cover),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(400.dp)
                .align(Alignment.TopCenter),
        )

        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            colors.background.copy(alpha = 0.18f),
                            colors.background.copy(alpha = 0.65f),
                            colors.background,
                        ),
                        startY = 0f,
                        endY = 1200f,
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .blur(if (showQueue) 12.dp else 0.dp),
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .padding(16.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colors.surface.copy(alpha = 0.75f)),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    tint = colors.onSurface,
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            Row(
                modifier = Modifier.padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = song?.title ?: stringResource(R.string.app_name),
                    color = colors.onSurface,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = {
                    song?.let {
                        if (isFavorite) {
                            store.remove(PlaylistStore.FAVORITES_ID, it.id)
                        } else {
                            store.add(PlaylistStore.FAVORITES_ID, it.id)
                        }
                        isFavorite = !isFavorite
                    }
                }) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = stringResource(R.string.favorite),
                        tint = if (isFavorite) Color(0xFFE53935) else colors.onSurface,
                    )
                }
                // 手动换源：放在「喜欢」与「更多」之间，仅在线歌曲显示。
                if (song != null && song.sourceType != SongSource.LOCAL) {
                    IconButton(onClick = {
                        val current = song
                        sourceCandidates = emptyList()
                        sourceSwitchLoading = true
                        showSourceSwitch = true
                        PlayerRepository.requestSourceCandidates(current) { list, complete ->
                            sourceCandidates = list
                            // 阶段一若有候选就先解除 loading；否则等阶段二完成。
                            sourceSwitchLoading = if (complete) false else list.isEmpty()
                        }
                    }) {
                        Icon(
                            Icons.Filled.SwapHoriz,
                            contentDescription = "换源",
                            tint = colors.onSurface,
                        )
                    }
                }
                IconButton(onClick = { menuSong = song }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = null, tint = colors.onSurface)
                }
            }

            Row(
                modifier = Modifier.padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = song?.artist.orEmpty(),
                    color = colors.onSurfaceVariant,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.width(8.dp))
                Surface(
                    color = Color.White.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                ) {
                    Text(
                        text = sourceLabel,
                        color = Color.White,
                        fontSize = 13.sp,
                        lineHeight = 13.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 0.dp),
                    )
                }
                if (!qualityCapsuleLabel.isNullOrBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        color = Color.White.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                    ) {
                        Text(
                            text = qualityCapsuleLabel,
                            color = Color.White,
                            fontSize = 13.sp,
                            lineHeight = 13.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 0.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1.4f),
            ) {
                if (lyrics.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize())
                } else {
                    key(lyricMode) {
                        LazyColumn(
                            state = lyricListState,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = 12.dp)
                                .onSizeChanged { lyricViewportPx = it.height },
                            contentPadding = PaddingValues(vertical = lyricCenterPadding),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            itemsIndexed(lyrics) { index, line ->
                                val current = index == lyricIndex
                                val useWordMode = wordMode && line.words.isNotEmpty()
                                val text = if (current && useWordMode) {
                                    buildWordHighlightedText(line.words, lyricPositionMs, colors.onSurfaceVariant, Brand)
                                } else {
                                    AnnotatedString(line.text)
                                }
                                val baseSize = lyricSize.sp
                                Text(
                                    text = text,
                                    fontSize = if (current) baseSize else (lyricSize - 2f).coerceAtLeast(10f).sp,
                                    fontWeight = if (current && !useWordMode) FontWeight.Bold else FontWeight.Normal,
                                    color = if (current && !useWordMode) Brand else colors.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                )
                                if (line.translation.isNotBlank()) {
                                    Text(
                                        text = line.translation,
                                        fontSize = translationSize.sp,
                                        fontWeight = FontWeight.Normal,
                                        color = if (current) Brand.copy(alpha = 0.8f) else colors.onSurfaceVariant.copy(alpha = 0.75f),
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Slider(
                value = if (seeking) seekValue else progress,
                onValueChange = { seeking = true; seekValue = it },
                onValueChangeFinished = {
                    val target = (seekValue * snapshot.durationMs).toLong()
                    pendingSeekMs = target
                    PlayerRepository.seekTo(target)
                    seeking = false
                },
                valueRange = 0f..1f,
                colors = SliderDefaults.colors(
                    thumbColor = Brand,
                    activeTrackColor = Brand,
                    inactiveTrackColor = colors.surfaceVariant,
                ),
                thumb = {},
                track = { state ->
                    val range = state.valueRange.endInclusive - state.valueRange.start
                    val fraction = if (range <= 0f) {
                        0f
                    } else {
                        ((state.value - state.valueRange.start) / range).coerceIn(0f, 1f)
                    }
                    val transition = rememberInfiniteTransition(label = "progressTrack")
                    val gradientShift by transition.animateFloat(
                        initialValue = 0f,
                        targetValue = 2f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(1800, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart,
                        ),
                        label = "gradientShift",
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceVariant),
                    ) {
                        val shimmerColors = listOf(BrandLight, Brand, BrandLight)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .height(4.dp)
                                .clip(CircleShape)
                                .drawBehind {
                                    val width = size.width
                                    drawRect(
                                        brush = Brush.horizontalGradient(
                                            colors = shimmerColors,
                                            startX = width * (gradientShift - 1f),
                                            endX = width * gradientShift,
                                        ),
                                    )
                                },
                        )
                    }
                },
                modifier = Modifier.padding(horizontal = 24.dp).fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(TimeUtils.format(displayPositionMs), fontSize = 11.sp, color = colors.onSurfaceVariant)
                Text(TimeUtils.format(snapshot.durationMs), fontSize = 11.sp, color = colors.onSurfaceVariant)
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = {
                    val mode = PlayerRepository.cycleRepeat()
                    val label = when (mode) {
                        PlayerRepository.PlayMode.LIST_LOOP -> "列表循环"
                        PlayerRepository.PlayMode.SINGLE_LOOP -> "单曲循环"
                        PlayerRepository.PlayMode.SHUFFLE -> "随机播放"
                    }
                    android.widget.Toast.makeText(context, label, android.widget.Toast.LENGTH_SHORT).show()
                }) {
                    val playMode = when {
                        snapshot.shuffle -> PlayerRepository.PlayMode.SHUFFLE
                        snapshot.repeatMode == Player.REPEAT_MODE_ONE -> PlayerRepository.PlayMode.SINGLE_LOOP
                        else -> PlayerRepository.PlayMode.LIST_LOOP
                    }
                    val repeatIcon = when (playMode) {
                        PlayerRepository.PlayMode.SINGLE_LOOP -> Icons.Filled.RepeatOne
                        PlayerRepository.PlayMode.SHUFFLE -> Icons.Filled.Shuffle
                        else -> Icons.Filled.Repeat
                    }
                    Icon(
                        repeatIcon,
                        contentDescription = null,
                        tint = Brand,
                        modifier = Modifier.size(26.dp),
                    )
                }
                IconButton(onClick = { PlayerRepository.previous() }) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = null, tint = colors.onSurface, modifier = Modifier.size(34.dp))
                }
                IconButton(
                    onClick = { PlayerRepository.togglePlay() },
                    modifier = Modifier.size(64.dp),
                ) {
                    // 对齐电脑端：从点播到真正出声期间一直转圈（含慢解析 READY 后补播的空窗），
                    // 而不是只在 BUFFERING 时转、READY 却没出声时又变回三角形。
                    val showLoading = snapshot.wantToPlay && !snapshot.isPlaying &&
                        snapshot.playbackState != Player.STATE_ENDED
                    if (showLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            color = Brand,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            if (snapshot.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = Brand,
                            modifier = Modifier.size(52.dp),
                        )
                    }
                }
                IconButton(onClick = { PlayerRepository.next() }) {
                    Icon(Icons.Filled.SkipNext, contentDescription = null, tint = colors.onSurface, modifier = Modifier.size(34.dp))
                }
                IconButton(onClick = { showQueue = !showQueue }) {
                    Icon(
                        Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = stringResource(R.string.queue),
                        tint = if (showQueue) Brand else colors.onSurfaceVariant,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        if (showQueue) {
            val queuePanelModifier = remember {
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(0.62f)
            }
            val onJump = remember { { index: Int -> PlayerRepository.jumpTo(index) } }
            val onRemove = remember { { index: Int -> PlayerRepository.removeFromQueue(index) } }
            val onClear = remember {
                {
                    PlayerRepository.clearQueue()
                    showQueue = false
                }
            }
            val onClose = remember { { showQueue = false } }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.10f))
                    .clickable { showQueue = false },
            )
            PlayerQueuePanel(
                songs = queueSongs,
                currentIndex = snapshot.currentIndex,
                modifier = queuePanelModifier,
                onJump = onJump,
                onRemove = onRemove,
                onClear = onClear,
                onClose = onClose,
            )
        }
    }

    SongActionsDialog(
        song = menuSong,
        onDismiss = { menuSong = null },
    )

    if (showSourceSwitch) {
        song?.let { current ->
            SourceSwitchSheet(
                song = current,
                candidates = sourceCandidates,
                loading = sourceSwitchLoading,
                onDismiss = { showSourceSwitch = false },
                onPick = { candidate ->
                    showSourceSwitch = false
                    PlayerRepository.switchToSource(current, candidate)
                },
            )
        }
    }
}

private fun buildWordHighlightedText(
    words: List<com.cerulite.music.data.LyricWord>,
    positionMs: Long,
    pendingColor: androidx.compose.ui.graphics.Color,
    highlightColor: androidx.compose.ui.graphics.Color,
): AnnotatedString = buildAnnotatedString {
    words.forEach { word ->
        val sung = positionMs >= word.startTimeMs
        withStyle(
            SpanStyle(
                color = if (sung) highlightColor else pendingColor,
                fontWeight = if (sung) FontWeight.Bold else FontWeight.Normal,
            ),
        ) {
            append(word.text)
        }
    }
}

private fun playerQualityLabel(label: String): String? = when (label) {
    "Hi-Res" -> "Hi-Res"
    "24bit 无损" -> "24bit"
    "高采样无损" -> "高采样无损"
    "无损" -> "无损"
    "DSD", "DSD64", "DSD128" -> label
    "320kbps+", "高音质", "较高" -> "HQ"
    "标准" -> "标准"
    "低音质" -> "低音质"
    else -> null
}
