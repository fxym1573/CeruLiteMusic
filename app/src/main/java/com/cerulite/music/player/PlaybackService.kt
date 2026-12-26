package com.cerulite.music.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.cerulite.music.MainActivity
import com.cerulite.music.R
import com.cerulite.music.data.AudioDspSettings
import com.cerulite.music.data.PlayerSettings
import com.cerulite.music.player.dsp.GlobalAudioEffectsProcessor
import com.cerulite.music.data.Song
import com.cerulite.music.data.SongRegistry
import com.cerulite.music.data.SongSource
import com.cerulite.music.data.plugin.v3.V3AudioCache
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.runBlocking
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    @UnstableApi
    override fun onCreate() {
        super.onCreate()
        isRunning = true
        AudioDspSettings.init(this)
        PlaybackTraceStore.init(this)
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider(this).apply {
                setSmallIcon(R.drawable.ic_notification)
            }
        )
        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20_000)
            // 本机聚合服务逐块拉 4MB 音频，单块解码可能耗时数秒，给足读超时避免误判为断连。
            .setReadTimeoutMs(60_000)
        val baseDataSourceFactory = DefaultDataSource.Factory(this, httpDataSourceFactory)
        // QMC v2 加密流（酷我 mflac）在读取时按绝对偏移解密；仅命中密钥注册表的 URI 启用。
        val decryptingFactory = DataSource.Factory { DecryptingDataSource(baseDataSourceFactory.createDataSource(), this) }
        val resolvingFactory = ResolvingDataSource.Factory(decryptingFactory) { spec -> resolveSpec(spec) }
        val playbackDataSourceFactory = if (PlayerSettings.isPlaybackCacheEnabled(this)) {
            val upstreamLoggedFactory = DataSource.Factory {
                LoggingDataSource(resolvingFactory.createDataSource(), this)
            }
            CacheDataSource.Factory()
                .setCache(PlaybackCache.get(this))
                .setUpstreamDataSourceFactory(upstreamLoggedFactory)
                .setCacheKeyFactory(CacheKeyFactory { spec -> cacheKeyFor(spec) })
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .setEventListener(object : CacheDataSource.EventListener {
                    override fun onCachedBytesRead(cacheSizeBytes: Long, cachedBytesRead: Long) {
                        AppLogger.debug(
                            this@PlaybackService,
                            "PlaybackCache",
                            "来源=缓存 bytes=$cachedBytesRead cacheSize=$cacheSizeBytes",
                        )
                    }

                    override fun onCacheIgnored(reason: Int) {
                        AppLogger.debug(
                            this@PlaybackService,
                            "PlaybackCache",
                            "来源=缓存未使用 reason=$reason",
                        )
                    }
                })
        } else {
            resolvingFactory
        }
        // 本机聚合音频的单块解码偶发停顿会抽干小缓冲，加大缓冲水位吸收抖动，
        // 但保留较低的起播/重缓冲门槛，避免点歌后长时间等待。
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000, 45_000,
                2_000, 4_000,
            )
            .setBackBuffer(30_000, true)
            .build()
        preloadDataSourceFactory = playbackDataSourceFactory
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(playbackDataSourceFactory))
            .setLoadControl(loadControl)
            .setRenderersFactory(ResilientRenderersFactory(this))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                PlayerSettings.isAutoPauseOnOtherAudio(this),
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                setPauseAtEndOfMediaItems(false)
                setSkipSilenceEnabled(false)
            }
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivity())
            .build()
    }

    @UnstableApi
    private fun resolveSpec(spec: DataSpec): DataSpec {
        if (spec.uri.scheme == "ceru-v3") {
            val id = spec.uri.lastPathSegment?.toLongOrNull() ?: return spec
            val song = SongRegistry.find(id) ?: return spec
            if (song.sourceType != SongSource.PLUGIN) return spec
            val quality = spec.uri.getQueryParameter("q")
                ?.takeIf { it.isNotBlank() }
                ?: PlaybackResolver.configuredQuality(this, song)
            val cacheKey = V3AudioCache.key(id, quality)

            // B2：命中后台已落盘的本地 WAV，直接走 file:// Range，跳过 wasm 解码。
            // 「边听边缓存」关闭时不读取也不写入落盘缓存。
            if (PlayerSettings.isPlaybackCacheEnabled(this)) {
                V3AudioCache.cachedUri(this, cacheKey)?.let { localUri ->
                    AppLogger.debug(this, "V3AudioCache", "缓存命中 song=${song.title} key=$cacheKey")
                    return spec.buildUpon().setUri(localUri).build()
                }
            }

            return try {
                // 下一曲预加载复用同一条解析链，但不写入「歌曲来源链路」历史，避免污染当前播放记录。
                val isPreload = spec.uri.getQueryParameter("preload") == "1"
                val traceStart = System.currentTimeMillis()
                val trace = if (isPreload) null else
                    PlaybackTraceStore.begin(song.title, song.providerId.ifBlank { "local" })
                if (trace != null) {
                    PlaybackTraceStore.step(trace, "按需解析", "info", spec.uri.toString().take(120))
                }
                val resolved = runBlocking {
                    PlaybackResolver.resolve(this@PlaybackService, song, trace = trace)
                }
                if (trace != null) {
                    PlaybackTraceStore.target(trace, song.providerId, song.pluginId, resolved.quality)
                    PlaybackTraceStore.status(trace, PlaybackTraceStore.Status.READY, System.currentTimeMillis() - traceStart)
                }
                AppLogger.debug(
                    this, "NextSongPreload",
                    "解析完成 song=${song.title} quality=${resolved.quality} preload=$isPreload",
                )
                val resolvedUri = resolved.resolvedUri ?: return spec
                // 登记本机音频 path -> cacheKey，供聚合落盘识别该写哪个文件。
                runCatching {
                    val audioPath = android.net.Uri.parse(resolvedUri).path
                    if (!audioPath.isNullOrBlank()) V3AudioCache.registerPath(audioPath, cacheKey)
                }
                AppLogger.debug(
                    this, "V3AudioCache",
                    "解析完成登记 path→key key=$cacheKey uri=${resolvedUri.take(120)}",
                )
                spec.buildUpon()
                    .setUri(resolvedUri)
                    .setHttpRequestHeaders(parseHeaders(resolved.requestHeaders))
                    .build()
            } catch (e: Exception) {
                AppLogger.error(this, "PlaybackService", "按需解析播放地址失败：${song.title}", e)
                spec
            }
        }
        val headers = SongRegistry.requestHeadersForUri(spec.uri.toString())
        return if (headers.isBlank()) {
            spec
        } else {
            spec.buildUpon().setHttpRequestHeaders(parseHeaders(headers)).build()
        }
    }

    @UnstableApi
    private fun cacheKeyFor(spec: DataSpec): String {
        val key = computeCacheKey(spec)
        val cache = PlaybackCache.get(this)
        val spans = runCatching { cache.getCachedSpans(key).toList() }.getOrDefault(emptyList())
        val cachedBytes = spans.sumOf { it.length }
        val hitAtPosition = spans.any { span ->
            span.isCached && spec.position >= span.position && spec.position < span.position + span.length
        }
        AppLogger.debug(
            this,
            "PlaybackCache",
            "打开 key=$key 本次位置=${if (hitAtPosition) "命中缓存" else "需上游"} " +
                "cachedSpans=${spans.size} cachedBytes=$cachedBytes pos=${spec.position}",
        )
        return key
    }

    @UnstableApi
    private fun computeCacheKey(spec: DataSpec): String {
        val uri = spec.uri
        val uriString = uri.toString()
        if (uri.scheme == "ceru-v3") {
            val id = uri.lastPathSegment ?: return uriString
            val quality = uri.getQueryParameter("q")
                ?.takeIf { it.isNotBlank() }
                ?: id.toLongOrNull()?.let { songId ->
                    SongRegistry.find(songId)?.let { song -> PlaybackResolver.configuredQuality(this, song) }
                }
            return stableCacheKey(id, quality)
        }
        val song = SongRegistry.pluginSongs().firstOrNull { candidate ->
            val resolved = candidate.resolvedUri ?: return@firstOrNull false
            resolved == uriString || resolved.substringBefore('?') == uriString.substringBefore('?')
        }
        if (song != null) {
            val quality = PlaybackResolver.configuredQuality(this, song)
            return stableCacheKey(song.id.toString(), quality)
        }
        return spec.key ?: uriString
    }

    // v2: 旧版本可能把未解密的 QMC 加密字节写入缓存；缓存命中会绕过解密层，
    // 因此升高 key 版本让旧缓存自然失效（不影响其它逻辑）。
    private fun stableCacheKey(id: String, quality: String?): String =
        if (quality.isNullOrBlank()) {
            "ceru-v3://queue/v2/$id"
        } else {
            "ceru-v3://queue/v2/$id?q=$quality"
        }

    private fun parseHeaders(json: String): Map<String, String> {
        if (json.isBlank()) return emptyMap()
        return try {
            val obj = org.json.JSONObject(json)
            obj.keys().asSequence().associate { it to obj.optString(it) }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        isRunning = false
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        PlayerRepository.release()
        SleepTimer.release()
        PlaybackTraceStore.clear()
        super.onDestroy()
    }

    private fun sessionActivity(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    @UnstableApi
    private class ResilientRenderersFactory(
        private val service: PlaybackService,
    ) : DefaultRenderersFactory(service) {
        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioOutputPlaybackParams: Boolean,
        ): AudioSink? {
            // 挂上自定义 AudioProcessor 后 Media3 不再使用音频卸载，默认设置中该项本就关闭。
            // 链尾 Sonic 才做「处理完后 → 设备采样率」的转换，因此 192kHz/96kHz 高解析音源会
            // 把原始采样率直接喂给 DSP；而 EQ 预衰减、HRIR 与混响 IR 均按 48kHz 标定，
            // 高采样率下内核会被截断、IR 变短，故先用前置 Sonic 统一降到 48kHz 再进 DSP。
            val preResampler = SonicAudioProcessor().apply { setOutputSampleRateHz(48_000) }
            val processorChain = DefaultAudioSink.DefaultAudioProcessorChain(
                arrayOf(preResampler, GlobalAudioEffectsProcessor()),
                SilenceSkippingAudioProcessor(),
                SonicAudioProcessor(),
            )
            return ResilientAudioSink(
                DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                    .setAudioProcessorChain(processorChain)
                    .build(),
                service,
            )
        }
    }

    @UnstableApi
    private class ResilientAudioSink(
        sink: AudioSink,
        private val service: PlaybackService,
    ) : ForwardingAudioSink(sink) {
        private var lastRecoveryAt = 0L

        override fun handleBuffer(
            buffer: ByteBuffer,
            presentationTimeUs: Long,
            encodedAccessUnitCount: Int,
        ): Boolean = try {
            super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        } catch (error: IllegalArgumentException) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastRecoveryAt >= 1_000L) {
                AppLogger.error(
                    service,
                    "PlaybackService",
                    "AudioSink 缓冲区参数异常，已重置继续播放：${error.message}",
                    error,
                )
                lastRecoveryAt = now
            }
            runCatching { buffer.order(ByteOrder.LITTLE_ENDIAN) }
            runCatching { flush() }
            false
        }
    }

    @UnstableApi
    private class LoggingDataSource(
        private val delegate: DataSource,
        private val service: PlaybackService,
    ) : DataSource by delegate {
        private var logged = false

        override fun open(dataSpec: DataSpec): Long {
            logged = false
            return delegate.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = delegate.read(buffer, offset, length)
            if (read > 0 && !logged) {
                logged = true
                AppLogger.debug(service, "PlaybackCache", "来源=上游 uri=${delegate.uri}")
            }
            return read
        }
    }

    companion object {
        /** 进程内播放服务是否存活；供 Activity 重建时判断是否跳过冷启动加载页 */
        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var preloadDataSourceFactory: DataSource.Factory? = null

        /**
         * 下一曲预加载：复用播放服务的数据源链提前解析播放地址；
         * 开启「边听边缓存」时读取的前 [maxBytes] 字节会自然写入缓存，
         * 关闭时仅完成解析与预读、不落盘。任何失败都不影响当前播放。
         */
        @UnstableApi
        fun preloadSong(context: Context, song: Song, maxBytes: Long = 512L * 1024L) {
            val factory = preloadDataSourceFactory ?: return
            val quality = PlaybackResolver.configuredQuality(context, song)
            val uri = android.net.Uri.parse(
                buildString {
                    append("ceru-v3://queue/").append(song.id)
                    if (!quality.isNullOrBlank()) append("?q=").append(quality).append("&preload=1")
                    else append("?preload=1")
                },
            )
            // 不设固定 length，避免缓存元数据里的内容总长被记成预读字节数；
            // 只由读取循环控制实际预读量。
            val spec = DataSpec.Builder()
                .setUri(uri)
                .setPosition(0L)
                .setKey("preload-${song.id}")
                .build()
            val dataSource = runCatching { factory.createDataSource() }.getOrNull() ?: return
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            try {
                dataSource.open(spec)
                while (total < maxBytes) {
                    val want = minOf(buffer.size.toLong(), maxBytes - total).toInt()
                    val read = dataSource.read(buffer, 0, want)
                    if (read <= 0) break
                    total += read
                }
                AppLogger.debug(
                    context, "NextSongPreload",
                    "预读完成 song=${song.title} bytes=$total",
                )
            } catch (e: Exception) {
                AppLogger.debug(
                    context, "NextSongPreload",
                    "预读失败（不影响播放） song=${song.title}: ${e.message}",
                )
            } finally {
                runCatching { dataSource.close() }
            }
        }
    }
}
