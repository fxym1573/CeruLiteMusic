package com.cerulite.music.data.plugin.v3

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object V3ArtifactReader {
    suspend fun read(context: Context, code: String): PluginDescriptor = withContext(Dispatchers.Default) {
        val t0 = System.currentTimeMillis()
        val artifactJson = V3StaticArtifactReader.read(code)
        com.cerulite.music.util.AppLogger.verbose(context, "V3Timing", "  ├ 静态提取(manifest) +${System.currentTimeMillis() - t0}ms jsonLen=${artifactJson.length}")
        val descriptor = V3DescriptorProjector.project(artifactJson)
        // resources 用 indexOf 手工解析，避免 JSONObject 解析 1.5MB base64（HotSwan 下 20+ 秒）。
        val resources = V3StaticArtifactReader.readResourcesFast(code)
        com.cerulite.music.util.AppLogger.verbose(context, "V3Timing", "  └ descriptor 投影+resources 手工解析 +${System.currentTimeMillis() - t0}ms resources=${resources.keys}")
        descriptor.copy(resources = resources, resourceKeys = resources.keys.toList())
    }
}
