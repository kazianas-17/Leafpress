package com.example.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R

/**
 * Reusable Compose Leafpress emblem matching the adaptive launcher icon and splash screen vector.
 * Combines the deep botanical forest backdrop with the warm cream open book and emerald leaf mark.
 */
@Composable
fun LeafpressLogoMark(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    shape: Shape = RoundedCornerShape(14.dp),
    showBadgeBackground: Boolean = true,
    contentDescription: String? = "Leafpress logo"
) {
    val badgeBrush = Brush.radialGradient(
        colors = listOf(
            Color(0xFF164431),
            Color(0xFF123728),
            Color(0xFF0B2219)
        )
    )

    Box(
        modifier = modifier
            .size(size)
            .then(
                if (showBadgeBackground) {
                    Modifier
                        .clip(shape)
                        .background(badgeBrush)
                        .border(1.dp, Color(0xFF285F47), shape)
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        // Scale up the 108dp adaptive vector slightly so the 66dp inner mark fills the badge gracefully
        Image(
            painter = painterResource(id = R.drawable.ic_launcher_foreground),
            contentDescription = contentDescription,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = if (showBadgeBackground) 1.34f else 1.45f,
                    scaleY = if (showBadgeBackground) 1.34f else 1.45f
                )
        )
    }
}
