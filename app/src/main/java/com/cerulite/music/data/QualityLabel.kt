package com.cerulite.music.data

object QualityLabel {
    fun of(value: String?): String = when (value?.lowercase()) {
        "32k" -> "低音质"
        "64k" -> "普通"
        "128k" -> "标准"
        "192k" -> "较高"
        "256k" -> "高音质"
        "320k" -> "超高"
        "flac" -> "无损"
        "flac24bit" -> "24bit无损"
        "hires" -> "Hi-Res"
        "atmos" -> "全景声"
        "atmos_plus" -> "全景声+"
        "master" -> "母带"
        else -> value.orEmpty()
    }
}
