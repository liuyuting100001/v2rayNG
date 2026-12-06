package com.v2ray.ang.ui.mobile.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Bright, stable identity colors deliberately independent of muted wallpaper accents.
// Strong dark glyphs on bright fills keep the mark legible in both light and AMOLED themes.
private val identityColors = listOf(
    Color(0xFF80C7FF), // sky
    Color(0xFFB8F56C), // lime
    Color(0xFFFFC66B), // amber
    Color(0xFFE2A5FF), // orchid
    Color(0xFF70E7CB), // mint
    Color(0xFFFFA6B8), // rose
    Color(0xFFF7E66B), // lemon
    Color(0xFFA9B5FF), // periwinkle
    Color(0xFFFFA477), // coral
    Color(0xFF75E5F3), // cyan
)
private val identityInk = Color(0xFF17212B)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ExpressiveIdentityMark(
    tone: Int,
    size: Dp = 40.dp,
    enabled: Boolean = true,
    content: @Composable (Color) -> Unit,
) {
    val index = Math.floorMod(tone, identityColors.size)
    val shape = remember(index) {
        when (index % 6) {
            0 -> MaterialShapes.Cookie4Sided.toShape()
            1 -> MaterialShapes.Clover4Leaf.toShape()
            2 -> MaterialShapes.Cookie6Sided.toShape()
            3 -> MaterialShapes.Arch.toShape()
            4 -> MaterialShapes.Square.toShape()
            else -> MaterialShapes.Circle.toShape()
        }
    }
    val background = if (enabled) identityColors[index] else MaterialTheme.colorScheme.surfaceContainerHigh
    val ink = if (enabled) identityInk else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    Box(
        modifier = Modifier.size(size).clip(shape).background(background),
        contentAlignment = Alignment.Center
    ) {
        content(ink)
    }
}
