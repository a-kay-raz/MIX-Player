package xyz.mpv.rex.ui.player.controls

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.preferences.LayoutNode
import xyz.mpv.rex.preferences.LayoutRegion
import xyz.mpv.rex.preferences.LocalControlStyle
import xyz.mpv.rex.preferences.PlayerButton
import xyz.mpv.rex.ui.player.controls.components.ControlsGroup
import xyz.mpv.rex.ui.player.controls.components.LocalControlsButtonShape
import xyz.mpv.rex.ui.player.controls.components.SegmentedControlsGroup
import xyz.mpv.rex.ui.player.controls.components.segmentedButtonShape
import xyz.mpv.rex.ui.theme.spacing

/**
 * Renders a region's [LayoutNode] list: [LayoutNode.Group]s become ready-made `ControlsGroup` capsules,
 * [LayoutNode.Button]s render standalone via [renderButton], separated by a small gap so the caps read
 * as distinct pills.
 *
 * All nodes in one region share a single [Row], so a region with several capsules (e.g. a long bottom
 * bar split into groups) lays out horizontally just like before.
 */
@Composable
fun RegionRenderer(
  region: LayoutRegion,
  nodes: List<LayoutNode>,
  isPortrait: Boolean,
  renderButton: @Composable (button: PlayerButton, inDock: Boolean, titleModifier: Modifier) -> Unit,
  modifier: Modifier = Modifier,
  buttonSpacing: Dp = MaterialTheme.spacing.small,
  horizontalAlignment: Alignment.Horizontal = Alignment.Start,
  compactDarkGroups: Boolean = false,
  // Portrait top row: the title capsule takes the row's spare width (rotation moved to the
  // bottom pill, so a wrap-content title pill left the top row looking empty). Other nodes
  // keep wrap width, so custom top buttons sit beside the expanded title as saved.
  expandTitle: Boolean = false,
  isButtonVisible: (PlayerButton) -> Boolean = { true },
) {
  if (nodes.isEmpty()) return

  NodeRow(
    nodes = nodes,
    modifier = modifier,
    groupGap = buttonSpacing,
    horizontalAlignment = horizontalAlignment,
  ) { node ->
    when (node) {
      is LayoutNode.Group -> {
        val style = LocalControlStyle.current
        if (style.segmentedGroups && style.showBackground) {
          val visibleButtons = node.buttons.filter(isButtonVisible)
          if (visibleButtons.isNotEmpty()) {
            val outerRadius = style.cornerRadiusDp.dp
            SegmentedControlsGroup {
              visibleButtons.forEachIndexed { index, button ->
                CompositionLocalProvider(
                  LocalControlsButtonShape provides
                    segmentedButtonShape(
                      index = index,
                      count = visibleButtons.size,
                      outerRadius = outerRadius,
                    ),
                ) {
                  renderButton(button, false, Modifier)
                }
              }
            }
          }
        } else if (node.buttons.isNotEmpty()) {
          val expands = expandTitle && PlayerButton.VIDEO_TITLE in node.buttons
          ControlsGroup(
            modifier = if (expands) Modifier.weight(1f) else Modifier,
            compactDark = compactDarkGroups,
          ) {
            node.buttons.forEach { button ->
              renderButton(
                button,
                true,
                if (expands && button == PlayerButton.VIDEO_TITLE) Modifier.weight(1f) else Modifier,
              )
            }
          }
        }
      }
      is LayoutNode.Button -> {
        val expands = expandTitle && node.button == PlayerButton.VIDEO_TITLE
        Box(modifier = if (expands) Modifier.weight(1f) else Modifier) {
          renderButton(node.button, false, if (expands) Modifier.fillMaxWidth() else Modifier)
        }
      }
    }
  }
}
