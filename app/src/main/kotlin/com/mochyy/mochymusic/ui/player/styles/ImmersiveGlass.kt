// ImmersiveGlass.kt

package com.mochyy.mochymusic.ui.player.styles

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.ui.component.GlassState
import com.mochyy.mochymusic.ui.component.agslRenderEffect
import com.mochyy.mochymusic.ui.component.createAgslShader
import com.mochyy.mochymusic.ui.component.drawGlassNode
import com.mochyy.mochymusic.ui.component.glassNodeHasContent
import com.mochyy.mochymusic.ui.component.setAgslUniform

// the immersive player's liquid glass, in three layers from the back:
//   1. what's really behind the button (the cover, the music video), blurred live: android 12 and up
//   2. that blur bent like a lens near the edges, with a faint rainbow split at the rim: android 13 and up, a small gpu shader
//   3. a light fill, a shine in the top corner and a bright rim, which on their own are the glass for older phones,
//      for "disable blur" in settings, and for a module look that asks for no blur

/** how soft the picture through the glass is */
private const val GlassBlurPx = 28f
/** how far in from the edge the lens bends the picture */
private val BendDepth = 18.dp
/** how far the picture shifts at the very edge */
private val BendShift = 10.dp

/**
 * a glass surface behind [content]: put it where a background would go.
 * [glass] is the recorded picture behind the player (null for the lightweight glass); [corner] the shape's corner radius, for the lens
 */
@Composable
internal fun LiquidGlass(
    glass: GlassState?,
    shape: Shape,
    corner: Dp,
    strength: Float,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val real = glass != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    Box(modifier, propagateMinConstraints = false) {
        if (real && glass != null) RealGlassBackdrop(glass, shape, corner)
        Box(
            Modifier
                .matchParentSize()
                .glassSheen(shape, strength, overBlur = real),
        )
        content()
    }
}

/** the blurred, bent picture of what's behind, cut to the glass's shape */
@Composable
private fun BoxScope.RealGlassBackdrop(glass: GlassState, shape: Shape, corner: Dp) {
    var position by remember { mutableStateOf(Offset.Zero) }
    val effects = remember { GlassEffects() }
    Box(
        Modifier
            .matchParentSize()
            .onGloballyPositioned { position = it.positionInWindow() }
            .graphicsLayer {
                this.shape = shape
                clip = true
                renderEffect = effects.forSize(size.width, size.height, corner.toPx(), BendDepth.toPx(), BendShift.toPx())
            }
            .drawBehind {
                val node = glass.renderNode ?: return@drawBehind
                if (!glassNodeHasContent(node)) return@drawBehind
                // the player's picture, moved so the part right under this glass lines up with it
                translate(left = glass.rootPosition.x - position.x, top = glass.rootPosition.y - position.y) {
                    drawIntoCanvas { it.nativeCanvas.drawGlassNode(node) }
                }
            },
    )
}

/** builds the blur and lens once per size, not every frame */
private class GlassEffects {
    private var key = Long.MIN_VALUE
    private var effect: RenderEffect? = null

    fun forSize(width: Float, height: Float, corner: Float, depth: Float, shift: Float): RenderEffect? {
        if (width <= 0f || height <= 0f || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val newKey = (width.toLong() shl 32) or height.toLong()
        if (newKey != key) {
            key = newKey
            effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // a gpu that won't build the lens still gets the blur, never a crash
                runCatching { lensOverBlur(width, height, corner, depth, shift) }.getOrElse { blurOnly() }
            } else {
                blurOnly()
            }
        }
        return effect
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private fun blurOnly(): RenderEffect =
    android.graphics.RenderEffect.createBlurEffect(GlassBlurPx, GlassBlurPx, android.graphics.Shader.TileMode.CLAMP)
        .asComposeRenderEffect()

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun lensOverBlur(width: Float, height: Float, corner: Float, depth: Float, shift: Float): RenderEffect {
    val shader = createAgslShader(LensShader)
    shader.setAgslUniform("size", width, height)
    shader.setAgslUniform("corner", corner.coerceAtMost(minOf(width, height) / 2f))
    shader.setAgslUniform("depth", depth)
    shader.setAgslUniform("shift", shift)
    val blur = android.graphics.RenderEffect.createBlurEffect(GlassBlurPx, GlassBlurPx, android.graphics.Shader.TileMode.CLAMP)
    // the blur runs first, then the lens bends the blurred picture
    return android.graphics.RenderEffect.createChainEffect(agslRenderEffect(shader, "content"), blur).asComposeRenderEffect()
}

/**
 * the lens: near the rim each point shows the picture from a little further in, like light bending through the curved edge
 * of a drop of glass, and red, green and blue bend by slightly different amounts for a faint rainbow at the very edge
 */
private const val LensShader = """
uniform shader content;
uniform float2 size;
uniform float corner;
uniform float depth;
uniform float shift;

// how far a point is outside a rounded box centred on 0 (negative inside)
float roundBox(float2 p, float2 hs, float r) {
    float2 q = abs(p) - hs + r;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

half4 main(float2 coord) {
    float2 hs = size * 0.5;
    float2 p = coord - hs;
    float d = roundBox(p, hs, corner);
    // 1 right at the rim, easing to 0 by [depth] in
    float bend = 1.0 - clamp(-d / depth, 0.0, 1.0);
    bend = bend * bend;
    if (bend <= 0.0) return content.eval(coord);
    // the way out of the shape at this point
    float e = 1.0;
    float2 n = float2(
        roundBox(p + float2(e, 0.0), hs, corner) - roundBox(p - float2(e, 0.0), hs, corner),
        roundBox(p + float2(0.0, e), hs, corner) - roundBox(p - float2(0.0, e), hs, corner)
    );
    float len = length(n);
    n = len > 0.0001 ? n / len : float2(0.0);
    float2 offset = -n * bend * shift;
    half4 r = content.eval(coord + offset * 1.12);
    half4 g = content.eval(coord + offset);
    half4 b = content.eval(coord + offset * 0.88);
    return half4(r.r, g.g, b.b, g.a);
}
"""

/**
 * the light on the glass: a see-through fill that's brighter at the top, a soft shine in the top left like light caught on a
 * curved edge, and a thin bright rim. over a real blur the fill is lighter, since the blur already reads as glass
 */
private fun Modifier.glassSheen(shape: Shape, strength: Float, overBlur: Boolean): Modifier {
    val fill = if (overBlur) 0.55f else 1f
    return this
        .clip(shape)
        .drawBehind {
            drawRect(
                Brush.verticalGradient(
                    0f to Color.White.copy(alpha = (0.20f * strength + 0.06f) * fill),
                    1f to Color.White.copy(alpha = (0.05f * strength + 0.03f) * fill),
                )
            )
            drawRect(
                Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.22f * strength), Color.Transparent),
                    center = Offset(size.width * 0.28f, size.height * 0.12f),
                    radius = size.maxDimension * 0.6f,
                )
            )
        }
        .border(
            width = 1.dp,
            brush = Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.55f),
                0.5f to Color.White.copy(alpha = 0.14f),
                1f to Color.White.copy(alpha = 0.28f),
            ),
            shape = shape,
        )
}
