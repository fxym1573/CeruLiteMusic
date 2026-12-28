package com.cerulite.music.player

import com.cerulite.music.util.AppToast

import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.MutableLiveData
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.cerulite.music.data.AudioDecoderSupport
import com.cerulite.music.data.JsPluginRepository
import com.cerulite.music.data.PlaybackHistoryStore
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.data.QueueStore
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongRegistry
import com.cerulite.music.data.SongSource
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

object PlayerRepository {
    data class Snapshot(
        val isPlaying: Boolean = false,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val mediaId: String? = null,
        val currentIndex: Int = -1,
        val itemCount: Int = 0,
        val queueIds: List<String> = emptyList(),
        val queueSongs: List<Song> = emptyList(),
        val shuffle: Boolean = false,
        val repeatMode: Int = Player.REPEAT_MODE_OFF,
        val playbackState: Int = Player.STATE_IDLE,
        val wantToPlay: Boolean = false,
    )

    private const val TAG = "PlayerRepository"
    private const val POSITION_BUCKET_MS = 5_000L

    val connected = MutableLiveData(false)
    val state = MutableLiveData(Snapshot())
    val progressMs = MutableLiveData(0L)

    /** 播放服务尚未连接时暂存的播放请求；连接成功后自动执行，避免安装后首次点击被静默丢弃。 */
    private sealed interface PendingPlayAction {
        data class PlayAll(val songs: List<Song>, val startIndex: Int) : PendingPlayAction
        data class PlayOne(val song: Song) : PendingPlayAction
    }

