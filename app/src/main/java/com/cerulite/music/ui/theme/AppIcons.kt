package com.cerulite.music.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 应用自定义图标：圆角描边垃圾桶（顶部提手 + 横盖 + 桶身三条竖线）
 * 以及上下双箭头排序图标。各处 Icon 传入 tint = Brand 以跟随当前主题色。
 */
object AppIcons {

    /** 上箭头在左、下箭头在右的排序图标。 */
    val Sort: ImageVector by lazy {
        ImageVector.Builder(
            name = "CeruSortArrows",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            val fill = SolidColor(Color(0xFF475765))

            // 左侧向上箭头
            path(fill = fill) {
                moveTo(7.0f, 3.2f)
                lineTo(11.2f, 8.0f)
                lineTo(8.2f, 8.0f)
                lineTo(8.2f, 14.5f)
                lineTo(5.8f, 14.5f)
                lineTo(5.8f, 8.0f)
                lineTo(2.8f, 8.0f)
                close()
            }

            // 右侧向下箭头
            path(fill = fill) {
                moveTo(15.0f, 20.8f)
                lineTo(10.8f, 16.0f)
                lineTo(13.8f, 16.0f)
                lineTo(13.8f, 9.5f)
                lineTo(16.2f, 9.5f)
                lineTo(16.2f, 16.0f)
                lineTo(19.2f, 16.0f)
                close()
            }
        }.build()
    }

    val Delete: ImageVector by lazy {
        ImageVector.Builder(
            name = "CeruRoundedDelete",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            val stroke = SolidColor(Color(0xFF475765))
            val width = 1.05f

            // 顶部提手（圆拱）
            path(
                stroke = stroke,
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Butt,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(9.07f, 2.6f)
                arcTo(3.22f, 3.22f, 0f, false, true, 14.93f, 2.6f)
            }

            // 横向桶盖（胶囊形）
            path(
                stroke = stroke,
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(3.83f, 3.0f)
                lineTo(20.17f, 3.0f)
                arcTo(1.28f, 1.28f, 0f, false, true, 20.17f, 5.56f)
                lineTo(3.83f, 5.56f)
                arcTo(1.28f, 1.28f, 0f, false, true, 3.83f, 3.0f)
                close()
            }

            // 桶身（底部大圆角）
            path(
                stroke = stroke,
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4.77f, 7.42f)
                quadTo(4.77f, 7.22f, 4.97f, 7.22f)
                lineTo(19.03f, 7.22f)
                quadTo(19.23f, 7.22f, 19.23f, 7.42f)
                lineTo(19.23f, 20.89f)
                arcTo(1.67f, 1.67f, 0f, false, true, 17.56f, 22.56f)
                lineTo(6.44f, 22.56f)
                arcTo(1.67f, 1.67f, 0f, false, true, 4.77f, 20.89f)
                close()
            }

            // 桶身三条竖线
            path(
                stroke = stroke,
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
            ) {
                moveTo(8.5f, 9.9f)
                lineTo(8.5f, 20.3f)
                moveTo(11.94f, 9.9f)
                lineTo(11.94f, 20.3f)
                moveTo(15.39f, 9.9f)
                lineTo(15.39f, 20.3f)
            }
        }.build()
    }

    /** 下一首播放：右下开口的圆弧箭头 + 中心播放三角（对齐样版）。 */
    val PlayNext: ImageVector by lazy {
        ImageVector.Builder(
            name = "CeruPlayNext",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            val stroke = SolidColor(Color(0xFF475765))
            val width = 1.55f
            path(
                stroke = stroke,
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(20.2f, 14.6f)
                arcTo(8.8f, 8.8f, 0f, true, false, 12.8f, 20.6f)
                lineTo(16.6f, 20.6f)
                lineTo(20.6f, 20.6f)
                lineTo(20.6f, 16.6f)
            }
            path(
                stroke = stroke,
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(9.9f, 9.0f)
                lineTo(15.0f, 12.0f)
                lineTo(9.9f, 15.0f)
                close()
            }
        }.build()
    }

    /** 修改信息及封面：细描边斜向铅笔 + 底部横线（对齐样版）。 */
    val EditInfo: ImageVector by lazy {
        ImageVector.Builder(
            name = "CeruEditInfo",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            val stroke = SolidColor(Color(0xFF475765))
            val width = 1.55f
            path(
                stroke = stroke,
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(3.6f, 19.2f)
                lineTo(5.1f, 15.7f)
                lineTo(16.0f, 4.8f)
                lineTo(19.4f, 8.2f)
                lineTo(8.5f, 19.2f)
                close()
            }
            path(
                stroke = stroke,
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
            ) {
                moveTo(13.9f, 6.9f)
                lineTo(17.3f, 10.3f)
                moveTo(4.0f, 21.8f)
                lineTo(20.5f, 21.8f)
            }
        }.build()
    }

    /** 分享本地文件：三个空心圆 + 三条连线（对齐样版）。 */
    val ShareFile: ImageVector by lazy {
        ImageVector.Builder(
            name = "CeruShareFile",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            val stroke = SolidColor(Color(0xFF475765))
            val width = 1.55f
            path(
                stroke = stroke,
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(8.6f, 10.9f)
                lineTo(15.5f, 6.6f)
                moveTo(17.6f, 8.0f)
                lineTo(17.6f, 16.0f)
                moveTo(8.6f, 13.1f)
                lineTo(15.5f, 17.4f)
            }
            path(
                stroke = stroke,
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(20.0f, 5.5f)
                arcTo(2.3f, 2.3f, 0f, false, true, 15.4f, 5.5f)
                arcTo(2.3f, 2.3f, 0f, false, true, 20.0f, 5.5f)
                moveTo(8.9f, 12.0f)
                arcTo(2.3f, 2.3f, 0f, false, true, 4.3f, 12.0f)
                arcTo(2.3f, 2.3f, 0f, false, true, 8.9f, 12.0f)
                moveTo(20.0f, 18.5f)
                arcTo(2.3f, 2.3f, 0f, false, true, 15.4f, 18.5f)
                arcTo(2.3f, 2.3f, 0f, false, true, 20.0f, 18.5f)
            }
        }.build()
    }
}
