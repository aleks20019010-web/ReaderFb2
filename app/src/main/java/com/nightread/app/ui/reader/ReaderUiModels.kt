package com.nightread.app.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal object ReaderChromeTokens {
    val GlassBgColor = Color(0xFF141B2D).copy(alpha = 0.90f)
    val GlassBorder = BorderStroke(0.9.dp, Color(0x47B0BEC5))
    val PanelTextColor = Color(0xFFF4F5F7)
    val AccentGold = Color(0xFFE5C07B)
    val DarkInkColor = Color(0xFF12141A)
}

internal data class ReaderFootnotePopupState(
    val label: String,
    val href: String,
    val body: String
)

internal data class ReaderImageZoomState(
    val src: String,
    val alt: String
)

internal data class ReaderJumpBackPoint(
    val offset: Int,
    val page: Int,
    val label: String
)

@Composable
internal fun Volumetric3DIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
    vectorIcon: ImageVector? = null,
    contentDescription: String? = null,
    buttonSize: Dp = 38.dp,
    iconSize: Dp = 22.dp,
    bgGradient: List<Color>? = null,
    badgeColor: Color = Color(0x26FFFFFF),
    borderColor: Color = Color(0x4DFFFFFF),
    tint: Color = Color.Unspecified
) {
    val finalTint = if (tint == Color.Unspecified) Color.White else tint

    Surface(
        onClick = onClick,
        modifier = modifier
            .size(buttonSize)
            .graphicsLayer {
                clip = true
            },
        shape = CircleShape,
        color = badgeColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 4.dp
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (bgGradient != null) {
                        Modifier.background(Brush.verticalGradient(bgGradient))
                    } else {
                        Modifier.background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(0x38FFFFFF),
                                    Color(0x12FFFFFF)
                                )
                            )
                        )
                    }
                )
        ) {
            if (vectorIcon != null) {
                Icon(
                    imageVector = vectorIcon,
                    contentDescription = contentDescription,
                    tint = finalTint,
                    modifier = Modifier.size(iconSize)
                )
            } else if (iconRes != null) {
                Icon(
                    painter = painterResource(id = iconRes),
                    contentDescription = contentDescription,
                    tint = finalTint,
                    modifier = Modifier.size(iconSize)
                )
            }
        }
    }
}
