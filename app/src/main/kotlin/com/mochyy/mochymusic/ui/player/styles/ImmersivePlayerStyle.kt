// ImmersivePlayerStyle.kt

package com.mochyy.mochymusic.ui.player.styles

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import coil3.compose.AsyncImage
import com.mochyy.mochymusic.LocalAppContentObscured
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.ui.component.glassRoot
import com.mochyy.mochymusic.constants.CanvasThumbnailAnimationKey
import com.mochyy.mochymusic.constants.DisableVideoAutoplayKey
import com.mochyy.mochymusic.constants.ImmersiveCoverMotionKey
import com.mochyy.mochymusic.constants.ImmersiveMotionMediaKey
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.link.isLowRamDevice
import com.mochyy.mochymusic.ui.player.CanvasArtworkPlayer
import com.mochyy.mochymusic.ui.player.PlayerProgressSlider
import com.mochyy.mochymusic.ui.player.SongCarousel
import com.mochyy.mochymusic.ui.player.YouTubeVideoBackground
import com.mochyy.mochymusic.ui.player.flagship.AnimatedPlayGlyph
import com.mochyy.mochymusic.ui.player.flagship.AnimatedSkipGlyph
import com.mochyy.mochymusic.ui.player.flagship.SkipCycleState
import com.mochyy.mochymusic.ui.player.rememberSongVideoLookup
import com.mochyy.mochymusic.utils.rememberDataSaverActive
import com.mochyy.mochymusic.utils.rememberPreference
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

// ---- Immersive ---------------------------------------------------------------------------
//
// the immersive player, from the back to the front:
//   1. the still cover across the whole screen, slowly drifting, crossfading along the row of songs
//   2. the song's music video (kept in step with the song) or else its animated cover, fading in over it once it plays
//   3. a dark fade so the words always read, deeper while a busy video plays
//   4. the synced words in the middle, the title, the seek bar and a pill of glassy buttons at the bottom
// pausing sinks the picture back a little; pressing a glass button squishes it with a small tick

/** how long one slow zoom in (and back out) of the still cover takes */
private const val DriftPeriodMs = 24_000L
/** how far the still cover zooms in at the top of its drift */
private const val DriftZoom = 0.10f
/** how long the video or animated cover takes to fade in over the still cover once its first frame is up */
private const val MotionFadeMs = 700
/** how far the picture sinks back while paused */
private const val PausedShrink = 0.05f

