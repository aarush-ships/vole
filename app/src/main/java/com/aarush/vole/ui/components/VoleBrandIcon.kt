package com.aarush.vole.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens

@Composable
fun VoleBrandIcon(size: Dp = 36.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val k = this.size.minDimension / 512f
        drawRoundRect(color = VoleThemeTokens.colors.ink, cornerRadius = CornerRadius(112f * k, 112f * k))
        drawCircle(color = VoleThemeTokens.colors.paper, radius = 46f * k, center = Offset(176f * k, 176f * k))
        drawCircle(color = VoleThemeTokens.colors.ink, radius = 22f * k, center = Offset(176f * k, 176f * k))
        drawCircle(color = VoleThemeTokens.colors.paper, radius = 46f * k, center = Offset(336f * k, 176f * k))
        drawCircle(color = VoleThemeTokens.colors.ink, radius = 22f * k, center = Offset(336f * k, 176f * k))

        val head = Path().apply {
            moveTo(150f * k, 230f * k)
            cubicTo(150f * k, 178f * k, 198f * k, 158f * k, 256f * k, 158f * k)
            cubicTo(314f * k, 158f * k, 362f * k, 178f * k, 362f * k, 230f * k)
            cubicTo(362f * k, 302f * k, 318f * k, 362f * k, 256f * k, 374f * k)
            cubicTo(194f * k, 362f * k, 150f * k, 302f * k, 150f * k, 230f * k)
            close()
        }
        drawPath(head, color = VoleThemeTokens.colors.paper)
        drawCircle(color = VoleThemeTokens.colors.ink, radius = 13f * k, center = Offset(212f * k, 244f * k))
        drawCircle(color = VoleThemeTokens.colors.ink, radius = 13f * k, center = Offset(300f * k, 244f * k))

        val nose = Path().apply {
            moveTo(239f * k, 283f * k)
            lineTo(256f * k, 300f * k)
            lineTo(273f * k, 283f * k)
        }
        drawPath(nose, color = VoleThemeTokens.colors.ink, style = Stroke(width = 11f * k, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(VoleThemeTokens.colors.ink, Offset(235f * k, 327f * k), Offset(277f * k, 327f * k), strokeWidth = 10f * k, cap = StrokeCap.Round)
        drawCircle(color = VoleThemeTokens.colors.accent, radius = 15f * k, center = Offset(392f * k, 120f * k))
    }
}
