// ImmersivePlayerStyle.kt

package com.mochyy.mochymusic.ui.player.styles

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.collectLatest

// ---- Immersive ---------------------------------------------------------------------------
//
// the immersive player: the cover fills the whole screen and slowly drifts, the song's synced words
// sit over it, the title and the play buttons rest on a dark fade at the bottom.
// phase 1 of the immersive player: only the still cover moves for now; the music video and the
// animated cover come in later phases as extra layers under the same fade

/** how long one slow zoom in (and back out) of the cover takes */
private const val DriftPeriodMs = 24_000f
/** how far the cover zooms in at the top of its drift */
private const val DriftZoom = 0.10f

@Composable
internal fun ImmersivePlayerStyle(actions: StyleActions, modifier: Modifier, preview: Boolean) {
    val tones = rememberStyleTones()
    val track = rememberStyleTrack()
    val r = rememberResponsive()
    val position = rememberLivePosition(animated = !preview)
    val lyrics = rememberStyleLyrics(readings = !preview)
    val carousel = rememberStyleCarousel(preview)
    val drift = rememberCoverDrift(running = !preview)

    StyleFrame(
        preview = preview,
        modifier = modifier,
        tones = tones,
        background = {
            // each song's cover fills the screen and crossfades along the row as songs are swiped
            com.mochyy.mochymusic.ui.player.CarouselCrossfade(
                carousel = carousel,
                fallbackUrl = track.artwork,
                modifier = Modifier.fillMaxSize(),
            ) { url ->
                AsyncImage(
                    model = url,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        // read only while drawing, so the drift never recomposes the style
                        .graphicsLayer {
                            val zoom = 1f + DriftZoom * drift()
                            scaleX = zoom
                            scaleY = zoom
                        },
                )
            }
            ImmersiveShade()
        },
    ) { landscape, menuOpen, setMenuOpen ->
        val insets = styleInsets(landscape)
        val circle = r.dp(0.078f, 28.dp, 40.dp)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val lyricHeight = if (landscape) maxHeight * 0.5f else maxHeight * 0.42f
            // the synced words in the middle, each song keeping its own as it rides the row
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(start = 24.dp + insets.start, end = 24.dp + insets.end)
                    .fillMaxWidth()
                    .height(lyricHeight),
            ) {
                StyleSongs(carousel, track, lyrics) { song, slotModifier ->
                    Box(Modifier.fillMaxSize().then(slotModifier)) {
                        if (song.lines.isNotEmpty()) {
                            ExpressiveLyrics(
                                lines = song.lines,
                                position = position.withLyricsOffset(),
                                color = tones.ink,
                                baseSize = if (landscape) r.sp(0.08f, 24f, 40f) else r.sp(0.09f, 28f, 44f),
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
            ImmersiveTitle(
                carousel = carousel,
                track = track,
                tones = tones,
                r = r,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(
                        start = 24.dp + insets.start,
                        end = 24.dp + insets.end,
                        bottom = insets.bottom + 36.dp + circle + 24.dp,
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = insets.bottom + 36.dp),
            ) {
                TransportCircles(tones = tones, size = circle)
            }
            StyleMenu(
                open = menuOpen, onOpenChange = setMenuOpen, tones = tones, actions = actions,
                atBottom = false,
                end = 22.dp + insets.end, edge = insets.top + 20.dp,
                buttonSize = circle,
                queue = true,
            )
        }
    }
}

/** the title and artist over the bottom fade, riding the row of songs */
@Composable
private fun ImmersiveTitle(
    carousel: com.mochyy.mochymusic.ui.player.SongCarousel?,
    track: StyleTrack,
    tones: StyleTones,
    r: Responsive,
    modifier: Modifier,
) {
    Box(modifier.fillMaxWidth()) {
        StyleSongs(carousel, track, StyleLyrics(null, emptyList())) { song, slotModifier ->
            Column(slotModifier) {
                Text(
                    text = song.track.title,
                    color = tones.ink,
                    fontSize = r.sp(0.064f, 22f, 30f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = song.track.artist,
                    color = tones.inkSoft,
                    fontSize = r.sp(0.042f, 14f, 18f),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** darkens the cover at the top and bottom so the menu, words, title and buttons always read, whatever the picture */
@Composable
private fun BoxScope.ImmersiveShade() {
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.45f),
                    0.22f to Color.Black.copy(alpha = 0.15f),
                    0.5f to Color.Black.copy(alpha = 0.25f),
                    0.75f to Color.Black.copy(alpha = 0.6f),
                    1f to Color.Black.copy(alpha = 0.85f),
                )
            )
    )
}

/**
 * the cover's slow drift, 0 to 1 and back, read inside draw blocks only.
 * it rests while the player is folded into the mini player or covered by a page, so it costs nothing then
 */
@Composable
private fun rememberCoverDrift(running: Boolean): () -> Float {
    val drift = remember { mutableFloatStateOf(0f) }
    val showing = rememberStyleShowing()
    LaunchedEffect(running, showing) {
        if (!running) return@LaunchedEffect
        snapshotFlow { showing() }.collectLatest { shown ->
            if (!shown) return@collectLatest
            while (true) {
                androidx.compose.animation.core.withInfiniteAnimationFrameNanos { nanos ->
                    // the frame clock in whole ms, wrapped before it becomes a float so it never loses precision
                    val phase = ((nanos / 1_000_000L) % DriftPeriodMs.toLong()) / DriftPeriodMs
                    // a smooth swell in and out: 0 at the start, 1 halfway, 0 again at the end
                    drift.floatValue = (1f - kotlin.math.cos(phase * 2f * Math.PI.toFloat())) / 2f
                }
            }
        }
    }
    return remember { { drift.floatValue } }
}
