package com.cerulite.music.data

import android.net.Uri
import android.content.ContentUris
import androidx.compose.runtime.Stable

enum class SongSource {
    LOCAL,
    PLUGIN,
}

@Stable
data class SongQuality(
    val value: String,
    val sizeBytes: Long = 0L,
    val sizeLabel: String = "",
    // 插件可通过 V3 metadata.qualityLabels 提供自定义档位显示名（如"无损音质FLAC"）。
    // 为空时 UI 回退到 QualityLabel.of(value)，旧插件/本地音乐完全不受影响。
    val label: String = "",
)

@Stable
data class Song(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val durationMs: Long,
    val uri: String,
    val filePath: String,
    val dateAdded: Long,
    val coverUrl: String? = null,
    val sourceType: SongSource = SongSource.LOCAL,
    val pluginId: String = "",
    val providerId: String = "",
    val resourceRef: String = "",
    val quality: String = "",
    // 插件解析时从实际播放地址反推的真实档位（可能与请求档位不同，如无损降级为标准）。
    // 为空表示插件未提供或未解析，UI 回退到 quality/配置音质；旧插件完全不受影响。
    val actualQuality: String = "",
    val resolvedUri: String? = null,
    val requestHeaders: String = "",
    // 加密音频的解密密钥。QMC v2 为 base64 ekey；CENC（汽水）为 16 字节 hex cek。
    // 为空表示无需解密。
    val decryptKey: String = "",
    // 解密算法格式：空/"qmc"=QMC v2；"cenc"=ISO BMFF AES-128-CTR（汽水）。
    // 播放与下载都据此选择对应解密器。
    val decryptFormat: String = "",
    val expiresAt: Long = 0L,
    val availableQualities: List<SongQuality> = emptyList(),
    val fileName: String = "",
    val fileSize: Long = 0L,
    val playbackPath: String = "",
) {
    val artUri: Uri
        get() = ContentUris.withAppendedId(ALBUM_ART_URI, albumId)

    companion object {
        private val ALBUM_ART_URI = Uri.parse("content://media/external/audio/albumart")
    }
}

data class Playlist(
    val id: Long,
    val name: String,
    val count: Int,
    val origin: String = "",
)
