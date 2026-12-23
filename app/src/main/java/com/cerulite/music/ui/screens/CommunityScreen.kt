package com.cerulite.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import com.cerulite.music.ui.theme.AppIcons
import com.cerulite.music.ui.theme.Brand
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import com.cerulite.music.ui.components.CapsuleTextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cerulite.music.data.CommunityPost
import com.cerulite.music.data.CommunityStore
import com.cerulite.music.data.Song
import com.cerulite.music.ui.components.rememberSongs
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommunityScreen(
    onBack: () -> Unit,
    onPlaySong: (Long) -> Unit,
) {
    val context = LocalContext.current
    val version by CommunityStore.updated.observeAsState(0)
    val posts = remember(version) { CommunityStore.posts(context) }
    val songs = rememberSongs()
    var tab by remember { mutableIntStateOf(0) }
    var showCreate by remember { mutableStateOf(false) }
    var selectedPostId by remember { mutableStateOf<String?>(null) }

    val visiblePosts = remember(posts, tab) {
        when (tab) {
            0 -> posts.sortedWith(
                compareByDescending<CommunityPost> { it.likeCount + it.comments.size }
                    .thenByDescending { it.createdAt },
            )
            1 -> posts.sortedByDescending { it.createdAt }
            else -> posts.filter { it.mine }.sortedByDescending { it.createdAt }
        }
    }
    val selectedPost = remember(posts, selectedPostId) {
        posts.firstOrNull { it.id == selectedPostId }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val columns = if (maxWidth >= 600.dp) 2 else 1
        val gridState = rememberLazyGridState()
        val showScrollToTop by remember {
            derivedStateOf { gridState.firstVisibleItemIndex > 0 }
        }
        val scope = rememberCoroutineScope()

        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("笔记", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${posts.size} 篇笔记 · 分享你正在听的、想说的",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = CommunityStore::refresh) {
                    Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                }
                Button(onClick = { showCreate = true }) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("发笔记")
                }
            }

            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                listOf("推荐", "最新", "我的").forEachIndexed { index, label ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (tab == index) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                else Color.Transparent,
                            )
                            .clickable { tab = index }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            fontSize = 14.sp,
                            fontWeight = if (tab == index) FontWeight.Bold else FontWeight.Medium,
                            color = if (tab == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f)) {
                if (visiblePosts.isEmpty()) {
                    CommunityEmptyState(onCreate = { showCreate = true })
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 12.dp,
                            end = 12.dp,
                            top = 12.dp,
                            bottom = 12.dp + com.cerulite.music.ui.MiniPlayerHeight,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(visiblePosts, key = { it.id }) { post ->
                            CommunityPostCard(
                                post = post,
                                singleColumn = columns == 1,
                                onOpen = { selectedPostId = post.id },
                                onLike = { CommunityStore.toggleLike(context, post.id) },
                                onPlaySong = { post.songId?.let(onPlaySong) },
                            )
                        }
                    }
                    if (showScrollToTop) {
                        FloatingActionButton(
                            onClick = { scope.launch { gridState.animateScrollToItem(0) } },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                            containerColor = MaterialTheme.colorScheme.primary,
                        ) {
                            Icon(Icons.Filled.ArrowUpward, contentDescription = "回到顶部")
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        CommunityCreateDialog(
            songs = songs,
            onDismiss = { showCreate = false },
            onPublish = { text, song ->
                CommunityStore.add(context, text, song)
                showCreate = false
                tab = 2
            },
        )
    }

    val post = selectedPost
    if (post != null) {
        CommunityDetailDialog(
            post = post,
            onDismiss = { selectedPostId = null },
            onLike = { CommunityStore.toggleLike(context, post.id) },
            onComment = { text -> CommunityStore.addComment(context, post.id, text) },
            onDelete = {
                CommunityStore.delete(context, post.id)
                selectedPostId = null
            },
            onPlaySong = { post.songId?.let(onPlaySong) },
        )
    }
}

@Composable
private fun CommunityEmptyState(onCreate: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(120.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFF7B61FF), Color(0xFF28C2A0)))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.MusicNote, contentDescription = null, tint = Color.White, modifier = Modifier.size(56.dp))
        }
        Spacer(Modifier.height(20.dp))
        Text("让喜欢的音乐，有个回响", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "还没有笔记，写下第一篇，分享你正在听的、想说的。",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onCreate) { Text("写下第一篇笔记") }
    }
}

