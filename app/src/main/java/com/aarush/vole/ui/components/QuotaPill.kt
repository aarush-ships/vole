package com.aarush.vole.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import com.aarush.vole.ui.theme.VoleThemeTokens
import com.aarush.vole.ui.theme.VoleTokens

@Composable
fun QuotaSummaryText(openRouterUsed: Int, geminiUsed: Int) {
    val color = if (openRouterUsed >= 45) VoleThemeTokens.colors.accent else VoleThemeTokens.colors.muted
    Text(
        text = "OR $openRouterUsed/50 · GEM $geminiUsed/250",
        style = MaterialTheme.typography.labelSmall,
        fontFamily = FontFamily.Monospace,
        color = color
    )
}
