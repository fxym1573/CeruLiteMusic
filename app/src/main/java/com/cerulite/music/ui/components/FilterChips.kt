package com.cerulite.music.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.ui.theme.AppTheme

/**
 * 平台胶囊 —— 所有平台选择/筛选胶囊共用此组件。
 * 修改样式只需改这一处，所有平台胶囊同步生效。
 */
@Composable
fun PlatformChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showDropdown: Boolean = false,
    minWidth: androidx.compose.ui.unit.Dp = androidx.compose.ui.unit.Dp.Unspecified,
    textColor: Color? = null,
) {
    val colors = MaterialTheme.colorScheme
    val palette = AppTheme.palette
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (selected) palette.chipSelectedBg else colors.surfaceVariant,
        modifier = modifier
            .then(if (minWidth != androidx.compose.ui.unit.Dp.Unspecified) Modifier.widthIn(min = minWidth) else Modifier)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .then(if (minWidth != androidx.compose.ui.unit.Dp.Unspecified) Modifier.fillMaxWidth() else Modifier)
                .padding(horizontal = 6.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = label,
                color = textColor ?: if (selected) palette.chipSelectedText else colors.onSurfaceVariant,
                fontSize = 13.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
            if (showDropdown) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.Filled.ArrowDropDown,
                    contentDescription = null,
                    tint = if (selected) palette.chipSelectedText else colors.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * 分类胶囊 —— 所有歌单分类胶囊共用此组件。
 * 修改样式只需改这一处，所有分类胶囊同步生效。
 */
@Composable
fun CategoryChip(
    label: String,
    selected: Boolean,
    hot: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val palette = AppTheme.palette
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = if (selected) palette.chipSelectedBg else colors.surfaceVariant,
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = if (selected) palette.chipSelectedText else colors.onSurfaceVariant,
                fontSize = 13.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            if (hot) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.Filled.LocalFireDepartment,
                    contentDescription = null,
                    tint = if (selected) palette.chipSelectedText else palette.accent,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}