@Composable
internal fun ImmersivePlayerStyle(actions: StyleActions, modifier: Modifier, preview: Boolean) {
    val tones = rememberStyleTones()
    val track = rememberStyleTrack()
    val r = rememberResponsive()
    val position = rememberLivePosition(animated = !preview)
    val lyrics = rememberStyleLyrics(readings = !preview)
    val carousel = rememberStyleCarousel(preview)
    // the two heavier parts each have a switch in the ••• menu; a low ram phone starts with both off
    val context = LocalContext.current
    val lowRam = remember(context) { context.isLowRamDevice() }
    val (motionMedia, setMotionMedia) = rememberPreference(ImmersiveMotionMediaKey, defaultValue = !lowRam)
    val (coverMotion, setCoverMotion) = rememberPreference(ImmersiveCoverMotionKey, defaultValue = !lowRam)
    val drift = rememberCoverDrift(running = !preview && coverMotion)
    // real liquid glass (live blur, and the lens on android 13+) unless blur is off in settings, a module look wants none, or the phone is low on memory
    val (blurOff) = rememberPreference(com.mochyy.mochymusic.constants.DisableBlurKey, defaultValue = false)
    val (glassOn, setGlassOn) = rememberPreference(com.mochyy.mochymusic.constants.ImmersiveRealGlassKey, defaultValue = !lowRam)
    val realGlass = !preview && glassOn && !lowRam && !blurOff && !com.mochyy.mochymusic.ui.theme.LookTheme.noBlur &&
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
    val glassState = remember { com.mochyy.mochymusic.ui.component.GlassState() }
    val currentRealGlass by androidx.compose.runtime.rememberUpdatedState(realGlass)
    val showing = rememberStyleShowing()
    // a boolean that only flips when the player opens or closes, so reading it here doesn't recompose every frame of the slide
    val shown by remember(showing) { derivedStateOf { showing() } }

    val connection = LocalPlayerConnection.current
    val playing = connection?.isPlaying?.collectAsState()?.value ?: true
    // 1 while paused, 0 while playing: the picture sinks back and dims a little when the music stops
    val paused by animateFloatAsState(
        targetValue = if (playing || preview || !coverMotion) 0f else 1f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow),
        label = "immersivePaused",
    )
    // set by the moving layer while a video or animated cover is up, so the fade over it can deepen
    var motionUp by remember { mutableStateOf(false) }
    val hasWords = lyrics.lines.isNotEmpty()

    StyleFrame(
        preview = preview,
        modifier = modifier,
        tones = tones,
        background = {
          // everything behind the controls is recorded once per frame, so the glass can show it blurred and bent
          Box(Modifier.fillMaxSize().glassRoot(glassState, isActive = { currentRealGlass && showing() })) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val sink = 1f - PausedShrink * paused
                        scaleX = sink
                        scaleY = sink
                    },
            ) {
                // 1. each song's still cover fills the screen and crossfades along the row as songs are swiped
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
                // 2. the music video or animated cover, when the song has one
                if (!preview && motionMedia) {
                    ImmersiveMotion(carousel = carousel, onUpChange = { motionUp = it })
                }
            }
            // 3. the fade that keeps everything over the picture readable
            ImmersiveShade(deep = motionUp && motionMedia, words = hasWords, paused = { paused })
          }
        },
    ) { landscape, menuOpen, setMenuOpen ->
        val insets = styleInsets(landscape)
        val circle = r.dp(0.078f, 28.dp, 40.dp)
        // 4. top to bottom in one column, so the words never run under the title or buttons on a short screen
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = insets.start,
                    end = insets.end,
                    top = insets.top + 20.dp + circle + 12.dp,
                    bottom = insets.bottom + 20.dp,
                ),
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 24.dp)
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                StyleSongs(carousel, track, lyrics) { song, slotModifier ->
                    Box(Modifier.fillMaxSize().then(slotModifier)) {
                        if (song.lines.isNotEmpty()) {
                            ExpressiveLyrics(
                                lines = song.lines,
                                position = position.withLyricsOffset(),
                                color = tones.ink,
                                baseSize = if (landscape) r.sp(0.07f, 22f, 36f) else r.sp(0.088f, 26f, 42f),
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            ImmersiveTitle(
                carousel = carousel,
                track = track,
                tones = tones,
                r = r,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            if (!preview) {
                Spacer(Modifier.height(4.dp))
                PlayerProgressSlider(
                    active = shown,
                    horizontalPadding = 24.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Spacer(Modifier.height(16.dp))
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                GlassTransport(size = r.dp(0.15f, 52.dp, 68.dp), enabled = !preview, glass = glassState.takeIf { realGlass })
            }
        }
        StyleMenu(
            open = menuOpen, onOpenChange = setMenuOpen, tones = tones, actions = actions,
            atBottom = false,
            end = 22.dp + insets.end, edge = insets.top + 20.dp,
            buttonSize = circle,
            queue = true,
            extras = if (preview) emptyList() else listOf(
                StyleMenuExtra(
                    label = stringResource(R.string.immersive_motion_media),
                    icon = R.drawable.slow_motion_video,
                    active = motionMedia,
                    keepsOpen = true,
                ) { setMotionMedia(!motionMedia) },
                StyleMenuExtra(
                    label = stringResource(R.string.immersive_real_glass),
                    icon = R.drawable.glass_drop,
                    active = glassOn,
                    keepsOpen = true,
                ) { setGlassOn(!glassOn) },
                StyleMenuExtra(
                    label = stringResource(R.string.immersive_cover_motion),
                    icon = R.drawable.speed,
                    active = coverMotion,
                    keepsOpen = true,
                ) { setCoverMotion(!coverMotion) },
            ),
        )
    }
}

// ---- the moving layer --------------------------------------------------------------------

/** what the moving layer plays for the song right now */
private sealed interface ImmersivePick {
    data class Video(val video: com.mochyy.mochymusic.ui.player.SongVideo) : ImmersivePick
    data class Clip(val url: String) : ImmersivePick
}

/**
 * the song's music video, or else its animated cover, over the still cover.
 * the video comes from the same lookup and the same in-step player as the rest of mochy, so it stays on the song's beat;
 * it shows unless data saver or "don't autoplay videos" is on, and the animated cover follows its own settings.
 * it only exists while the player can be seen, so nothing decodes under the mini player
 */
@Composable
private fun BoxScope.ImmersiveMotion(carousel: SongCarousel?, onUpChange: (Boolean) -> Unit) {
    val showing = rememberStyleShowing()
    val obscured = LocalAppContentObscured.current
    val shown by remember(showing) { derivedStateOf { showing() && !obscured.value } }
    val connection = LocalPlayerConnection.current
    if (!shown || connection == null) {
        LaunchedEffect(Unit) { onUpChange(false) }
        return
    }
    val track by connection.uiState.trackInfo.collectAsState()
    val metadata by connection.mediaMetadata.collectAsState()
    val songMetadata = metadata?.takeIf { it.id == track.mediaId }
    val dataSaving = rememberDataSaverActive()
    val videoAutoplayOff by rememberPreference(DisableVideoAutoplayKey, defaultValue = false)
    val animatedCovers by rememberPreference(CanvasThumbnailAnimationKey, defaultValue = true)

    val video = rememberSongVideoLookup(
        mediaId = track.mediaId,
        title = track.title,
        artist = track.artist,
        isVideoSong = songMetadata?.isVideoSong == true,
        enabled = !dataSaving && !videoAutoplayOff,
    )
    val animated = rememberAnimatedCover(
        mediaId = track.mediaId,
        title = track.title,
        artist = track.artist,
        durationSec = songMetadata?.duration?.takeIf { it > 0 },
        enabled = animatedCovers && !dataSaving,
    )
    // the video first; while it's still being looked for nothing shows, so the animated cover never flashes in before it
    val pick: ImmersivePick? = when {
        video.video != null -> ImmersivePick.Video(video.video)
        video.searching -> null
        animated.url != null -> ImmersivePick.Clip(animated.url)
        else -> null
    }
    val playing by connection.isPlaying.collectAsState()
    val mediaId = track.mediaId
    // a new song starts hidden until its own first frame is up
    var ready by remember(mediaId, pick) { mutableStateOf(false) }
    val fade by animateFloatAsState(if (ready && pick != null) 1f else 0f, tween(MotionFadeMs), label = "immersiveMotion")
    LaunchedEffect(ready, pick) { onUpChange(ready && pick != null) }
    if (pick == null) return

    val inner = Modifier
        .matchParentSize()
        .graphicsLayer {
            // fades out as the finger drags the song away, the next song's still cover crossfading in under it
            val offset = carousel?.offsetOfSong(mediaId)
            val leaving = if (carousel == null) 1f else if (offset == null) 0f else (1f - abs(offset)).coerceIn(0f, 1f)
            alpha = fade * leaving
        }
    when (pick) {
        is ImmersivePick.Video -> YouTubeVideoBackground(
            video = pick.video,
            isPlaying = playing,
            glassState = null,
            onShowingChange = { ready = it },
            modifier = inner,
        )
        is ImmersivePick.Clip -> CanvasArtworkPlayer(
            primaryUrl = pick.url,
            fallbackUrl = null,
            isPlaying = true,
            onReadyChange = { ready = it },
            modifier = inner,
        )
    }
}

// ---- words and title ---------------------------------------------------------------------

/** the title and artist, riding the row of songs */
@Composable
private fun ImmersiveTitle(
    carousel: SongCarousel?,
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
                    fontSize = r.sp(0.06f, 20f, 28f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = song.track.artist,
                    color = tones.inkSoft,
                    fontSize = r.sp(0.04f, 14f, 18f),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * darkens the picture so the menu, words, title and buttons always read, whatever's behind them.
 * it deepens a little behind the words while a video plays (moving pictures are busier than a still cover) and while paused
 */
@Composable
private fun BoxScope.ImmersiveShade(deep: Boolean, words: Boolean, paused: () -> Float) {
    val middle by animateFloatAsState(
        targetValue = when {
            words && deep -> 0.45f
            words -> 0.32f
            deep -> 0.2f
            else -> 0.12f
        },
        animationSpec = tween(600),
        label = "immersiveShade",
    )
    Box(
        Modifier
            .matchParentSize()
            .drawBehind {
                drawRect(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.5f),
                        0.2f to Color.Black.copy(alpha = middle * 0.6f),
                        0.45f to Color.Black.copy(alpha = middle),
                        0.7f to Color.Black.copy(alpha = 0.6f),
                        1f to Color.Black.copy(alpha = 0.88f),
                    )
                )
                // paused, the whole picture dims a touch more
                drawRect(Color.Black.copy(alpha = 0.22f * paused()))
            },
    )
}

// ---- glass controls ----------------------------------------------------------------------

/** previous, play or pause, and next, as glass circles in a glass pill */
@Composable
private fun GlassTransport(size: Dp, enabled: Boolean, glass: com.mochyy.mochymusic.ui.component.GlassState?) {
    if (com.mochyy.mochymusic.ui.utils.isTvLayout()) return
    val connection = LocalPlayerConnection.current
    val transport = connection?.uiState?.transportState?.collectAsState()?.value
    val scope = rememberCoroutineScope()
    val previous = remember { SkipCycleState() }
    val next = remember { SkipCycleState() }
    val small = size * 0.78f
    LiquidGlass(glass = glass, shape = RoundedCornerShape(percent = 50), corner = size, strength = 0.7f) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        GlassButton(
            size = small,
            glass = glass,
            enabled = enabled && transport?.canSkipPrevious == true,
            onClick = {
                scope.launch { previous.step() }
                connection?.seekToPrevious()
            },
        ) { tint -> AnimatedSkipGlyph(cycle = previous, backwards = true, color = tint, width = small * 0.44f) }
        GlassButton(
            size = size,
            glass = glass,
            enabled = enabled && connection != null,
            emphasis = true,
            onClick = {
                val live = connection ?: return@GlassButton
                if (transport?.playbackState == Player.STATE_ENDED) {
                    live.player.seekTo(0, 0)
                    live.player.playWhenReady = true
                } else {
                    live.togglePlayPause()
                }
            },
        ) { tint -> AnimatedPlayGlyph(playing = transport?.isPlaying == true, color = tint, height = size * 0.4f) }
        GlassButton(
            size = small,
            glass = glass,
            enabled = enabled && transport?.canSkipNext == true,
            onClick = {
                scope.launch { next.step() }
                connection?.seekToNext()
            },
        ) { tint -> AnimatedSkipGlyph(cycle = next, backwards = false, color = tint, width = small * 0.44f) }
    }
    }
}

/** one glass circle: it squishes under the finger with a springy bounce back and a small tick */
@Composable
private fun GlassButton(
    size: Dp,
    glass: com.mochyy.mochymusic.ui.component.GlassState?,
    enabled: Boolean,
    onClick: () -> Unit,
    emphasis: Boolean = false,
    glyph: @Composable (tint: Color) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    val squish by animateFloatAsState(
        targetValue = if (pressed) 0.86f else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = 700f),
        label = "glassSquish",
    )
    val tint = Color.White.copy(alpha = if (enabled) 1f else 0.35f)
    LiquidGlass(
        glass = glass,
        shape = CircleShape,
        corner = size / 2,
        strength = if (emphasis) 1f else 0.45f,
        modifier = Modifier
            .size(size)
            .graphicsLayer {
                scaleX = squish
                // a touch wider than tall while pressed, like a drop of liquid pushed down
                scaleY = squish * (if (pressed) 0.97f else 1f)
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
    ) {
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) { glyph(tint) }
    }
}