    private var controller: MediaController? = null
    private var appContext: Context? = null
    private var connecting = false
    private var pendingPlayAction: PendingPlayAction? = null
    private var connectRetryCount = 0
    private val connectRetryRunnable = Runnable {
        val ctx = appContext
        if (ctx != null && controller == null) connect(ctx)
    }
    private var lastDerivedQueueIds: List<String> = emptyList()
    private var lastDerivedQueueSongs: List<Song> = emptyList()
    private var suppressPersist = false
    private var suppressPublish = false
    private var persistJob: Job? = null
    private var lastPersistedSignature: String? = null
    private var lastPersistedPositionBucket = -1L
    private val transcodeFallbackAttempted = mutableSetOf<Long>()
    private val fallbackLock = Any()
    // 换源去重：原歌 id -> 已尝试过的候选 key。避免候选失败后再次换源形成循环。
    private val crossSourceAttempted = mutableMapOf<Long, MutableSet<String>>()
    private var lastPlaybackErrorToastAt = 0L
    private var fadeJob: Job? = null
    private var userVolume = 1f
    private var scope = newScope()
    // 用户是否期望播放。慢解析期间 Media3 可能把 playWhenReady 重置为 false，
    // 导致 READY 后停在暂停态（转圈结束却显示播放键）。用这个标志在 READY 时兜底补播。
    private var wantToPlay = false
    // 上一次 ticker 观察到的播放位置，用于识别循环回绕（position 大幅回退）。
    private var lastProgressPosition = -1L
    // 下一曲预加载去重：记录已为哪一条当前媒体项发起过预加载。
    private var preloadedForMediaId: String? = null

    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            val mediaController = controller ?: return
            publishProgress(mediaController)
            maybePreloadNext(mediaController)
            handler.postDelayed(this, if (mediaController.isPlaying) 250L else 1000L)
        }
    }

    /**
     * READY 后如果仍处于"期望播放但未真正出声"状态，补一次 play()。
     * 用 post 延迟一帧，避开 Media3 在 transition 期间对 playWhenReady 的覆盖。
     */
    private val resumePlaybackRunnable = Runnable {
        val c = controller
        if (c != null && wantToPlay && !c.isPlaying &&
            c.playbackState == Player.STATE_READY
        ) {
            AppLogger.debug(
                appContext ?: return@Runnable,
                "PlaybackDiag",
                "READY 后补播 playWhenReady=${c.playWhenReady} isPlaying=${c.isPlaying}",
            )
            fadeIn()
            c.play()
        }
    }
    /** 单首在线流 seek 回开头仍停在 ENDED 时的重建重试次数。 */
    private var endedRecoveryAttempts = 0

    /**
     * 本 App 的播放模式只有列表循环 / 单曲循环 / 随机，没有「播完即停」。
     * Media3 默认 repeatMode=OFF，若队列由旧存档或 setMediaItems 恢复出 OFF，
     * 会出现 UI 显示列表循环但播完暂停。统一把 OFF 纠正为列表循环。
     */
    private fun ensureLoopMode(mediaController: MediaController) {
        if (mediaController.repeatMode == Player.REPEAT_MODE_OFF) {
            mediaController.repeatMode = Player.REPEAT_MODE_ALL
        }
    }

    /**
     * 列表循环 / 单曲循环回绕兜底：Media3 在慢解析、状态切换等场景下，
     * 播到 STATE_ENDED 后偶尔不会自动前进（列表循环不回第一首、单首在线单曲播完变暂停）。
     * 延迟 800ms 后若仍停在 ENDED 且用户仍期望播放，则主动 seek 回开头并重播；
     * 若单曲在线流 seek 后仍停在 ENDED，则重建当前 media item 强制重新解析拉取。
     */
    private val endedRecoveryRunnable = Runnable {
        val c = controller
        if (c == null || !wantToPlay) return@Runnable
        if (c.playbackState != Player.STATE_ENDED) return@Runnable
        if (c.mediaItemCount == 0) return@Runnable
        ensureLoopMode(c)
        val ctx = appContext ?: return@Runnable
        val attempt = endedRecoveryAttempts
        endedRecoveryAttempts = (attempt + 1).coerceAtMost(2)
        AppLogger.debug(
            ctx, "PlaybackDiag",
            "ENDED 未自动循环，主动回绕 repeat=${c.repeatMode} attempt=$attempt " +
                "item=${c.currentMediaItemIndex}/${c.mediaItemCount}",
        )
        if (attempt == 0) {
            when (c.repeatMode) {
                Player.REPEAT_MODE_ONE -> c.seekToDefaultPosition(c.currentMediaItemIndex)
                else -> c.seekToDefaultPosition(0)
            }
            c.play()
        } else if (c.mediaItemCount == 1) {
            // 单首在线流播完后 MediaPeriod 可能已结束，单纯 seek 无法重新起播，
            // 重新 setMediaItem 会重建 MediaSource 并重新走 ResolvingDataSource 解析。
            val item = c.currentMediaItem ?: return@Runnable
            c.setMediaItem(item, 0L)
            c.prepare()
            c.play()
        } else {
            c.seekToDefaultPosition(0)
            c.play()
        }
        fadeIn()
        // 回绕后 position 归零，同步重置观察值，避免被误判为下一次回绕。
        lastProgressPosition = 0L
        handler.removeCallbacks(resumePlaybackRunnable)
        handler.postDelayed(resumePlaybackRunnable, 400L)
    }

    /**
     * 循环回绕后音量兜底：尾部淡出会把音量降到 0，依赖 transition/discontinuity
     * 回调恢复。但单曲循环时这些回调的 reason 不稳定，漏一次音量就永久卡 0
     * （进度在走但没声音，暂停再播放才恢复）。ticker 里检测到 position 大幅回退
     * 时，无条件恢复音量到 userVolume。
     */
    private fun restoreVolumeAfterLoop(mediaController: MediaController, position: Long) {
        val previous = lastProgressPosition
        lastProgressPosition = position
        // position 相比上次明显回退（回绕/切歌），且用户仍期望播放 → 恢复音量。
        if (previous >= 2_000L && position + 1_500L < previous && wantToPlay) {
            val current = runCatching { mediaController.volume }.getOrDefault(userVolume)
            if (current < userVolume - 0.01f) {
                AppLogger.debug(
                    appContext ?: return,
                    "PlaybackDiag",
                    "循环回绕恢复音量 prev=$previous pos=$position volume=${"%.2f".format(current)}",
                )
                cancelFade()
                setPlayerVolume(userVolume)
            }
        }
    }

    private fun ensureTraceFor(song: Song) {
        val provider = song.providerId.ifBlank { "local" }
        fun traceProvider(trace: com.cerulite.music.player.PlaybackTrace): String =
            trace.targetSource.takeIf { it.isNotBlank() } ?: trace.source

        val all = PlaybackTraceStore.snapshot()
        val latest = all.firstOrNull()
        // 优先复用「同歌名 + 同来源」的最新 trace：playOne / PlaybackService / PlaybackResolver
        // 已经往这条 trace 写了完整解析步骤，绝不能再 begin 一条只有 1 个步骤的空壳把它顶掉。
        val matched = all.firstOrNull { it.songName == song.title && traceProvider(it) == provider }
        if (matched != null) {
            // 换源后歌名相同但平台不同时，在真实 trace 上补一条换源记录。
            val latestProvider = latest?.let(::traceProvider).orEmpty()
            if (latest != null && latest.songName == song.title && latestProvider != provider) {
                PlaybackTraceStore.step(
                    matched, "已换源", "success",
                    "由 ${com.cerulite.music.util.PlatformNames.displayName(latestProvider)} 切换至 ${com.cerulite.music.util.PlatformNames.displayName(provider)}",
                    source = song.providerId,
                    pluginId = song.pluginId,
                    elapsedMs = matched.elapsedMs,
                )
            }
            if (matched.status != PlaybackTraceStore.Status.PLAYING.name.lowercase()) {
                PlaybackTraceStore.status(matched, PlaybackTraceStore.Status.PLAYING, matched.elapsedMs)
            }
            return
        }
        val trace = PlaybackTraceStore.begin(song.title, provider)
        PlaybackTraceStore.target(trace, song.providerId, song.pluginId, song.quality)
        PlaybackTraceStore.step(
            trace, "开始播放", "success",
            if (song.sourceType == SongSource.LOCAL) "本地音乐" else "在线音源",
        )
        PlaybackTraceStore.status(trace, PlaybackTraceStore.Status.PLAYING, 0L)
    }

    /**
     * 换源开始时新建一条干净的来源链路：首步记「已换源」，随后把换源后平台的
     * 真实解析步骤（开始解析 / 插件已就绪 / 音质候选 / 音频就绪…）写进同一条 trace，
     * 不混入原平台失败的旧步骤。
     */
    private fun beginSwitchTrace(origin: Song, candidate: Song): com.cerulite.music.player.PlaybackTrace {
        val from = origin.providerId.ifBlank { "local" }
        val to = candidate.providerId.ifBlank { "local" }
        val names = com.cerulite.music.util.PlatformNames
        val trace = PlaybackTraceStore.begin(candidate.title, from)
        PlaybackTraceStore.target(trace, candidate.providerId, candidate.pluginId, "")
        PlaybackTraceStore.step(
            trace, "已换源", "success",
            "由 ${names.displayName(from)} 切换至 ${names.displayName(to)}",
            source = candidate.providerId,
            pluginId = candidate.pluginId,
            elapsedMs = 0L,
        )
        return trace
    }

    /** 换源解析/替换结束后补齐目标音质与最终状态。 */
    private fun finishSwitchTrace(
        trace: com.cerulite.music.player.PlaybackTrace,
        resolved: Song,
        ok: Boolean,
    ) {
        PlaybackTraceStore.target(trace, resolved.providerId, resolved.pluginId, resolved.quality)
        PlaybackTraceStore.status(
            trace,
            if (ok) PlaybackTraceStore.Status.PLAYING else PlaybackTraceStore.Status.FAILED,
            trace.elapsedMs,
        )
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val c = controller
            if (c != null) {
                val stateName = when (playbackState) {
                    Player.STATE_IDLE -> "IDLE"
                    Player.STATE_BUFFERING -> "BUFFERING"
                    Player.STATE_READY -> "READY"
                    Player.STATE_ENDED -> "ENDED"
                    else -> "?"
                }
                val ctx = appContext ?: return
                AppLogger.debug(
                    ctx,
                    "PlaybackDiag",
                    "state=$stateName pos=${c.currentPosition} dur=${c.duration} " +
                        "item=${c.currentMediaItemIndex}/${c.mediaItemCount} " +
                        "pw=${c.playWhenReady} playing=${c.isPlaying} " +
                        "title=${c.currentMediaItem?.mediaMetadata?.title}",
                )
            }
            // 慢解析后 READY 但 playWhenReady 被重置为 false 时，补一次播放。
            if (playbackState == Player.STATE_READY) {
                endedRecoveryAttempts = 0
                handler.removeCallbacks(resumePlaybackRunnable)
                handler.post(resumePlaybackRunnable)
                // 已真正前进到下一首，取消 ENDED 兜底。
                handler.removeCallbacks(endedRecoveryRunnable)
            }
            // 播完停在 ENDED 却没自动循环时，延迟兜底回绕。
            if (playbackState == Player.STATE_ENDED) {
                handler.removeCallbacks(endedRecoveryRunnable)
                handler.postDelayed(endedRecoveryRunnable, 800L)
            }
            publish()
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            publish()
            if (!isPlaying) return
            val song = controller?.currentMediaItem?.mediaId?.toLongOrNull()?.let(SongRegistry::find)
            if (song != null) {
                appContext?.let { PlaybackHistoryStore.record(it, song) }
                ensureTraceFor(song)
            }
        }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val c = controller
            if (c != null) {
                val reasonName = when (reason) {
                    Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> "AUTO"
                    Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> "SEEK"
                    Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> "PLAYLIST_CHANGED"
                    Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> "REPEAT"
                    else -> "?($reason)"
                }
                val ctx = appContext ?: return
                AppLogger.debug(
                    ctx,
                    "PlaybackDiag",
                    "TRANSITION reason=$reasonName to=${c.currentMediaItemIndex}/${c.mediaItemCount} " +
                        "title=${mediaItem?.mediaMetadata?.title}",
                )
            }
            publish()
            endedRecoveryAttempts = 0
            // 列表循环回到同一首、单曲循环重播等场景，reason 可能是 REPEAT 而非 AUTO/SEEK。
            // applyTailFade 已在临近结尾把音量淡到 0，必须在这里无条件恢复，
            // 否则第二次播放进度/歌词在走但没有声音（暂停再播放才正常）。
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            ) {
                fadeIn()
            }
            val song = mediaItem?.mediaId?.toLongOrNull()?.let(SongRegistry::find) ?: return
            prefetchLyrics(song)
        }
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = publish()
        override fun onRepeatModeChanged(repeatMode: Int) = publish()
        override fun onTimelineChanged(timeline: Timeline, reason: Int) = publish()
        override fun onPlayerError(error: PlaybackException) = handlePlaybackError(error)
        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            // 单曲 / 单曲列表循环时，播放器只把 position 绕回开头（mediaItem 未变），
            // 往往不触发 onMediaItemTransition，而是走到这里。applyTailFade 已经把
            // 音量淡到 0，必须在这里恢复，否则第二次播放进度/歌词都在走但没有声音，
            // 只有暂停再播放（togglePlay -> fadeIn）才恢复。
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION &&
                newPosition.positionMs < oldPosition.positionMs
            ) {
                fadeIn()
            }
            publish()
        }
    }

    fun connect(context: Context) {
        if (controller != null || connecting) return
        connecting = true
        val applicationContext = context.applicationContext
        appContext = applicationContext
        handler.removeCallbacks(connectRetryRunnable)
        val savedQueue = QueueStore.get(applicationContext)
        transcodeFallbackAttempted.clear()
        SongRegistry.registerAll(savedQueue.songs)
        val token = SessionToken(applicationContext, ComponentName(applicationContext, PlaybackService::class.java))
        val future = MediaController.Builder(applicationContext, token).buildAsync()
        future.addListener(
            {
                try {
                    val mediaController = future.get()
                    controller = mediaController
                    connecting = false
                    connectRetryCount = 0
                    mediaController.addListener(listener)
                    ensureLoopMode(mediaController)
                    SongRegistry.registerAll(savedQueue.songs)
                    restoreQueue(mediaController, savedQueue)
                    connected.postValue(true)
                    handler.removeCallbacks(ticker)
                    handler.post(ticker)
                    publish()
                    drainPendingPlayAction()
                } catch (e: Exception) {
                    connecting = false
                    AppLogger.error(applicationContext, TAG, "连接播放服务失败", e)
                    connected.postValue(false)
                    // 首次安装后 MediaSessionService 可能尚未就绪，短暂重试，避免必须重启 App 才能播放
                    if (connectRetryCount < 5) {
                        connectRetryCount++
                        handler.postDelayed(connectRetryRunnable, 800L)
                    }
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    private fun drainPendingPlayAction() {
        val action = pendingPlayAction ?: return
        pendingPlayAction = null
        when (action) {
            is PendingPlayAction.PlayAll -> playAll(action.songs, action.startIndex)
            is PendingPlayAction.PlayOne -> playOne(action.song)
        }
    }

    fun disconnect() {
        persistNow()
        controller?.removeListener(listener)
        controller?.release()
        controller = null
        connecting = false
        handler.removeCallbacks(connectRetryRunnable)
        handler.removeCallbacks(ticker)
        connected.postValue(false)
        state.postValue(Snapshot())
        progressMs.postValue(0L)
    }

    fun release() {
        disconnect()
        pendingPlayAction = null
        connectRetryCount = 0
        persistJob?.cancel()
        persistJob = null
        fadeJob?.cancel()
        fadeJob = null
        lastDerivedQueueIds = emptyList()
        lastDerivedQueueSongs = emptyList()
        transcodeFallbackAttempted.clear()
        appContext = null
        scope.cancel()
        scope = newScope()
    }

    fun currentSong(): Song? = state.value?.mediaId?.toLongOrNull()?.let { SongRegistry.find(it) }

    private fun resetTranscodeFallback(song: Song) {
        synchronized(fallbackLock) { transcodeFallbackAttempted.remove(song.id) }
    }

    private fun markTranscodeFallback(songId: Long): Boolean = synchronized(fallbackLock) {
        transcodeFallbackAttempted.add(songId)
    }

    private fun showPlaybackError(error: PlaybackException) {
        val context = appContext ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - lastPlaybackErrorToastAt < 3_000L) return
        lastPlaybackErrorToastAt = now
        val detail = when (error.errorCode) {
            PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK -> "格式不兼容或解码器异常"
            else -> error.cause?.message ?: error.message ?: "未知错误"
        }
        AppToast.show(context, "播放失败：$detail", AppToast.LONG)
    }

    private fun isCurrentPlayingPath(mediaController: MediaController, path: String): Boolean {
        val uri = mediaController.currentMediaItem?.localConfiguration?.uri ?: return false
        if (uri.scheme != "file") return false
        return uri.path == path
    }

    private fun handlePlaybackError(error: PlaybackException) {
        val context = appContext ?: return
        AppLogger.error(
            context,
            TAG,
            "播放错误 code=${error.errorCode} message=${error.message} cause=${error.cause?.message}",
            error,
        )
        val mediaController = controller
        val failedSong = mediaController?.currentMediaItem?.mediaId?.toLongOrNull()?.let(SongRegistry::find)
        if (mediaController == null || failedSong == null) {
            showPlaybackError(error)
            return
        }
        if (failedSong.sourceType == SongSource.PLUGIN) {
            // 在线音源失败：尝试跨源/跨平台换源后继续播放。
            tryCrossSource(mediaController, failedSong, error)
            return
        }
        if (!markTranscodeFallback(failedSong.id)) {
            showPlaybackError(error)
            return
        }
        val failedPosition = mediaController.currentPosition.coerceAtLeast(0L)
        val shouldResume = mediaController.playWhenReady
        AppLogger.warn(context, TAG, "原文件播放失败，准备转码兜底：${failedSong.title}")
        AppToast.show(context, "格式不兼容，正在尝试兼容转码…", AppToast.SHORT)
        scope.launch {
            val converted = withContext(Dispatchers.IO) {
                AudioDecoderSupport.ensurePlayable(context, failedSong)
            }
            val convertedPath = converted.playbackPath
            if (convertedPath.isBlank() || convertedPath == failedSong.playbackPath || !File(convertedPath).exists()) {
                withContext(Dispatchers.Main) {
                    AppLogger.debug(context, TAG, "无需重复转码或转码不可用，停止兜底：${failedSong.title}")
                    showPlaybackError(error)
                }
                return@launch
            }
            withContext(Dispatchers.Main) {
                val currentController = controller ?: return@withContext
                if (isCurrentPlayingPath(currentController, convertedPath)) {
                    AppLogger.warn(context, TAG, "当前已是转码缓存且仍失败，停止重复兜底：${failedSong.title}")
                    showPlaybackError(error)
                    return@withContext
                }
                val targetIndex = (0 until currentController.mediaItemCount).firstOrNull { index ->
                    currentController.getMediaItemAt(index).mediaId == failedSong.id.toString()
                }
                if (targetIndex == null) {
                    AppLogger.warn(context, TAG, "队列中找不到失败歌曲，停止兜底：${failedSong.title}")
                    showPlaybackError(error)
                    return@withContext
                }
                val failure = runCatching {
                    SongRegistry.register(converted)
                    lastDerivedQueueIds = emptyList()
                    lastDerivedQueueSongs = emptyList()
                    suppressPersist = true
                    try {
                        currentController.replaceMediaItem(targetIndex, converted.toMediaItem())
                        if (currentController.currentMediaItemIndex == targetIndex) {
                            currentController.playWhenReady = shouldResume
                            currentController.seekTo(targetIndex, failedPosition)
                            currentController.prepare()
                            if (shouldResume) currentController.play()
                        }
                    } finally {
                        suppressPersist = false
                    }
                }.exceptionOrNull()
                if (failure != null) {
                    AppLogger.error(context, TAG, "转码兜底替换播放项失败：${failedSong.title}", failure)
                    showPlaybackError(error)
                    return@withContext
                }
                publish()
                AppLogger.debug(context, TAG, "转码兜底完成：${failedSong.title} position=${failedPosition}ms")
            }
        }
    }

    // ---- 跨源 / 跨平台换源 ----

    /** 播放失败后自动换源：生成候选，跳过已尝试过的，逐个解析直到成功。 */
    private fun tryCrossSource(
        mediaController: MediaController,
        failedSong: Song,
        error: PlaybackException,
    ) {
        val context = appContext ?: run { showPlaybackError(error); return }
        val targetIndex = findExistingQueueIndex(mediaController, failedSong)
        if (targetIndex < 0) {
            showPlaybackError(error)
            return
        }
        val failedPosition = mediaController.currentPosition.coerceAtLeast(0L)
        val shouldResume = mediaController.playWhenReady
        val originId = crossSourceOriginOf(failedSong.id)
        scope.launch {
            AppToast.show(context, "播放失败，正在尝试换源…", AppToast.SHORT)
            val candidates = CrossSourceResolver.buildCandidates(context, failedSong)
            val attempted = crossSourceAttempted.getOrPut(originId) { mutableSetOf() }
            var switched = false
            for (candidate in candidates) {
                if (!isCrossSourceCurrent(originId)) break
                if (!attempted.add(candidate.key)) continue
                val switchTrace = beginSwitchTrace(failedSong, candidate.song)
                val resolved = CrossSourceResolver.resolveCandidate(context, candidate, trace = switchTrace)
                if (resolved == null) {
                    PlaybackTraceStore.status(switchTrace, PlaybackTraceStore.Status.FAILED, switchTrace.elapsedMs)
                    continue
                }
                val ok = replaceAndPlay(
                    resolved, targetIndex, failedPosition, shouldResume,
                    keepQueue = true,
                )
                if (ok) {
                    crossSourceOriginId[resolved.id] = originId
                    SongRegistry.register(resolved)
                    finishSwitchTrace(switchTrace, resolved, ok = true)
                    AppLogger.debug(
                        context, TAG,
                        "换源成功：${failedSong.title} -> ${candidate.label}",
                    )
                    AppToast.show(context, "已换源：${candidate.label}", AppToast.SHORT)
                    switched = true
                    break
                } else {
                    PlaybackTraceStore.status(switchTrace, PlaybackTraceStore.Status.FAILED, switchTrace.elapsedMs)
                }
            }
            if (!switched && isCrossSourceCurrent(originId)) {
                showPlaybackError(error)
            }
        }
    }

    /**
     * 手动换源：为指定歌曲生成候选并展示给 UI 选择在 [onCandidates] 回调中。
     * 用户点选候选后调用 [switchToSource] 完成替换播放。
     */
    fun requestSourceCandidates(
        song: Song,
        onCandidates: (List<CrossSourceResolver.Candidate>, complete: Boolean) -> Unit,
    ) {
        val context = appContext ?: run { onCandidates(emptyList(), true); return }
        scope.launch {
            // 阶段一：先给瞬时的跨源同平台候选，让 UI 立刻解除 loading。
            val quick = try {
                CrossSourceResolver.buildCandidates(context, song, sourceSearch = false)
            } catch (e: Exception) {
                AppLogger.error(context, TAG, "生成跨源候选异常", e)
                emptyList()
            }
            withContext(Dispatchers.Main) { onCandidates(quick, false) }

            // 阶段二：后台补全跨平台候选（带超时），完成后再回调一次。
            val full = try {
                CrossSourceResolver.buildCandidates(context, song, sourceSearch = true)
            } catch (e: Exception) {
                AppLogger.error(context, TAG, "生成跨平台候选异常", e)
                quick
            }
            withContext(Dispatchers.Main) { onCandidates(full, true) }
        }
    }

    /** 手动换源：把用户点选的候选解析并替换当前播放项。 */
    fun switchToSource(originSong: Song, candidate: CrossSourceResolver.Candidate) {
        val context = appContext ?: return
        val mediaController = controller ?: return
        val targetIndex = findExistingQueueIndex(mediaController, originSong)
            .takeIf { it >= 0 } ?: mediaController.currentMediaItemIndex
        val position = if (targetIndex == mediaController.currentMediaItemIndex) {
            mediaController.currentPosition.coerceAtLeast(0L)
        } else 0L
        val shouldResume = mediaController.playWhenReady
        scope.launch {
            AppToast.show(context, "正在切换音源…", AppToast.SHORT)
            val switchTrace = beginSwitchTrace(originSong, candidate.song)
            val resolved = CrossSourceResolver.resolveCandidate(context, candidate, trace = switchTrace)
            if (resolved == null) {
                PlaybackTraceStore.status(switchTrace, PlaybackTraceStore.Status.FAILED, switchTrace.elapsedMs)
                withContext(Dispatchers.Main) {
                    AppToast.show(context, "该音源暂时无法播放", AppToast.SHORT)
                }
                return@launch
            }
            val ok = replaceAndPlay(resolved, targetIndex, position, shouldResume, keepQueue = true)
            withContext(Dispatchers.Main) {
                if (ok) {
                    val originId = crossSourceOriginOf(originSong.id)
                    crossSourceAttempted.getOrPut(originId) { mutableSetOf() }.add(candidate.key)
                    crossSourceOriginId[resolved.id] = originId
                    SongRegistry.register(resolved)
                    finishSwitchTrace(switchTrace, resolved, ok = true)
                    AppToast.show(context, "已换源：${candidate.label}", AppToast.SHORT)
                } else {
                    PlaybackTraceStore.status(switchTrace, PlaybackTraceStore.Status.FAILED, switchTrace.elapsedMs)
                    AppToast.show(context, "切换失败", AppToast.SHORT)
                }
            }
        }
    }

    /** 把解析好的歌曲替换到队列 index 并恢复播放；返回是否成功。均在 Main 线程调用。 */
    private suspend fun replaceAndPlay(
        song: Song,
        index: Int,
        positionMs: Long,
        shouldResume: Boolean,
        keepQueue: Boolean,
    ): Boolean = withContext(Dispatchers.Main) {
        val mc = controller ?: return@withContext false
        if (index !in 0 until mc.mediaItemCount) return@withContext false
        val failure = runCatching {
            lastDerivedQueueIds = emptyList()
            lastDerivedQueueSongs = emptyList()
            suppressPersist = true
            try {
                mc.replaceMediaItem(index, song.toMediaItem())
                if (mc.currentMediaItemIndex == index) {
                    mc.seekTo(index, positionMs)
                    mc.prepare()
                    wantToPlay = true
                    if (shouldResume) mc.play()
                }
            } finally {
                suppressPersist = false
            }
        }.exceptionOrNull()
        if (failure != null) {
            AppLogger.error(appContext ?: return@withContext false, TAG, "换源替换播放项失败", failure)
            false
        } else {
            publish()
            true
        }
    }

    private val crossSourceOriginId = mutableMapOf<Long, Long>()

    private fun crossSourceOriginOf(songId: Long): Long =
        crossSourceOriginId[songId] ?: songId

    /** 换源过程中用户可能已经切歌，用当前队列是否仍含原始歌曲判断是否继续。 */
    private fun isCrossSourceCurrent(originId: Long): Boolean {
        val mc = controller ?: return false
        return (0 until mc.mediaItemCount).any { index ->
            val id = mc.getMediaItemAt(index).mediaId.toLongOrNull() ?: return@any false
            crossSourceOriginOf(id) == originId
        }
    }

    private fun songIdentity(song: Song): String = listOf(
        song.title.trim().lowercase(Locale.ROOT),
        song.artist.trim().lowercase(Locale.ROOT),
        if (song.durationMs > 0L) (song.durationMs / 1000L).toString() else "",
    ).joinToString("|")

    private fun findExistingQueueIndex(mediaController: MediaController, song: Song): Int {
        val mediaId = song.id.toString()
        val identity = songIdentity(song)
        for (index in 0 until mediaController.mediaItemCount) {
            val item = mediaController.getMediaItemAt(index)
            if (item.mediaId == mediaId) return index
            val queued = item.mediaId.toLongOrNull()?.let(SongRegistry::find) ?: continue
            if (songIdentity(queued) == identity) return index
        }
        return -1
    }

    /**
     * 下一曲预加载：当前歌曲播放 5 秒后准备下一曲，失败不会影响正常播放。
     * 仅 Wi-Fi 模式下先检查网络类型；预读是否落盘由「边听边缓存」开关决定。
     */
    private fun maybePreloadNext(c: MediaController) {
        val context = appContext ?: return
        val mode = PlayerSettings.getNextSongPreloadMode(context)
        if (mode == PlayerSettings.PRELOAD_OFF) return
        if (!c.isPlaying || c.currentPosition < 5_000L) return
        if (mode == PlayerSettings.PRELOAD_WIFI_ONLY && !isWifiConnected(context)) return
        val currentId = c.currentMediaItem?.mediaId ?: return
        if (preloadedForMediaId == currentId) return
        if (c.repeatMode == Player.REPEAT_MODE_ONE) return
        val nextIndex = c.currentMediaItemIndex + 1
        val targetIndex = if (nextIndex < c.mediaItemCount) {
            nextIndex
        } else if (c.repeatMode == Player.REPEAT_MODE_ALL) {
            0
        } else {
            return
        }
        val nextSong = c.getMediaItemAt(targetIndex).mediaId?.toLongOrNull()
            ?.let(SongRegistry::find) ?: return
        preloadedForMediaId = currentId
        if (nextSong.sourceType != SongSource.PLUGIN) return
        AppLogger.debug(
            context, "NextSongPreload",
            "开始预加载下一曲=${nextSong.title} mode=$mode cache=${PlayerSettings.isPlaybackCacheEnabled(context)}",
        )
        scope.launch(Dispatchers.IO) {
            PlaybackService.preloadSong(context, nextSong)
        }
    }

    private fun isWifiConnected(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return@runCatching false
        val network = manager.activeNetwork ?: return@runCatching false
        val capabilities = manager.getNetworkCapabilities(network) ?: return@runCatching false
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }.getOrDefault(false)

    /** 歌词回退校验用的播放时长：优先歌曲自带，当前播放曲可取播放器实时时长。 */
    private fun durationForLyrics(song: Song): Long {
        if (song.durationMs > 0L) return song.durationMs
        val mediaController = controller ?: return 0L
        val currentId = mediaController.currentMediaItem?.mediaId?.toLongOrNull()
        return if (currentId == song.id) resolveDurationMs(mediaController) else 0L
    }

    private fun prefetchLyrics(song: Song) {
        if (song.sourceType != SongSource.PLUGIN) return
        scope.launch(Dispatchers.IO) {
            val context = appContext ?: return@launch
            val lyrics = JsPluginRepository.prefetchLyrics(context, song, durationForLyrics(song))
            if (lyrics != null) OnlineMetaCache.saveLyrics(context, song, lyrics)
            OnlineMetaCache.saveCover(context, song)
        }
    }

    private suspend fun awaitCurrentLyrics(context: Context, song: Song) {
        if (song.sourceType != SongSource.PLUGIN) return
        withTimeoutOrNull(3_000L) {
            withContext(Dispatchers.IO) {
                val lyrics = JsPluginRepository.prefetchLyrics(context, song, durationForLyrics(song))
                if (lyrics != null) OnlineMetaCache.saveLyrics(context, song, lyrics)
                OnlineMetaCache.saveCover(context, song)
            }
        }
    }

    fun playAll(songs: List<Song>, startIndex: Int = 0) {
        if (songs.isEmpty()) return
        val context = appContext
        val mediaController = controller
        if (context == null || mediaController == null) {
            context?.let {
                AppLogger.debug(it, TAG, "playAll 等待播放服务连接，暂存请求 count=${songs.size} index=$startIndex")
            }
            pendingPlayAction = PendingPlayAction.PlayAll(songs, startIndex)
            context?.let(::connect)
            return
        }
        val uniqueSongs = songs.distinctBy(::songIdentity)
        val startSong = songs.getOrNull(startIndex.coerceIn(songs.indices))
        val index = if (startSong != null) {
            uniqueSongs.indexOfFirst { songIdentity(it) == songIdentity(startSong) }
                .takeIf { it >= 0 } ?: 0
        } else {
            0
        }
        AppLogger.debug(context, TAG, "playAll 开始 count=${uniqueSongs.size} index=$index 原始=${songs.size}")
        PlaybackHistoryStore.record(context, uniqueSongs[index])
        uniqueSongs.forEach(::resetTranscodeFallback)
        uniqueSongs.drop(index).take(3).forEach(::prefetchLyrics)
        val traceStart = System.currentTimeMillis()
        val firstSong = uniqueSongs[index]
        val trace = PlaybackTraceStore.begin(firstSong.title, firstSong.providerId.ifBlank { "local" })
        PlaybackTraceStore.step(trace, "播放列表", "info", "${uniqueSongs.size} 首，从第 ${index + 1} 首开始")
        scope.launch {
            try {
                AppLogger.debug(context, TAG, "playAll 协程开始")
                val playableSongs = uniqueSongs.map { AudioDecoderSupport.cachedPlayable(context, it) }
                AppLogger.debug(context, TAG, "playAll cachedPlayable 完成")
                // 歌词预取只是锦上添花，插件 action 在真机上抛异常时绝不能阻断播放队列建立。
                try {
                    awaitCurrentLyrics(context, playableSongs[index])
                } catch (e: Exception) {
                    AppLogger.error(context, TAG, "playAll 歌词预取异常(已忽略)，继续建立播放队列", e)
                }
                AppLogger.debug(context, TAG, "playAll 歌词预取阶段完成")
                SongRegistry.registerAll(playableSongs)
                AppLogger.debug(context, TAG, "playAll registerAll 完成")
                val items = playableSongs.map { it.toMediaItem() }
                AppLogger.debug(context, TAG, "playAll toMediaItem 完成 items=${items.size}")
                ensureLoopMode(mediaController)
                mediaController.setMediaItems(items, index, 0L)
                AppLogger.debug(context, TAG, "playAll setMediaItems 完成 countNow=${mediaController.mediaItemCount}")
                wantToPlay = true
                mediaController.prepare()
                AppLogger.debug(context, TAG, "playAll prepare 完成")
                fadeIn()
                mediaController.play()
                PlaybackTraceStore.step(trace, "列表音频就绪", "success", "${playableSongs.size} 首")
                PlaybackTraceStore.status(trace, PlaybackTraceStore.Status.PLAYING, System.currentTimeMillis() - traceStart)
                val (queueIds, queueSongs) = readQueueFromController(mediaController)
                AppLogger.debug(
                    context,
                    "PlayerRepository",
                    "playAll 完成 countNow=${mediaController.mediaItemCount} queueIds=${queueIds.size} queueSongs=${queueSongs.size}",
                )
                publish()
            } catch (e: Exception) {
                AppLogger.error(context, TAG, "playAll 异常中断", e)
                PlaybackTraceStore.step(trace, "播放列表建立失败", "error", e.message ?: e.toString())
            }
        }
    }

    fun playOne(song: Song) {
        val context = appContext
        val mediaController = controller
        if (context == null || mediaController == null) {
            context?.let {
                AppLogger.debug(it, TAG, "playOne 等待播放服务连接，暂存请求 id=${song.id} title=${song.title}")
            }
            pendingPlayAction = PendingPlayAction.PlayOne(song)
            context?.let(::connect)
            return
        }
        AppLogger.debug(context, TAG, "playOne 开始 id=${song.id} title=${song.title}")
        if (!song.isReadableLocal(context)) {
            AppToast.show(context, "文件不存在或已被删除：${song.title}", AppToast.LONG)
            return
        }
        PlaybackHistoryStore.record(context, song)
        resetTranscodeFallback(song)
        ensureLoopMode(mediaController)
        val traceStart = System.currentTimeMillis()
        val trace = PlaybackTraceStore.begin(song.title, song.providerId.ifBlank { "local" })
        val existingIndex = findExistingQueueIndex(mediaController, song)
        if (existingIndex >= 0) {
            AppLogger.debug(context, "PlayerRepository", "playOne 队列已存在，跳转到 index=$existingIndex id=${song.id}")
            val cached = AudioDecoderSupport.cachedPlayable(context, song)
            if (cached.playbackPath != song.playbackPath) {
                SongRegistry.register(cached)
                suppressPersist = true
                try {
                    mediaController.replaceMediaItem(existingIndex, cached.toMediaItem())
                } finally {
                    suppressPersist = false
                }
            }
            mediaController.seekToDefaultPosition(existingIndex)
            wantToPlay = true
            mediaController.prepare()
            mediaController.play()
            PlaybackTraceStore.step(trace, "队列中已有音频", "success", "无需重新解析")
            PlaybackTraceStore.status(trace, PlaybackTraceStore.Status.PLAYING, System.currentTimeMillis() - traceStart)
            publish()
            return
        }
        prefetchLyrics(song)
        scope.launch {
            val cached = AudioDecoderSupport.cachedPlayable(context, song)
            SongRegistry.register(cached)
            val playable = if (cached.sourceType == SongSource.PLUGIN && !cached.hasUsableResolvedUri()) {
                runCatching { PlaybackResolver.resolve(context, cached, trace = trace) }
                    .onSuccess {
                        PlaybackTraceStore.status(trace, PlaybackTraceStore.Status.READY, System.currentTimeMillis() - traceStart)
                    }
                    .onFailure { error ->
                        PlaybackTraceStore.status(trace, PlaybackTraceStore.Status.FAILED, System.currentTimeMillis() - traceStart)
                        AppLogger.error(context, "PlayerRepository", "playOne 预解析失败，回退按需解析：${cached.title}", error)
                    }
                    .getOrDefault(cached)
            } else {
                PlaybackTraceStore.step(trace, "无需解析", "success", cached.title)
                PlaybackTraceStore.status(trace, PlaybackTraceStore.Status.READY, System.currentTimeMillis() - traceStart)
                cached
            }
            SongRegistry.register(playable)
            try {
                awaitCurrentLyrics(context, playable)
            } catch (e: Exception) {
                AppLogger.error(context, TAG, "playOne 歌词预取异常(已忽略)，继续播放", e)
            }
            val item = playable.toMediaItem()
            val countBefore = mediaController.mediaItemCount
            val addedIndex = countBefore
            if (countBefore == 0) {
                mediaController.setMediaItems(listOf(item), 0, 0L)
            } else {
                mediaController.addMediaItems(listOf(item))
                mediaController.seekToDefaultPosition(addedIndex)
            }
            wantToPlay = true
            mediaController.prepare()
            fadeIn()
            mediaController.play()
            PlaybackTraceStore.status(trace, PlaybackTraceStore.Status.PLAYING, System.currentTimeMillis() - traceStart)
            val (queueIds, queueSongs) = readQueueFromController(mediaController)
            AppLogger.debug(
                context,
                "PlayerRepository",
                "playOne 完成 addedIndex=$addedIndex countBefore=$countBefore countNow=${mediaController.mediaItemCount} queueIds=${queueIds.size} queueSongs=${queueSongs.size}",
            )
            publish()
        }
    }

    fun playSongIds(ids: List<Long>) {
        val songs = ids.mapNotNull { SongRegistry.find(it) }
        playAll(songs, 0)
    }

    fun addToQueue(songs: List<Song>) {
        val context = appContext ?: return
        val mediaController = controller ?: return
        if (songs.isEmpty()) return
        scope.launch {
            SongRegistry.registerAll(songs)
            mediaController.addMediaItems(songs.map { it.toMediaItem() })
            val (queueIds, queueSongs) = readQueueFromController(mediaController)
            AppLogger.debug(
                context,
                "PlayerRepository",
                "addToQueue added=${songs.size} countNow=${mediaController.mediaItemCount} queueIds=${queueIds.size} queueSongs=${queueSongs.size}",
            )
            publish()
        }
    }

    /** 把单曲插入当前播放项之后作为「下一首播放」。 */
    fun addToQueueNext(song: Song) {
        val context = appContext ?: return
        val mediaController = controller ?: return
        scope.launch {
            SongRegistry.registerAll(listOf(song))
            val insertIndex = (mediaController.currentMediaItemIndex + 1)
                .coerceIn(0, mediaController.mediaItemCount)
            mediaController.addMediaItems(insertIndex, listOf(song.toMediaItem()))
            AppLogger.debug(context, "PlayerRepository", "addToQueueNext song=${song.title} index=$insertIndex")
            publish()
        }
    }

    private fun fadeEnabled(): Boolean {
        val context = appContext ?: return false
        return PlayerSettings.isFadeEnabled(context)
    }

    private fun fadeDurationMs(): Long {
        val context = appContext ?: return 0L
        if (!PlayerSettings.isFadeEnabled(context)) return 0L
        return PlayerSettings.fadeDurationMs(context).toLong()
    }

    private fun cancelFade() {
        fadeJob?.cancel()
        fadeJob = null
    }

    private fun setPlayerVolume(value: Float) {
        val mediaController = controller ?: return
        runCatching { mediaController.volume = value.coerceIn(0f, 1f) }
    }

    private fun fadeTo(target: Float, durationMs: Long, onEnd: (() -> Unit)? = null) {
        val mediaController = controller ?: return
        cancelFade()
        if (durationMs <= 0L) {
            setPlayerVolume(target)
            onEnd?.invoke()
            return
        }
        fadeJob = scope.launch {
            val start = runCatching { mediaController.volume }.getOrDefault(1f)
            val steps = (durationMs / 16L).coerceAtLeast(1L)
            for (step in 1..steps) {
                val fraction = step.toFloat() / steps
                setPlayerVolume(start + (target - start) * fraction)
                delay(16L)
            }
            setPlayerVolume(target)
            fadeJob = null
            onEnd?.invoke()
        }
    }

    private fun fadeIn() {
        if (!fadeEnabled()) {
            setPlayerVolume(userVolume)
            return
        }
        setPlayerVolume(0f)
        fadeTo(userVolume, fadeDurationMs())
    }

    private fun fadeOutThen(action: () -> Unit) {
        if (!fadeEnabled()) {
            action()
            return
        }
        fadeTo(0f, fadeDurationMs(), action)
    }

    fun pause() {
        val mediaController = controller ?: return
        wantToPlay = false
        fadeOutThen { mediaController.pause() }
        publish()
    }

    fun togglePlay() {
        val mediaController = controller ?: return
        if (mediaController.isPlaying) {
            pause()
        } else {
            resume()
        }
        publish()
    }

    /** 恢复音乐播放；MV 等独立视频播放退出后用于恢复之前被暂停的音乐。 */
    fun resume() {
        val mediaController = controller ?: return
        wantToPlay = true
        fadeIn()
        mediaController.play()
        // 慢解析后 READY 可能被重置为暂停，补一次保险。
        handler.removeCallbacks(resumePlaybackRunnable)
        handler.post(resumePlaybackRunnable)
        publish()
    }

    fun isCurrentlyPlaying(): Boolean = controller?.isPlaying == true

    fun next() {
        val mediaController = controller ?: return
        wantToPlay = true
        fadeOutThen {
            mediaController.seekToNextMediaItem()
            mediaController.play()
            fadeIn()
        }
        publish()
    }

    fun previous() {
        val mediaController = controller ?: return
        wantToPlay = true
        fadeOutThen {
            mediaController.seekToPreviousMediaItem()
            mediaController.play()
            fadeIn()
        }
        publish()
    }

    fun seekTo(positionMs: Long) {
        val controller = controller ?: return
        val duration = controller.duration
        val target = when {
            duration > 0L -> positionMs.coerceIn(0L, duration - 1L)
            else -> positionMs.coerceAtLeast(0L)
        }
        appContext?.let {
            AppLogger.debug(it, "PlayerRepository", "seekTo target=${target}ms currentPos=${controller.currentPosition} duration=${duration}")
        }
        controller.seekTo(target)
        publish()
    }

    fun jumpTo(index: Int) {
        val controller = controller ?: return
        controller.seekToDefaultPosition(index)
        val newId = controller.currentMediaItem?.mediaId
        appContext?.let {
            AppLogger.debug(it, "PlayerRepository", "jumpTo index=$index newMediaId=$newId songFound=${newId?.toLongOrNull()?.let { SongRegistry.find(it) != null }}")
        }
        publish()
    }

    fun removeFromQueue(index: Int) {
        val mediaController = controller ?: return
        if (index !in 0 until mediaController.mediaItemCount) return
        suppressPublish = true
        try {
            mediaController.removeMediaItem(index)
        } finally {
            suppressPublish = false
        }
        AppLogger.debug(appContext ?: return, "PlayerRepository", "removeFromQueue index=$index")
        publish()
    }

    fun clearQueue() {
        val mediaController = controller ?: return
        suppressPublish = true
        suppressPersist = true
        try {
            mediaController.clearMediaItems()
        } finally {
            suppressPublish = false
            suppressPersist = false
        }
        AppLogger.debug(appContext ?: return, "PlayerRepository", "clearQueue")
        publish()
    }

    fun toggleShuffle() {
        val mediaController = controller ?: return
        mediaController.shuffleModeEnabled = !mediaController.shuffleModeEnabled
        publish()
    }

    enum class PlayMode { LIST_LOOP, SINGLE_LOOP, SHUFFLE }

    fun currentPlayMode(): PlayMode {
        val mediaController = controller ?: return PlayMode.LIST_LOOP
        return playModeOf(mediaController)
    }

    private fun playModeOf(mc: MediaController): PlayMode = when {
        mc.shuffleModeEnabled -> PlayMode.SHUFFLE
        mc.repeatMode == Player.REPEAT_MODE_ONE -> PlayMode.SINGLE_LOOP
        else -> PlayMode.LIST_LOOP
    }

    fun cycleRepeat(): PlayMode {
        val mediaController = controller ?: return PlayMode.LIST_LOOP
        val next = when (playModeOf(mediaController)) {
            PlayMode.LIST_LOOP -> PlayMode.SINGLE_LOOP
            PlayMode.SINGLE_LOOP -> PlayMode.SHUFFLE
            PlayMode.SHUFFLE -> PlayMode.LIST_LOOP
        }
        mediaController.shuffleModeEnabled = next == PlayMode.SHUFFLE
        mediaController.repeatMode = when (next) {
            PlayMode.SINGLE_LOOP -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_ALL
        }
        publish()
        return next
    }

    private fun publish() {
        if (suppressPublish) return
        val mediaController = controller ?: return
        val snapshot = snapshotOf(mediaController)
        state.postValue(snapshot)
        progressMs.postValue(snapshot.positionMs)
        persistSnapshot(snapshot)
    }

    private fun publishProgress(mediaController: MediaController) {
        val position = mediaController.currentPosition.coerceAtLeast(0L)
        progressMs.postValue(position)
        persistProgress(position)
        restoreVolumeAfterLoop(mediaController, position)
        applyTailFade(mediaController, position)
    }

    private fun applyTailFade(mediaController: MediaController, position: Long) {
        if (!mediaController.isPlaying || fadeJob != null) return
        val duration = mediaController.duration
        if (duration <= 0L) return
        val remaining = duration - position
        if (remaining <= 0L || remaining > fadeDurationMs()) return
        if (mediaController.mediaItemCount <= 1 &&
            mediaController.repeatMode == Player.REPEAT_MODE_OFF
        ) {
            return
        }
        fadeTo(0f, remaining)
    }

    private fun persistNow() {
        val mediaController = controller ?: return
        persistSnapshot(snapshotOf(mediaController), forcePosition = true)
    }

    private fun restoreQueue(mediaController: MediaController, saved: QueueStore.SavedQueue) {
        val context = appContext ?: return
        // 冷启动恢复时，插件歌曲持久化下来的 resolvedUri 是上一次解析的在线直链
        // （QQ/酷我 vkey 等），进程重启后基本已过期。若直接复用，播放会先 403，
        // 再触发自动换源（候选第一个恰好是原歌曲自己），表现为「打开就播放失败→
        // 换源→又正常」。这里清掉旧直链相关字段，强制走 ceru-v3://queue/<id>
        // 按需实时解析（该通道会优先命中本地缓存），与 loopback 地址的处理同源。
        val songs = saved.songs.filter { it.isReadableLocal(context) }.map { song ->
            if (song.sourceType == SongSource.PLUGIN && song.resolvedUri != null) {
                song.copy(resolvedUri = null, requestHeaders = "", expiresAt = 0L)
            } else {
                song
            }
        }
        SongRegistry.registerAll(songs)
        if (songs.isEmpty() || mediaController.mediaItemCount > 0) {
            lastPersistedSignature = null
            lastPersistedPositionBucket = -1L
            return
        }
        val index = saved.currentIndex.coerceIn(songs.indices)
        // 旧存档可能存了 REPEAT_MODE_OFF(0)，这里归一为列表循环，和界面三种模式一致。
        val repeatMode = saved.repeatMode.coerceIn(1, 2)
        AppLogger.debug(context, "PlayerRepository", "restoreQueue count=${songs.size} index=$index position=${saved.positionMs}")
        suppressPersist = true
        try {
            mediaController.setMediaItems(
                songs.map { it.toMediaItem() },
                index,
                saved.positionMs.coerceAtLeast(0L),
            )
            mediaController.shuffleModeEnabled = saved.shuffle
            mediaController.repeatMode = repeatMode
            mediaController.prepare()
        } finally {
            suppressPersist = false
        }
        lastPersistedSignature = signatureFor(
            songs.map { it.id.toString() },
            index,
            saved.shuffle,
            repeatMode,
        )
        lastPersistedPositionBucket = saved.positionMs / POSITION_BUCKET_MS
    }

    private fun snapshotOf(mediaController: MediaController): Snapshot {
        val (queueIds, queueSongs) = readQueueFromController(mediaController)
        return Snapshot(
            isPlaying = mediaController.isPlaying,
            positionMs = mediaController.currentPosition.coerceAtLeast(0L),
            durationMs = resolveDurationMs(mediaController),
            mediaId = mediaController.currentMediaItem?.mediaId,
            currentIndex = mediaController.currentMediaItemIndex,
            itemCount = mediaController.mediaItemCount,
            queueIds = queueIds,
            queueSongs = queueSongs,
            shuffle = mediaController.shuffleModeEnabled,
            repeatMode = mediaController.repeatMode,
            playbackState = mediaController.playbackState,
            wantToPlay = wantToPlay,
        )
    }

    private fun persistSnapshot(
        snapshot: Snapshot,
        forcePosition: Boolean = false,
    ) {
        val context = appContext ?: return
        if (suppressPersist) return
        if (snapshot.queueIds.isEmpty()) {
            if (lastPersistedSignature != null || forcePosition) {
                QueueStore.clear(context)
                lastPersistedSignature = null
                lastPersistedPositionBucket = -1L
            }
            return
        }
        val songs = if (snapshot.queueSongs.size == snapshot.queueIds.size) {
            snapshot.queueSongs
        } else {
            snapshot.queueIds.mapNotNull { it.toLongOrNull()?.let(SongRegistry::find) }
        }
        if (songs.size != snapshot.queueIds.size) return
        val signature = signatureFor(
            snapshot.queueIds,
            snapshot.currentIndex,
            snapshot.shuffle,
            snapshot.repeatMode,
        )
        val positionBucket = snapshot.positionMs / POSITION_BUCKET_MS
        if (signature == lastPersistedSignature) {
            if (forcePosition || positionBucket != lastPersistedPositionBucket) {
                persistProgress(snapshot.positionMs, force = forcePosition)
            }
            return
        }
        val savedQueue = QueueStore.SavedQueue(
            songs = songs,
            currentIndex = snapshot.currentIndex,
            positionMs = snapshot.positionMs,
            shuffle = snapshot.shuffle,
            repeatMode = snapshot.repeatMode,
        )
        persistJob?.cancel()
        if (forcePosition) {
            QueueStore.save(context, savedQueue)
            lastPersistedSignature = signature
            lastPersistedPositionBucket = positionBucket
            return
        }
        persistJob = scope.launch(Dispatchers.IO) {
            delay(300L)
            QueueStore.save(context, savedQueue)
            withContext(Dispatchers.Main) {
                lastPersistedSignature = signature
                lastPersistedPositionBucket = positionBucket
            }
        }
    }

    private fun persistProgress(positionMs: Long, force: Boolean = false) {
        val context = appContext ?: return
        if (suppressPersist) return
        val bucket = positionMs / POSITION_BUCKET_MS
        if (!force && bucket == lastPersistedPositionBucket) return
        QueueStore.updatePosition(context, positionMs)
        lastPersistedPositionBucket = bucket
    }

    private fun signatureFor(
        queueIds: List<String>,
        currentIndex: Int,
        shuffle: Boolean,
        repeatMode: Int,
    ): String = listOf(
        queueIds.joinToString(","),
        currentIndex.toString(),
        shuffle.toString(),
        repeatMode.toString(),
    ).joinToString("|")

    private fun resolveDurationMs(mediaController: MediaController): Long {
        val live = mediaController.duration
        if (live != C.TIME_UNSET && live > 0L) return live
        val meta = mediaController.currentMediaItem?.mediaMetadata?.durationMs
        if (meta != null && meta > 0L) return meta
        val currentId = mediaController.currentMediaItem?.mediaId?.toLongOrNull()
        if (currentId != null) {
            SongRegistry.find(currentId)?.durationMs?.takeIf { it > 0L }?.let { return it }
        }
        return 0L
    }

    private fun readQueueFromController(mediaController: MediaController): Pair<List<String>, List<Song>> {
        val queueIds = (0 until mediaController.mediaItemCount).mapNotNull { index ->
            mediaController.getMediaItemAt(index).mediaId.takeIf { it.isNotBlank() }
        }
        if (queueIds == lastDerivedQueueIds && lastDerivedQueueSongs.size == queueIds.size) {
            return lastDerivedQueueIds to lastDerivedQueueSongs
        }
        val queueSongs = queueIds.mapNotNull { id ->
            id.toLongOrNull()?.let { SongRegistry.find(it) }
        }
        lastDerivedQueueIds = queueIds
        lastDerivedQueueSongs = queueSongs
        return queueIds to queueSongs
    }

    private fun Song.hasUsableResolvedUri(): Boolean {
        val value = resolvedUri ?: return false
        val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return false
        // 插件本机服务（Apple Music ALAC 流式转换）地址是进程级、端口随机，重启或沙箱
        // 重建后必然失效。若把它当作可复用 URI，恢复队列时会连到旧的死端口
        // （Failed to connect to /127.0.0.1:xxxxx）。排除回环地址，让这类歌曲走
        // ceru-v3://queue/<id> 按需解析，播放时重新拿到当前有效的本机地址。
        if (isLoopbackUri(uri)) return false
        val path = uri.path.orEmpty()
        return path.isNotBlank() && path != "/"
    }

    private fun isLoopbackUri(uri: Uri): Boolean {
        val host = uri.host?.lowercase() ?: return false
        if (host == "localhost" || host == "127.0.0.1" || host == "::1") return true
        // 127.0.0.0/8 整个段都是回环
        return host.startsWith("127.")
    }

    private fun Song.isReadableLocal(context: Context): Boolean {
        if (sourceType != SongSource.LOCAL) return true
        if (playbackPath.isNotBlank() && File(playbackPath).exists()) return true
        if (filePath.isNotBlank()) {
            val file = File(filePath)
            if (file.exists()) return true
        }
        return try {
            context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun Song.localPlaybackUri(): String {
        val cachedPath = appContext?.let { AudioDecoderSupport.cachedPlaybackPath(it, this) }
        if (!cachedPath.isNullOrBlank()) {
            val file = File(cachedPath)
            if (file.exists()) return Uri.fromFile(file).toString()
        }
        if (playbackPath.isNotBlank()) {
            val file = File(playbackPath)
            if (file.exists()) return Uri.fromFile(file).toString()
        }
        if (filePath.isNotBlank()) {
            val file = File(filePath)
            if (file.exists()) return Uri.fromFile(file).toString()
        }
        return uri
    }

    private fun Song.toMediaItem(): MediaItem {
        val useResolved = hasUsableResolvedUri()
        val qualitySuffix = quality.takeIf { it.isNotBlank() }?.let { "?q=$it" }.orEmpty()
        val mediaUri = when {
            useResolved -> resolvedUri.orEmpty()
            sourceType == SongSource.PLUGIN -> "ceru-v3://queue/$id$qualitySuffix"
            else -> localPlaybackUri()
        }
        val builder = MediaItem.Builder()
            .setMediaId(id.toString())
            .setUri(mediaUri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .setDurationMs(durationMs)
                    .setArtworkUri(
                        coverUrl?.let { Uri.parse(it) }
                            ?: appContext?.let {
                                Uri.parse("android.resource://${it.packageName}/drawable/default_cover")
                            }
                    )
                    .build(),
            )
        return builder.build()
    }
}
