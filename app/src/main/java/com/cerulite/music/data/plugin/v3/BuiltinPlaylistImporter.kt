package com.cerulite.music.data.plugin.v3

import android.content.Context
import com.cerulite.music.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 内置平台歌单导入器（兜底）。
 *
 * 当已安装启用的音源插件没有提供 importers 时，宿主用本导入器提供
 * 网易云/酷狗/QQ/酷我 4 个平台的歌单链接导入能力；插件提供 importers 时优先使用插件。
 * 源码打包在 assets/js/playlist_importer_builtin.js，走标准 V3 沙箱契约。
 */
object BuiltinPlaylistImporter {
    const val PLUGIN_ID = "builtin-playlist-importer"
    private const val ASSET_PATH = "js/playlist_importer_builtin.js"
    private const val TAG = "BuiltinPlaylistImporter"

    private var cachedCode: String? = null

    private fun code(context: Context): String = cachedCode ?: context.assets.open(ASSET_PATH)
        .bufferedReader(Charsets.UTF_8).use { it.readText() }
        .also { cachedCode = it }

    fun descriptor(context: Context): PluginDescriptor? = runCatching {
        V3DescriptorProjector.project(V3StaticArtifactReader.readMetadata(code(context)))
    }.onFailure { error ->
        AppLogger.error(context, TAG, "读取内置歌单导入器描述失败", error)
    }.getOrNull()

    suspend fun activate(context: Context): V3Sandbox {
        V3SandboxManager.get(PLUGIN_ID)?.let { return it }
        V3SandboxManager.initialize(context)
        return V3SandboxManager.ensureActivated(PLUGIN_ID) {
            val source = withContext(Dispatchers.IO) { code(context) }
            val descriptor = V3ArtifactReader.read(context, source)
            V3SandboxManager.activate(descriptor, source)
        }
    }
}
