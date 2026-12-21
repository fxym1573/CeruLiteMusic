package com.cerulite.music.player

import java.util.concurrent.ConcurrentHashMap

/**
 * 播放地址 -> QMC 解密密钥 的临时注册表。
 * PlaybackResolver 解析出带 ekey 的地址后注册；DecryptingDataSource 打开该地址时读取。
 * 仅内存态、随进程销毁，不持久化。
 */
internal object DecryptKeyRegistry {
    private val keys = ConcurrentHashMap<String, String>()
    // 解密算法格式：空/"qmc"=酷我/QQ QMC v2；"cenc"=汽水 ISO BMFF AES-128-CTR。
    private val formats = ConcurrentHashMap<String, String>()

    fun register(uri: String, ekey: String, format: String = "") {
        if (uri.isBlank() || ekey.isBlank()) return
        val n = normalize(uri)
        keys[n] = ekey
        formats[n] = format
    }

    fun forUri(uri: String): String? {
        val normalized = normalize(uri)
        keys[normalized]?.let { return it }
        return keys.entries.firstOrNull { normalize(it.key) == normalized }?.value
    }

    fun formatForUri(uri: String): String {
        val normalized = normalize(uri)
        formats[normalized]?.let { return it }
        return formats.entries.firstOrNull { normalize(it.key) == normalized }?.value.orEmpty()
    }

    fun unregister(uri: String) {
        val n = normalize(uri)
        keys.remove(n)
        formats.remove(n)
    }

    private fun normalize(uri: String): String = uri.substringBefore('#')
}
