package xyz.mpv.rex.presentation.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil

/**
 * AGSL liquid-glass refraction (iOS Liquid Glass style) for fixed overlay surfaces.
 *
 * RuntimeShader needs API 33+; below that, or if shader creation/drawing fails for any
 * reason, every modifier here is a no-op and the caller's drawn glass (translucent
 * gradient + rim) shows exactly as before. Glass must never crash the app.
 *
 * True refraction needs the backdrop as a shader input: only the strip of content
 * behind the surface is recorded into a [GraphicsLayer] with
 * [captureLiquidGlassBackdrop], and [liquidGlassRefraction] re-draws that strip through
 * a RuntimeShader that bends sampling near the rounded edge, tints, and adds rim/specular
 * highlights. Centre stays mostly clear so labels stay readable. No time uniform: the
 * shader only redraws when the backdrop or surface redraws, so a static screen costs
 * nothing extra.
 *
 * Optimised for load/heat: the backdrop is captured only for the surface's strip (not
 * the full screen) and both the backdrop and the shader pass run at half resolution —
 * refraction is soft by nature, so the upscale is invisible, while pixel work drops by
 * roughly 50x for capture and 4x for the shader versus full-screen/full-res. The shader
 * uses capsule SDF math (the nav pill is a capsule) instead of finite-difference
 * gradients: one length() per pixel instead of five rounded-box SDF evaluations.
 *
 * Only for fixed overlay surfaces (nav pill, mini player). Never per-item in scrolling
 * lists/grids.
 */

/** Backdrop + shader resolution scale. Half res is invisible through refraction. */
private const val GLASS_SCALE = 0.5f

// Shader coordinates are in half-resolution pixels (GLASS_SCALE), so the edge widths
// below are half their on-screen values: 14 = 28px edge fade, 9 = 18px bend, and so on.
// The pill is a capsule (radius = half height), so the SDF and its normal come from
// one closest-point length() instead of five rounded-box evaluations.
private const val REFRACTION_AGSL = """
uniform shader backdrop;
uniform float2 size;
uniform float radius;
uniform float dark;
uniform float amoled;

half4 main(float2 coord) {
    float2 center = size * 0.5;
    float r = min(radius, center.y);
    float2 p = coord - center;
    float2 diff = p - float2(clamp(p.x, r - center.x, center.x - r), 0.0);
    float len = length(diff);
    float d = len - r;
    // 1 at the edge, fading to 0 about 28 screen px inside: refraction lives at the rim.
    float edge = 1.0 - smoothstep(0.0, 14.0, -d);
    float2 sampleCoord = coord;
    if (edge > 0.001 && len > 0.0001) {
        // Pull the sample inwards near the rim: content bends/magnifies at the edge,
        // like light through the curved edge of a glass pill.
        sampleCoord = coord - (diff / len) * (edge * edge * 9.0);
    }
    half4 c = backdrop.eval(sampleCoord);
    float lum = dot(c.rgb, half3(0.299, 0.587, 0.114));
    c.rgb = mix(half3(lum), c.rgb, 1.15);
    // AMOLED: black glass. The backdrop is mixed almost fully to black so the
    // pill centre is truly black (edge bend still shows at the rim), instead of
    // the grey tint normal dark glass gets.
    half3 tint = amoled > 0.5 ? half3(0.0)
        : dark > 0.5 ? half3(0.05, 0.05, 0.06) : half3(1.0, 1.0, 1.0);
    float tintMix = amoled > 0.5 ? 0.90 : dark > 0.5 ? 0.38 : 0.45;
    c.rgb = mix(c.rgb, tint, tintMix);
    float sheen = (1.0 - smoothstep(0.0, 0.55, coord.y / size.y))
        * (amoled > 0.5 ? 0.04 : 0.10);
    float rim = (1.0 - smoothstep(0.0, 1.25, abs(d + 0.5)))
        * (coord.y < size.y * 0.6 ? 0.50 : 0.18);
    c.rgb += half3(sheen + rim * (amoled > 0.5 ? 0.35 : dark > 0.5 ? 0.70 : 0.90));
    return half4(c.rgb, 1.0);
}
"""

private const val SHEEN_AGSL = """
uniform float2 size;
uniform float radius;
uniform float dark;
uniform float amoled;

float sdRoundBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 coord) {
    float2 center = size * 0.5;
    float d = sdRoundBox(coord - center, center, radius);
    float edge = 1.0 - smoothstep(0.0, 24.0, -d);
    float sheen = (1.0 - smoothstep(0.0, 0.55, coord.y / size.y)) * 0.12;
    float rim = (1.0 - smoothstep(0.0, 2.5, abs(d + 1.0)))
        * (coord.y < size.y * 0.6 ? 0.45 : 0.15);
    float a = (edge * edge * 0.10 + sheen + rim * (dark > 0.5 ? 0.60 : 0.80))
        * (amoled > 0.5 ? 0.45 : 1.0);
    return half4(half3(1.0), half(a));
}
"""

/** True when AGSL liquid glass can run on this device at all. */
val liquidGlassSupported: Boolean
  get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

@Composable
private fun rememberLiquidGlassShader(source: String): RuntimeShader? =
  remember(source) {
    if (!liquidGlassSupported) {
      null
    } else {
      runCatching { RuntimeShader(source) }.getOrNull()
    }
  }

/**
 * Draws this content normally, then records only [region] of it (in this content's
 * local px coordinates, at half resolution) into [layer] for a glass surface above to
 * refract. Recording just the strip behind the surface — instead of the full screen —
 * is the main cost saving; the clipped second draw is culled to that strip. A null or
 * empty region skips capture. No-op when liquid glass is unsupported, so older devices
 * pay nothing.
 */
