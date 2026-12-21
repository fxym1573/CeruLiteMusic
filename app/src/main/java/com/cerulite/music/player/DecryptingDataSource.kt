package com.cerulite.music.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.cerulite.music.util.AppLogger
import android.content.Context

/**
 * 透明解密 DataSource：包装真实网络 DataSource，对 QMC v2 加密流（酷我 mflac）
 * 在读取时按绝对偏移解密，让 ExoPlayer 拿到的是明文音频（fLaC 头）。
 *
 * 仅在 URI 命中 decryptKeys 注册表时启用；其它歌曲/源完全无开销、行为不变。
 */
@UnstableApi
internal class DecryptingDataSource(
    private val delegate: DataSource,
    private val context: Context,
) : DataSource by delegate {

    private var cipher: StreamCipher? = null
    private var position = 0L
    private var active = false

    override fun open(dataSpec: DataSpec): Long {
        val length = delegate.open(dataSpec)
        position = dataSpec.position
        val uri = dataSpec.uri.toString()
        val key = DecryptKeyRegistry.forUri(uri)
        val format = DecryptKeyRegistry.formatForUri(uri)
        cipher = when {
            key.isNullOrBlank() -> null
            format.equals("cenc", ignoreCase = true) -> {
                // 汽水 ISO BMFF CENC：按 cek 缓存解密器实例，seek/重开时复用已解析的 sample 表。
                AppLogger.verbose(context, "CencDecrypt", "启用 CENC AES-128-CTR 流式解密 uri=$uri")
                CencStreamCipher.cached(key)
            }
            else -> QmcDecryptor.cipher(key)
        }
        active = cipher != null
        if (active && !format.equals("cenc", ignoreCase = true)) {
            AppLogger.verbose(context, "QmcDecrypt", "启用 QMC v2 流式解密 uri=${dataSpec.uri}")
        }
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val read = delegate.read(buffer, offset, length)
        if (read > 0 && active) {
            cipher?.decryptInto(buffer, offset, read, position)
            position += read
        }
        return read
    }

    override fun getUri() = delegate.getUri()

    override fun close() {
        active = false
        cipher = null
        delegate.close()
    }
}
