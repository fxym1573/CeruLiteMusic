package com.cerulite.music.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.request.ImageRequest

@Composable
fun AppIcon(
    name: String,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    contentDescription: String? = null,
) {
    val context = LocalContext.current
    val fileName = if (name.endsWith(".svg", ignoreCase = true)) name else "$name.svg"
    val request = ImageRequest.Builder(context)
        .data("file:///android_asset/icons/$fileName")
        .decoderFactory(SvgDecoder.Factory())
        .build()
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        colorFilter = tint?.let { ColorFilter.tint(it, BlendMode.SrcIn) },
        modifier = modifier,
    )
}