fun Modifier.captureLiquidGlassBackdrop(
  layer: GraphicsLayer,
  region: () -> Rect?,
): Modifier =
  if (!liquidGlassSupported) {
    this
  } else {
    drawWithContent {
      drawContent()
      val r = region() ?: return@drawWithContent
      if (r.isEmpty) return@drawWithContent
      runCatching {
        layer.record(
          IntSize(
            ceil(r.width * GLASS_SCALE).toInt().coerceAtLeast(1),
            ceil(r.height * GLASS_SCALE).toInt().coerceAtLeast(1),
          )
        ) {
          withTransform({
            scale(GLASS_SCALE, GLASS_SCALE, Offset.Zero)
            translate(-r.left, -r.top)
          }) {
            clipRect(r.left, r.top, r.right, r.bottom) {
              this@drawWithContent.drawContent()
            }
          }
        }
      }
      // On failure the previous backdrop (or the caller's drawn glass) stays; the
      // content itself was already drawn above either way.
    }
  }

/**
 * Draws [backdrop] refracted through this capsule surface's bounds, behind the
 * surface's own content. [regionOffset] is the captured region's top-left relative to
 * this surface's top-left, in screen px. Caller keeps its drawn-glass gradient
 * underneath as the fallback; this only paints over it when the shader path works.
 * Caller must clip to the surface shape.
 */
@Composable
fun Modifier.liquidGlassRefraction(
  backdrop: GraphicsLayer,
  regionOffset: () -> Offset,
  dark: Boolean,
  cornerRadiusPx: Float,
  amoled: Boolean = false,
): Modifier {
  val shader = rememberLiquidGlassShader(REFRACTION_AGSL) ?: return this
  val glassLayer = rememberGraphicsLayer()
  var failed by remember { mutableStateOf(false) }
  if (failed) return this
  val effect = remember(shader) {
    runCatching {
      RenderEffect.createRuntimeShaderEffect(shader, "backdrop").asComposeRenderEffect()
    }.getOrNull()
  } ?: return this
  SideEffect {
    if (glassLayer.renderEffect != effect) glassLayer.renderEffect = effect
  }
  // Last uniforms sent to the shader; plain array, mutated in draw without snapshot
  // invalidation, so unchanged size/dark costs no uniform uploads.
  val lastUniforms = remember { floatArrayOf(-1f, -1f, -1f, -1f, -1f) }
  return drawBehind {
    runCatching {
      val scaledWidth = ceil(size.width * GLASS_SCALE)
      val scaledHeight = ceil(size.height * GLASS_SCALE)
      val darkValue = if (dark) 1f else 0f
      val amoledValue = if (amoled) 1f else 0f
      if (lastUniforms[0] != scaledWidth || lastUniforms[1] != scaledHeight ||
        lastUniforms[2] != cornerRadiusPx || lastUniforms[3] != darkValue ||
        lastUniforms[4] != amoledValue
      ) {
        shader.setFloatUniform("size", scaledWidth, scaledHeight)
        shader.setFloatUniform("radius", cornerRadiusPx * GLASS_SCALE)
        shader.setFloatUniform("dark", darkValue)
        shader.setFloatUniform("amoled", amoledValue)
        lastUniforms[0] = scaledWidth
        lastUniforms[1] = scaledHeight
        lastUniforms[2] = cornerRadiusPx
        lastUniforms[3] = darkValue
        lastUniforms[4] = amoledValue
      }
      val offset = regionOffset()
      glassLayer.record(
        IntSize(
          scaledWidth.toInt().coerceAtLeast(1),
          scaledHeight.toInt().coerceAtLeast(1),
        )
      ) {
        withTransform({
          translate(offset.x * GLASS_SCALE, offset.y * GLASS_SCALE)
        }) {
          drawLayer(backdrop)
        }
      }
      // Upscale the half-resolution glass pass to the surface; refraction is soft,
      // so the bilinear upscale is invisible.
      withTransform({ scale(1f / GLASS_SCALE, 1f / GLASS_SCALE, Offset.Zero) }) {
        drawLayer(glassLayer)
      }
    }.onFailure { failed = true }
  }
}

/**
 * Drawn-glass sheen for surfaces whose backdrop cannot be captured (separate window or
 * morphing sheet): AGSL edge rim + top specular over the existing fill. This is not
 * true refraction — nothing behind the surface bends — it only sharpens the glass look.
 * Place after the surface background in the modifier chain; caller clips to shape.
 */
@Composable
fun Modifier.liquidGlassSheen(
  dark: Boolean,
  cornerRadiusPx: () -> Float,
  amoled: Boolean = false,
): Modifier {
  val shader = rememberLiquidGlassShader(SHEEN_AGSL) ?: return this
  var failed by remember { mutableStateOf(false) }
  if (failed) return this
  val brush = remember(shader) { ShaderBrush(shader) }
  val lastUniforms = remember { floatArrayOf(-1f, -1f, -1f, -1f, -1f) }
  return drawBehind {
    runCatching {
      val radius = cornerRadiusPx()
      val darkValue = if (dark) 1f else 0f
      val amoledValue = if (amoled) 1f else 0f
      if (lastUniforms[0] != size.width || lastUniforms[1] != size.height ||
        lastUniforms[2] != radius || lastUniforms[3] != darkValue ||
        lastUniforms[4] != amoledValue
      ) {
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("radius", radius)
        shader.setFloatUniform("dark", darkValue)
        shader.setFloatUniform("amoled", amoledValue)
        lastUniforms[0] = size.width
        lastUniforms[1] = size.height
        lastUniforms[2] = radius
        lastUniforms[3] = darkValue
        lastUniforms[4] = amoledValue
      }
      drawRect(brush = brush)
    }.onFailure { failed = true }
  }
}
