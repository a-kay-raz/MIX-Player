package xyz.mpv.rex.presentation.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayer
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/**
 * AGSL liquid-glass refraction (iOS Liquid Glass style) for fixed overlay surfaces.
 *
 * RuntimeShader needs API 33+; below that, or if shader creation/drawing fails for any
 * reason, every modifier here is a no-op and the caller's drawn glass (translucent
 * gradient + rim) shows exactly as before. Glass must never crash the app.
 *
 * True refraction needs the backdrop as a shader input: the content behind the surface
 * is recorded into a [GraphicsLayer] with [captureLiquidGlassBackdrop], and
 * [liquidGlassRefraction] re-draws that layer shifted into the surface's bounds through
 * a RuntimeShader that bends sampling near the rounded edge, tints, and adds rim/specular
 * highlights. Centre stays mostly clear so labels stay readable. No time uniform: the
 * shader only redraws when the backdrop or surface redraws, so a static screen costs
 * nothing extra.
 *
 * Only for fixed overlay surfaces (nav pill, mini player). Never per-item in scrolling
 * lists/grids.
 */

private const val REFRACTION_AGSL = """
uniform shader backdrop;
uniform float2 size;
uniform float radius;
uniform float dark;

float sdRoundBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 coord) {
    float2 center = size * 0.5;
    float d = sdRoundBox(coord - center, center, radius);
    // 1 at the edge, fading to 0 about 28px inside: refraction lives at the rim.
    float edge = 1.0 - smoothstep(0.0, 28.0, -d);
    float e = 1.5;
    float dx = sdRoundBox(coord + float2(e, 0.0) - center, center, radius)
             - sdRoundBox(coord - float2(e, 0.0) - center, center, radius);
    float dy = sdRoundBox(coord + float2(0.0, e) - center, center, radius)
             - sdRoundBox(coord - float2(0.0, e) - center, center, radius);
    float2 n = float2(dx, dy);
    n /= max(length(n), 0.0001);
    // Pull the sample inwards near the rim: content bends/magnifies at the edge,
    // like light through the curved edge of a glass pill.
    float2 sampleCoord = coord - n * (edge * edge * 18.0);
    half4 c = backdrop.eval(sampleCoord);
    float lum = dot(c.rgb, half3(0.299, 0.587, 0.114));
    c.rgb = mix(half3(lum), c.rgb, 1.15);
    half3 tint = dark > 0.5 ? half3(0.05, 0.05, 0.06) : half3(1.0, 1.0, 1.0);
    c.rgb = mix(c.rgb, tint, dark > 0.5 ? 0.38 : 0.45);
    float sheen = (1.0 - smoothstep(0.0, 0.55, coord.y / size.y)) * 0.10;
    float rim = (1.0 - smoothstep(0.0, 2.5, abs(d + 1.0)))
        * (coord.y < size.y * 0.6 ? 0.50 : 0.18);
    c.rgb += half3(sheen + rim * (dark > 0.5 ? 0.70 : 0.90));
    return half4(c.rgb, 1.0);
}
"""

private const val SHEEN_AGSL = """
uniform float2 size;
uniform float radius;
uniform float dark;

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
    float a = edge * edge * 0.10 + sheen + rim * (dark > 0.5 ? 0.60 : 0.80);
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
 * Records this content into [layer] (for glass surfaces above it to refract) and draws
 * it normally. No-op when liquid glass is unsupported, so older devices pay nothing.
 */
fun Modifier.captureLiquidGlassBackdrop(layer: GraphicsLayer): Modifier =
  if (!liquidGlassSupported) {
    this
  } else {
    drawWithContent {
      runCatching {
        layer.record(IntSize(size.width.roundToInt(), size.height.roundToInt())) {
          this@drawWithContent.drawContent()
        }
        drawLayer(layer)
      }.onFailure { drawContent() }
    }
  }

/**
 * Draws [backdrop] refracted through this surface's rounded bounds, behind the surface's
 * own content. [backdropOffset] is this surface's top-left relative to the captured
 * content's top-left, in px. Caller keeps its drawn-glass gradient underneath as the
 * fallback; this only paints over it when the shader path works. Caller must clip to
 * the surface shape.
 */
@Composable
fun Modifier.liquidGlassRefraction(
  backdrop: GraphicsLayer,
  backdropOffset: () -> Offset,
  dark: Boolean,
  cornerRadiusPx: Float,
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
  return drawBehind {
    runCatching {
      shader.setFloatUniform("size", size.width, size.height)
      shader.setFloatUniform("radius", cornerRadiusPx)
      shader.setFloatUniform("dark", if (dark) 1f else 0f)
      glassLayer.renderEffect = effect
      val offset = backdropOffset()
      glassLayer.record(IntSize(size.width.roundToInt(), size.height.roundToInt())) {
        withTransform({ translate(-offset.x, -offset.y) }) {
          drawLayer(backdrop)
        }
      }
      drawLayer(glassLayer)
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
): Modifier {
  val shader = rememberLiquidGlassShader(SHEEN_AGSL) ?: return this
  var failed by remember { mutableStateOf(false) }
  if (failed) return this
  return drawBehind {
    runCatching {
      shader.setFloatUniform("size", size.width, size.height)
      shader.setFloatUniform("radius", cornerRadiusPx())
      shader.setFloatUniform("dark", if (dark) 1f else 0f)
      drawRect(brush = ShaderBrush(shader))
    }.onFailure { failed = true }
  }
}
