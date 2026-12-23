package com.cerulite.music.util

/**
 * 统一格式化界面上显示的文件路径：去掉 /storage/emulated/0（含 0）及 /sdcard 这段公共前缀，
 * 仅保留相对内部存储的路径；根目录时显示「内部存储」。
 * 仅用于展示，不参与文件读写。
 */
fun displayStoragePath(path: String): String {
    val trimmed = path.trim().trimEnd('/')
    if (trimmed.isEmpty()) return "内部存储"
    val emulated = Regex("^/storage/emulated/\\d+").find(trimmed)
    val relative = when {
        emulated != null -> trimmed.substring(emulated.range.last + 1)
        trimmed == "/sdcard" || trimmed.startsWith("/sdcard/") -> trimmed.removePrefix("/sdcard")
        else -> trimmed
    }
    return relative.trimStart('/').ifBlank { "内部存储" }
}
