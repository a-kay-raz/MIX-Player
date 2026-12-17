package xyz.mpv.rex.presentation.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class GroupPosition { FIRST, MIDDLE, LAST, ONLY }

/**
 * AMOLED is pure black on every surface level, so a settings card painted with
 * `surface`/`surfaceContainer` vanishes into the page. In AMOLED the card gets
 * a slightly lifted near-black fill plus an outlineVariant border so the
 * rounded box stays visible; other themes keep the caller's colour untouched.
 */
@Composable
fun amoledAwareCardColor(fallback: Color): Color =
    if (MaterialTheme.colorScheme.background == Color.Black) Color(0xFF111111) else fallback

@Composable
fun amoledAwareCardBorder(): BorderStroke? =
    if (MaterialTheme.colorScheme.background == Color.Black) {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    } else {
        null
    }

@Composable
fun groupedItemShape(position: GroupPosition): CornerBasedShape {
    val outerShape = MaterialTheme.shapes.extraLarge
    val innerShape = MaterialTheme.shapes.extraSmall
    return when (position) {
        GroupPosition.FIRST -> {
            outerShape.copy(
                bottomStart = innerShape.bottomStart,
                bottomEnd = innerShape.bottomEnd,
            )
        }

        GroupPosition.MIDDLE -> {
            innerShape
        }

        GroupPosition.LAST -> {
            outerShape.copy(
                topStart = innerShape.topStart,
                topEnd = innerShape.topEnd,
            )
        }

        GroupPosition.ONLY -> {
            outerShape
        }
    }
}

@Composable
fun GroupedListItem(
    position: GroupPosition,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    color: Color? = null,
    tonalElevation: Dp = 1.dp,
    content: @Composable () -> Unit,
) {
    val shape = groupedItemShape(position)
    if (onClick != null) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier
                .fillMaxWidth()
                .clip(shape),
            shape = shape,
            color = amoledAwareCardColor(color ?: MaterialTheme.colorScheme.surfaceContainerHigh),
            border = amoledAwareCardBorder(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = tonalElevation,
            shadowElevation = 0.dp,
        ) {
            content()
        }
    } else {
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .clip(shape),
            shape = shape,
            color = amoledAwareCardColor(color ?: MaterialTheme.colorScheme.surfaceContainerHigh),
            border = amoledAwareCardBorder(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = tonalElevation,
            shadowElevation = 0.dp,
        ) {
            content()
        }
    }
}

@Composable
fun GroupedListColumn(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        content()
    }
}
