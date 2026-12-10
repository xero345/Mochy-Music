// AlbumPageExtras.kt

package com.mochyy.mochymusic.ui.screens.album

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.player.styles.LocalStyleShowing
import com.mochyy.mochymusic.ui.player.styles.rememberLivePosition
import com.mochyy.mochymusic.ui.player.styles.rememberStyleLyrics
import com.mochyy.mochymusic.ui.player.styles.withLyricsOffset
import kotlinx.coroutines.launch
import java.io.File

// the album page's extras: the title as a logo or in a chosen font, the panel that sets it, and live lyrics sliding in from the side

/** what goes in the title's place, or null to keep the plain title */
fun albumTitleArt(title: String, look: AlbumLook?): (@Composable () -> Unit)? {
    if (look == null) return null
    return when (look.mode) {
        TitleMode.DEFAULT -> null
        TitleMode.FONT -> { { FontTitle(title, look) } }
        TitleMode.IMAGE -> look.imageFile?.let { path -> { PictureTitle(path, look.size) } }
    }
}

@Composable
private fun FontTitle(title: String, look: AlbumLook) {
    val font = look.titleFont
    Text(
        text = title,
        fontFamily = font.family,
        fontWeight = font.weight,
        fontSize = (34f * look.size).sp,
        lineHeight = (36f * look.size).sp,
        color = Color.White,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun PictureTitle(path: String, size: Float) {
    AsyncImage(
        model = File(path),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        alignment = Alignment.CenterStart,
        modifier = Modifier
            .fillMaxWidth()
            .height(84.dp * size),
    )
}

// ---- the customize panel ----------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumCustomizeSheet(albumId: String, title: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val looks by AlbumLooks.all.collectAsState()
    val look = looks[albumId] ?: AlbumLook()
    // every change shows on the page behind at once
    val apply: (AlbumLook) -> Unit = { AlbumLooks.set(context, albumId, it.takeIf { new -> new != AlbumLook() }) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            AlbumLooks.keepPicture(context, albumId, uri)?.let { path -> apply(look.copy(mode = TitleMode.IMAGE, imageFile = path)) }
        }
    }
    val pickPicture = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF161616),
        contentColor = Color.White,
    ) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(stringResource(R.string.album_customize_title), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(title, fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(16.dp))

            // what the title is: plain, lettered, or a picture
            Segmented(
                options = listOf(
                    stringResource(R.string.album_customize_default),
                    stringResource(R.string.album_customize_font),
                    stringResource(R.string.album_customize_image),
                ),
                selected = look.mode.ordinal,
                onSelect = { index ->
                    val mode = TitleMode.entries[index]
                    if (mode == TitleMode.IMAGE && look.imageFile == null) pickPicture() else apply(look.copy(mode = mode))
                },
            )
            Spacer(Modifier.height(14.dp))

            // a preview on the page's own dark ground
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black)
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                    .padding(16.dp),
            ) {
                val art = albumTitleArt(title, look)
                if (art != null) art() else Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(14.dp))

            when (look.mode) {
                TitleMode.FONT -> LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(TitleFont.entries.toList()) { font ->
                        val picked = font == look.titleFont
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = if (picked) 0.18f else 0.06f))
                                .border(1.dp, Color.White.copy(alpha = if (picked) 0.5f else 0.08f), RoundedCornerShape(12.dp))
                                .clickable { apply(look.copy(font = font.name)) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text("Aa", fontFamily = font.family, fontWeight = font.weight, fontSize = 22.sp)
                            Text(font.label, fontSize = 11.sp, color = Color.White.copy(alpha = 0.7f))
                        }
                    }
                }
                TitleMode.IMAGE -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(stringResource(R.string.album_customize_change), onClick = pickPicture)
                    PillButton(stringResource(R.string.album_customize_remove)) {
                        apply(look.copy(mode = TitleMode.DEFAULT, imageFile = null))
                    }
                }
                TitleMode.DEFAULT -> Unit
            }

            if (look.mode != TitleMode.DEFAULT) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.album_customize_size), fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("${(look.size * 100).toInt()}%", fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f))
                }
                Slider(
                    value = look.size,
                    onValueChange = { apply(look.copy(size = it)) },
                    valueRange = 0.5f..2f,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = Color.White.copy(alpha = 0.18f),
                    ),
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.album_customize_reset),
                    color = Color(0xFFFF6B6B),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { AlbumLooks.set(context, albumId, null) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
                Spacer(Modifier.weight(1f))
                PillButton(stringResource(R.string.album_customize_done), filled = true, onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(3.dp),
    ) {
        options.forEachIndexed { index, label ->
            val on = index == selected
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(vertical = 9.dp),
            ) {
                Text(label, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun PillButton(text: String, filled: Boolean = false, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (filled) Color.White else Color.White.copy(alpha = 0.1f))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 9.dp),
    ) {
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (filled) Color.Black else Color.White)
    }
}

