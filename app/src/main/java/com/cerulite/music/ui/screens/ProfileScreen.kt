package com.cerulite.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Feedback
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cerulite.music.R
import com.cerulite.music.data.PlaybackHistoryStore
import com.cerulite.music.data.PlaylistStore
import com.cerulite.music.ui.MiniPlayerHeight
import com.cerulite.music.ui.components.AppUpdateDialog
import com.cerulite.music.ui.components.rememberSongs
import com.cerulite.music.ui.theme.AppTheme

private data class ProfileStat(val icon: ImageVector, val labelRes: Int, val count: Int, val color: Color)

private data class ProfileSetting(
    val icon: ImageVector,
    val titleRes: Int,
    val hintRes: Int,
    val iconColor: Color,
    val iconBg: Color,
    val hintText: String? = null,
)

@Composable
fun ProfileScreen(
    onOpenFavorites: () -> Unit,
    onOpenLocal: () -> Unit = {},
    onOpenPlaylists: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenBackup: () -> Unit = {},
    onOpenSourceConfig: () -> Unit = {},
    onOpenMoreSettings: () -> Unit = {},
    onOpenPersonalization: () -> Unit = {},
) {
    val context = LocalContext.current
    val songs = rememberSongs()
    val store = remember { PlaylistStore(context) }
    val playlists = remember(songs) { store.playlists() }
    val favoriteCount = remember(songs) { store.songs(PlaylistStore.FAVORITES_ID).size }
    val historyVersion by PlaybackHistoryStore.updated.observeAsState(0)
    val historyCount = remember(historyVersion) { PlaybackHistoryStore.entries(context).size }
    LaunchedEffect(Unit) { PlaybackHistoryStore.ensureLoaded(context) }
    val colors = MaterialTheme.colorScheme
    val palette = AppTheme.palette
    var showUpdateDialog by remember { mutableStateOf(false) }

    val statColors = palette.profileStatColors
    val settingColors = palette.profileSettingColors
    val stats = listOf(
        ProfileStat(Icons.Filled.Favorite, R.string.profile_stat_favorite, favoriteCount, statColors[0]),
        ProfileStat(Icons.Filled.MusicNote, R.string.profile_stat_local, songs.size, statColors[1]),
        ProfileStat(
            Icons.Filled.PlaylistPlay,
            R.string.profile_stat_playlists,
            playlists.count { it.id != PlaylistStore.FAVORITES_ID },
            statColors[2],
        ),
        ProfileStat(Icons.Filled.History, R.string.profile_history, historyCount, statColors[3]),
    )

    val settings = listOf(
        ProfileSetting(Icons.Filled.Tune, R.string.profile_source, R.string.profile_source_hint, settingColors[0].first, settingColors[0].second),
        ProfileSetting(Icons.Filled.CloudSync, R.string.profile_cloud, R.string.profile_cloud_hint, settingColors[1].first, settingColors[1].second),
        ProfileSetting(Icons.Filled.Storage, R.string.profile_backup, R.string.profile_backup_hint, settingColors[2].first, settingColors[2].second),
        ProfileSetting(Icons.Filled.Settings, R.string.profile_settings, R.string.profile_settings_hint, settingColors[3].first, settingColors[3].second),
    )

    val helps = listOf(
        ProfileSetting(Icons.Filled.Feedback, R.string.profile_feedback, R.string.profile_feedback_hint, settingColors[0].first, settingColors[0].second),
        ProfileSetting(Icons.Filled.HelpOutline, R.string.profile_faq, R.string.profile_faq_hint, settingColors[3].first, settingColors[3].second),
        ProfileSetting(
            Icons.Filled.Info, R.string.profile_about, R.string.profile_about_hint,
            settingColors[1].first, settingColors[1].second,
            hintText = "v${com.cerulite.music.BuildConfig.VERSION_NAME}",
        ),
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = MiniPlayerHeight),
    ) {
        Spacer(Modifier.height(16.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(palette.bannerGradient)),
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(palette.profileHeaderAvatar),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Person, contentDescription = null, tint = palette.profileHeaderAvatarIcon, modifier = Modifier.size(36.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = stringResource(R.string.profile_login),
                        color = palette.profileHeaderText,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = stringResource(R.string.profile_login_hint),
                        color = palette.profileHeaderSubText,
                        fontSize = 12.sp,
                    )
                    Text(
                        text = stringResource(R.string.profile_signature),
                        color = palette.profileHeaderSubText.copy(alpha = 0.88f),
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.profileHeaderText.copy(alpha = 0.12f))
                    .clickable(onClick = onOpenPersonalization)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Settings,
                    contentDescription = null,
                    tint = palette.profileHeaderText,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.profile_personalize), color = palette.profileHeaderText, fontSize = 11.sp)
            }
        }

        Spacer(Modifier.height(16.dp))
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                stats.forEachIndexed { index, stat ->
                    StatEntry(
                        stat = stat,
                        onClick = {
                            when (index) {
                                0 -> onOpenFavorites()
                                1 -> onOpenLocal()
                                2 -> onOpenPlaylists()
                                3 -> onOpenHistory()
                            }
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface),
        ) {
            Column(modifier = Modifier.padding(vertical = 6.dp)) {
                settings.forEachIndexed { index, setting ->
                    SettingEntry(
                        setting = setting,
                        onClick = {
                            when (index) {
                                0 -> onOpenSourceConfig()
                                2 -> onOpenBackup()
                                3 -> onOpenMoreSettings()
                            }
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface),
        ) {
            Column(modifier = Modifier.padding(vertical = 6.dp)) {
                helps.forEachIndexed { index, setting ->
                    SettingEntry(
                        setting = setting,
                        onClick = {
                            // 关于项（index 2）点击触发检查更新
                            if (index == 2) showUpdateDialog = true
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }

    if (showUpdateDialog) {
        AppUpdateDialog(onDismiss = { showUpdateDialog = false })
    }
}

@Composable
private fun StatEntry(stat: ProfileStat, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable { onClick() }.padding(vertical = 4.dp),
    ) {
        Icon(stat.icon, contentDescription = null, tint = stat.color, modifier = Modifier.size(34.dp))
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(stat.labelRes),
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stat.count.toString(),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettingEntry(setting: ProfileSetting, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(setting.iconBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(setting.icon, contentDescription = null, tint = setting.iconColor, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = stringResource(setting.titleRes),
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = setting.hintText ?: stringResource(setting.hintRes),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
