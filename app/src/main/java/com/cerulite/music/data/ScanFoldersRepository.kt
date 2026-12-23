package com.cerulite.music.data

import android.content.Context
import java.io.File

object ScanFoldersRepository {
    private const val PREFS_NAME = "scan_folders"
    private const val KEY_FOLDERS = "folders"

    fun load(context: Context): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return runCatching {
            prefs.getStringSet(KEY_FOLDERS, emptySet()) ?: emptySet()
        }.getOrElse {
            // 兼容旧版误写成普通字符串的扫描目录数据
            prefs.edit().remove(KEY_FOLDERS).apply()
            emptySet()
        }
    }

    fun save(context: Context, folders: Set<String>) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_FOLDERS, folders)
            .apply()
    }

    /** 存储扫描目录的绝对路径。应用持有「所有文件访问权限」，直接按路径扫描，不依赖 SAF 授权。 */
    fun add(context: Context, path: String) {
        val normalized = path.trim().takeIf { it.isNotBlank() } ?: return
        save(context, load(context) + normalized)
    }

    fun remove(context: Context, path: String) {
        save(context, load(context) - path)
    }

    /** 兼容旧数据：历史上这里存过 SAF tree Uri，尽力转成绝对路径；转不了则丢弃。 */
    fun loadPaths(context: Context): Set<String> =
        load(context).mapNotNull { stored ->
            when {
                stored.startsWith("/") && File(stored).exists() -> stored
                stored.startsWith("content://") -> uriToLegacyPath(stored)
                else -> null
            }
        }.toSet()

    private fun uriToLegacyPath(uriString: String): String? {
        val marker = "/tree/"
        val idx = uriString.indexOf(marker)
        if (idx < 0) return null
        val docId = android.net.Uri.decode(uriString.substring(idx + marker.length).substringBefore(':'))
        val decoded = docId.replace(':', '/')
        return if (decoded.startsWith("/")) decoded else "/storage/emulated/0/$decoded"
    }
}