// ---- the drift ---------------------------------------------------------------------------

/**
 * the still cover's slow drift, 0 to 1 and back, read inside draw blocks only.
 * it rests while the player is folded into the mini player or covered by a page, so it costs nothing then
 */
@Composable
private fun rememberCoverDrift(running: Boolean): () -> Float {
    val drift = remember { mutableFloatStateOf(0f) }
    val showing = rememberStyleShowing()
    LaunchedEffect(running, showing) {
        if (!running) {
            // switched off mid-zoom, the cover settles back to its normal size
            drift.floatValue = 0f
            return@LaunchedEffect
        }
        snapshotFlow { showing() }.collectLatest { shown ->
            if (!shown) return@collectLatest
            while (true) {
                androidx.compose.animation.core.withInfiniteAnimationFrameNanos { nanos ->
                    // the frame clock in whole ms, wrapped before it becomes a float so it never loses precision
                    val phase = ((nanos / 1_000_000L) % DriftPeriodMs).toFloat() / DriftPeriodMs
                    // a smooth swell in and out: 0 at the start, 1 halfway, 0 again at the end
                    drift.floatValue = (1f - kotlin.math.cos(phase * 2f * Math.PI.toFloat())) / 2f
                }
            }
        }
    }
    return remember { { drift.floatValue } }
}
