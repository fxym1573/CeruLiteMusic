package com.cerulite.music.data

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.provider.MediaStore
import com.cerulite.music.util.AppLogger
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.images.ArtworkFactory
import java.io.File

/** 本地歌曲信息及封面写回：直接更新音频内嵌标签，并同步 MediaStore 与应用内封面缓存。 */
object AudioTagWriter {

    fun update(
        context: Context,
        song: Song,
        title: String,
        artist: String,
        album: String,
        coverBytes: ByteArray? = null,
    ): Result<Unit> = runCatching {
        val file = File(song.filePath)
        require(file.isFile) { "找不到本地音频文件" }
        val newTitle = title.trim().ifBlank { song.title }
        val newArtist = artist.trim()
        val newAlbum = album.trim()

        val audioFile = AudioFileIO.read(file)
        val tag = audioFile.getTagOrCreateAndSetDefault()
        tag.setField(FieldKey.TITLE, newTitle)
        tag.setField(FieldKey.ARTIST, newArtist)
        tag.setField(FieldKey.ALBUM, newAlbum)
        val embedCover = coverBytes?.let { CoverArtNormalizer.normalize(it) }
        if (embedCover != null) {
            val (width, height) = CoverArtNormalizer.dimensions(embedCover)
            val artwork = ArtworkFactory.getNew().apply {
                mimeType = CoverArtNormalizer.mimeType(embedCover)
                pictureType = 3 // FRONT_COVER
                binaryData = embedCover
                if (width > 0) this.width = width
                if (height > 0) this.height = height
            }
            runCatching { tag.deleteArtworkField() }
            tag.setField(artwork)
        }
        audioFile.commit()

        // 同步媒体库字段，避免部分机型 MediaStore 仍显示旧标题/歌手/专辑。
        runCatching {
            val uri = Uri.parse(song.uri)
            if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.TITLE, newTitle)
                    put(MediaStore.Audio.Media.ARTIST, newArtist)
                    put(MediaStore.Audio.Media.ALBUM, newAlbum)
                }
                context.contentResolver.update(uri, values, null, null)
            }
        }
        if (embedCover != null) MusicRepository.rememberCover(song, embedCover)
        runCatching {
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf("audio/*"), null)
        }
        AppLogger.info(context, "AudioTagWriter", "已更新本地歌曲信息: ${song.filePath}")
    }
}