@Composable
private fun CommunityAvatar(name: String, size: androidx.compose.ui.unit.Dp, color: Color) {
    Box(
        modifier = Modifier.size(size).clip(CircleShape).background(color),
        contentAlignment = Alignment.Center,
    ) {
        Text(name.take(1).uppercase(), color = Color.White, fontSize = (size.value / 2).sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CommunityPostCard(
    post: CommunityPost,
    singleColumn: Boolean,
    onOpen: () -> Unit,
    onLike: () -> Unit,
    onPlaySong: () -> Unit,
) {
    val coverColors = listOf(
        Color(0xFF7B61FF) to Color(0xFF42A5F5),
        Color(0xFFFF7043) to Color(0xFFFFB74D),
        Color(0xFF26A69A) to Color(0xFF80CBC4),
        Color(0xFFEC407A) to Color(0xFFAB47BC),
    )
    val pair = coverColors[(post.id.hashCode() and Int.MAX_VALUE) % coverColors.size]
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().clickable { onOpen() },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (singleColumn) 168.dp else 132.dp)
                .background(Brush.linearGradient(listOf(pair.first, pair.second)))
                .padding(16.dp),
        ) {
            if (post.songTitle != null) {
                Column(modifier = Modifier.align(Alignment.CenterStart)) {
                    Icon(Icons.Filled.MusicNote, contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(
                        post.songTitle.orEmpty(),
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        post.songArtist.orEmpty(),
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (post.songId != null) {
                    IconButton(onClick = onPlaySong, modifier = Modifier.align(Alignment.BottomEnd)) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "播放", tint = Color.White)
                    }
                }
            } else {
                Text(
                    post.text.ifBlank { "音乐笔记" },
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                post.text,
                fontSize = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CommunityAvatar(post.author, 26.dp, pair.first)
                Spacer(Modifier.width(8.dp))
                Text(post.author, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(formatRelativeTime(post.createdAt), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = onLike, modifier = Modifier.size(32.dp)) {
                    Icon(
                        if (post.liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = "点赞",
                        tint = if (post.liked) Color(0xFFFF5252) else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text("${post.likeCount}", fontSize = 11.sp)
                Spacer(Modifier.width(4.dp))
                Icon(Icons.AutoMirrored.Filled.Comment, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Text("${post.comments.size}", fontSize = 11.sp)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CommunityCreateDialog(
    songs: List<Song>,
    onDismiss: () -> Unit,
    onPublish: (String, Song?) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var attachedSong by remember { mutableStateOf<Song?>(null) }
    var showSongPicker by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("发笔记", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "关闭") }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= 1000) text = it },
                    placeholder = { Text("分享你正在听的、想说的…") },
                    modifier = Modifier.fillMaxWidth().height(180.dp),
                    maxLines = 10,
                )
                Text("${text.length}/1000", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.End))
                Spacer(Modifier.height(8.dp))
                attachedSong?.let { song ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth().clickable { attachedSong = null },
                    ) {
                        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Text("${song.title} - ${song.artist}", fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Icon(Icons.Filled.Close, contentDescription = "移除", modifier = Modifier.size(18.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                CapsuleTextButton(onClick = { showSongPicker = true }) { Text("添加歌曲") }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    CapsuleTextButton(onClick = onDismiss) { Text("取消") }
                    Button(onClick = { onPublish(text, attachedSong) }, enabled = text.isNotBlank()) { Text("发布") }
                }
            }
        }
    }

    if (showSongPicker) {
        AlertDialog(
            onDismissRequest = { showSongPicker = false },
            title = { Text("选择歌曲") },
            text = {
                LazyColumn(modifier = Modifier.height(320.dp)) {
                    items(songs, key = { it.id }) { song ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { attachedSong = song; showSongPicker = false }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(song.title, fontSize = 14.sp)
                                Text(song.artist, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { CapsuleTextButton(onClick = { showSongPicker = false }) { Text("关闭") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CommunityDetailDialog(
    post: CommunityPost,
    onDismiss: () -> Unit,
    onLike: () -> Unit,
    onComment: (String) -> Unit,
    onDelete: () -> Unit,
    onPlaySong: () -> Unit,
) {
    var commentText by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 620.dp)) {
                Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("笔记详情", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (post.mine) {
                        IconButton(onClick = onDelete) { Icon(AppIcons.Delete, contentDescription = "删除", tint = Brand) }
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "关闭") }
                }
                LazyColumn(modifier = Modifier.weight(1f).padding(horizontal = 16.dp)) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CommunityAvatar(post.author, 34.dp, Color(0xFF7B61FF))
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(post.author, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(formatRelativeTime(post.createdAt), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(post.text, fontSize = 15.sp)
                        Spacer(Modifier.height(12.dp))
                        if (post.songTitle != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth().clickable { onPlaySong() },
                            ) {
                                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.MusicNote, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(post.songTitle.orEmpty(), fontSize = 13.sp)
                                        Text(post.songArtist.orEmpty(), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (post.songId != null) Icon(Icons.Filled.PlayArrow, contentDescription = "播放")
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${post.likeCount} 赞", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(16.dp))
                            Text("${post.comments.size} 条评论", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(16.dp))
                        HorizontalDivider()
                    }
                    items(post.comments, key = { it.id }) { comment ->
                        Row(modifier = Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.Top) {
                            CommunityAvatar(comment.author, 30.dp, Color(0xFF26A69A))
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(comment.author, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(4.dp))
                                Text(comment.text, fontSize = 14.sp)
                            }
                        }
                    }
                }
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = commentText,
                        onValueChange = { commentText = it },
                        placeholder = { Text("写评论…") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(onClick = onLike) {
                        Icon(
                            if (post.liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = "点赞",
                            tint = if (post.liked) Color(0xFFFF5252) else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = {
                            if (commentText.isNotBlank()) {
                                onComment(commentText)
                                commentText = ""
                            }
                        },
                        enabled = commentText.isNotBlank(),
                    ) { Text("发送") }
                }
            }
        }
    }
}

private fun formatRelativeTime(timestamp: Long): String {
    val diff = System.currentTimeMillis() - timestamp
    return when {
        diff < 60_000L -> "刚刚"
        diff < 3_600_000L -> "${diff / 60_000L}分钟前"
        diff < 86_400_000L -> "${diff / 3_600_000L}小时前"
        else -> "${diff / 86_400_000L}天前"
    }
}
