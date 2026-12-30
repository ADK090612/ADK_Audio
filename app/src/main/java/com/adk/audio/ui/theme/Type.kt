package com.adk.audio.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun style(size: Int, height: Int, weight: Int, tracking: Float = -.2f) =
    TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight(weight), fontSize = size.sp,
        lineHeight = height.sp, letterSpacing = tracking.sp)
val Typography = Typography(
    headlineLarge = style(30, 39, 700, -.9f),
    headlineSmall = style(24, 32, 650, -.6f),
    titleLarge = style(20, 27, 650, -.45f),
    titleMedium = style(18, 25, 600),
    titleSmall = style(16, 23, 600),
    bodyLarge = style(16, 24, 400),
    bodyMedium = style(14, 21, 400),
    bodySmall = style(12, 18, 400),
    labelLarge = style(14, 20, 600),
    labelMedium = style(13, 18, 550),
    labelSmall = style(11, 15, 550)
)