// ---- the lyrics panel -------------------------------------------------------------------

/**
 * the playing song's lyrics sliding in from the right over the album page: the line being sung bright, the rest dim,
 * following along on its own; tapping a line jumps the song there
 */
@Composable
fun BoxScope.AlbumLyricsPanel(open: Boolean, onClose: () -> Unit) {
    AnimatedVisibility(
        visible = open,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(200)),
        modifier = Modifier.matchParentSize(),
    ) {
        // a tap on the dimmed page beside the panel closes it
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        )
    }
    AnimatedVisibility(
        visible = open,
        enter = slideInHorizontally(tween(320)) { it } + fadeIn(tween(200)),
        exit = slideOutHorizontally(tween(260)) { it } + fadeOut(tween(200)),
        modifier = Modifier.align(Alignment.CenterEnd),
    ) {
        val bars = WindowInsets.systemBars.asPaddingValues()
        Column(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(0.88f)
                .clip(RoundedCornerShape(topStart = 26.dp, bottomStart = 26.dp))
                .background(Color(0xF2121212))
                .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(topStart = 26.dp, bottomStart = 26.dp))
                // the panel takes its own taps, so they don't close it
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(top = bars.calculateTopPadding() + 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 20.dp)) {
                Text(stringResource(R.string.album_lyrics_panel), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.weight(1f))
                Icon(
                    painter = painterResource(R.drawable.close),
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onClose)
                        .padding(8.dp),
                )
            }
            // the lyrics clock only ticks while the panel is open
            CompositionLocalProvider(LocalStyleShowing provides { open }) {
                LiveLyricsList(bottom = bars.calculateBottomPadding())
            }
        }
    }
}

@Composable
private fun LiveLyricsList(bottom: androidx.compose.ui.unit.Dp) {
    val connection = LocalPlayerConnection.current
    val lyrics = rememberStyleLyrics(readings = true)
    val position = rememberLivePosition(animated = true).withLyricsOffset()
    val lines = lyrics.lines
    if (lines.isEmpty()) {
        Text(
            stringResource(R.string.album_lyrics_none),
            color = Color.White.copy(alpha = 0.5f),
            fontSize = 15.sp,
            modifier = Modifier.padding(20.dp),
        )
        return
    }
    // only changes when a new line starts, though the clock moves every frame
    val current by remember(lines, position) {
        derivedStateOf {
            val now = position.positionMs()
            lines.indexOfLast { it.time <= now }
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(current) {
        if (current >= 0) listState.animateScrollToItem((current - 1).coerceAtLeast(0))
    }
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = bottom + 200.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        itemsIndexed(lines, key = { index, line -> "${index}_${line.time}" }) { index, line ->
            val sung = index == current
            val alpha by animateFloatAsState(
                targetValue = when {
                    sung -> 1f
                    index < current -> 0.28f
                    else -> 0.42f
                },
                animationSpec = tween(300),
                label = "lyricLine",
            )
            Text(
                text = line.text,
                color = Color.White,
                fontSize = 24.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        this.alpha = alpha
                        // the sung line leans in a touch
                        val grow = if (sung) 1.02f else 1f
                        scaleX = grow
                        scaleY = grow
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                    }
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { connection?.player?.seekTo(line.time) },
            )
        }
    }
}
