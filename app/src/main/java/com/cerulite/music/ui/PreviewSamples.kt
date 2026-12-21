package com.cerulite.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.cerulite.music.ui.screens.DiscoverScreen
import com.cerulite.music.ui.screens.LibraryScreen
import com.cerulite.music.ui.screens.PlaylistsScreen
import com.cerulite.music.ui.screens.ProfileScreen
import com.cerulite.music.ui.screens.SearchScreen
import com.cerulite.music.ui.theme.CeruLiteTheme

@Preview(name = "发现", showBackground = true)
@Composable
private fun DiscoverPreview() {
    CeruLiteTheme {
        DiscoverScreen(
            onSearchClick = { _ -> },
            onViewAllPlaylists = {},
            onPlaylistClick = {},
            onPlayAll = { _, _ -> },
            onPlayOne = {},
            onSongMoreClick = {},
        )
    }
}

@Preview(name = "发现-夜间", showBackground = true)
@Composable
private fun DiscoverDarkPreview() {
    CeruLiteTheme(darkTheme = true) {
        DiscoverScreen(
            onSearchClick = { _ -> },
            onViewAllPlaylists = {},
            onPlaylistClick = {},
            onPlayAll = { _, _ -> },
            onPlayOne = {},
            onSongMoreClick = {},
        )
    }
}

@Preview(name = "歌单", showBackground = true)
@Composable
private fun PlaylistsPreview() {
    CeruLiteTheme {
        PlaylistsScreen(
            initialPlaylistId = null,
            onPlaylistOpened = {},
            onPlayAll = { _, _ -> },
            onPlayOne = {},
            onSongMoreClick = {},
        )
    }
}

@Preview(name = "本地", showBackground = true)
@Composable
private fun LibraryPreview() {
    CeruLiteTheme {
        LibraryScreen(
            onPlayAll = { _, _ -> },
            onPlayOne = {},
            onSongMoreClick = {},
        )
    }
}

@Preview(name = "搜索", showBackground = true)
@Composable
private fun SearchPreview() {
    CeruLiteTheme {
        SearchScreen(
            onBack = {},
            onPlayAll = { _, _ -> },
            onPlayOne = {},
            onSongMoreClick = {},
        )
    }
}

@Preview(name = "我的", showBackground = true)
@Composable
private fun ProfilePreview() {
    CeruLiteTheme {
        ProfileScreen(onOpenFavorites = {})
    }
}

@Preview(name = "我的-夜间", showBackground = true)
@Composable
private fun ProfileDarkPreview() {
    CeruLiteTheme(darkTheme = true) {
        ProfileScreen(onOpenFavorites = {})
    }
}
