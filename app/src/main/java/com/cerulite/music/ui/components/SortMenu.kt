package com.cerulite.music.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.data.SongSort
import com.cerulite.music.data.SongSortMode
import com.cerulite.music.ui.theme.AppIcons
import com.cerulite.music.ui.theme.Brand

private fun modeIcon(mode: SongSortMode): ImageVector = when (mode) {
    SongSortMode.DEFAULT -> Icons.Filled.FormatListBulleted
    SongSortMode.DATE_DESC -> Icons.Filled.ArrowDownward
    SongSortMode.DATE_ASC -> Icons.Filled.ArrowUpward
    SongSortMode.TITLE_ASC, SongSortMode.TITLE_DESC -> Icons.Filled.SortByAlpha
    SongSortMode.ARTIST_ASC, SongSortMode.ARTIST_DESC -> Icons.Filled.Person
}

/**
 * 可复用的歌曲排序菜单：点击触发按钮弹出底部弹窗选择排序方式。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SortMenu(
    sort: SongSort,
    onSortChange: (SongSort) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showSheet by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    IconButton(
        onClick = { showSheet = true },
        modifier = modifier,
    ) {
        Icon(
            AppIcons.Sort,
            contentDescription = "排序方式",
            tint = Brand,
        )
    }

    if (showSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    AppIcons.Sort,
                    contentDescription = null,
                    tint = Brand,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text("排序方式", fontSize = 18.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = colors.onSurface)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { showSheet = false }) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭", tint = colors.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(4.dp))
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(SongSort.ALL_MODES) { mode ->
                    val selected = sort.mode == mode
                    Surface(
                        color = if (selected) colors.surfaceVariant else androidx.compose.ui.graphics.Color.Transparent,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp)
                            .clickable {
                                onSortChange(SongSort(mode))
                                showSheet = false
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                modeIcon(mode),
                                contentDescription = null,
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(14.dp))
                            Text(mode.label, fontSize = 15.sp, color = colors.onSurface)
                            Spacer(Modifier.weight(1f))
                            if (selected) {
                                Text("✓", color = androidx.compose.ui.graphics.Color(0xFFE53935), fontSize = 20.sp)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
