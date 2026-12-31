package com.adk.audio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import com.adk.audio.data.Venue
import com.adk.audio.ui.theme.LocalNight

// Original 48-unit architectural pictograms. Each surface, contour and detail is cached per row.
private class Motif(val color: Color, surface: String, line: String, detail: String) {
    val fill = PathParser().parsePathString(surface).toPath()
    val contour = PathParser().parsePathString(line).toPath()
    val accent = PathParser().parsePathString(detail).toPath()
}

private fun motif(venue: Venue) = when (venue) {
    // Vienna – pediment above the three entrance arches.
    Venue.VIENNA -> Motif(Color(0xfff3b776),
        "M4 38V20H11V14L24 7L37 14V20H44V38ZM11 17H37V26H11Z",
        "M2 40H46 M4 37V20H11 M44 37V20H37 M9 14L24 6L39 14Z M11 17H37 M11 27H37 " +
        "M13 37V33C13 29 19 29 19 33V37 M21 37V33C21 29 27 29 27 33V37 " +
        "M29 37V33C29 29 35 29 35 33V37 M13 20V24 M20 20V24 M28 20V24 M35 20V24",
        "M22 11H26 M7.5 24V26 M7.5 31V35 M40.5 24V26 M40.5 31V35 M10 37H38")
    // Boston – organ pipes framed by the hall's two balconies.
    Venue.BOSTON -> Motif(Color(0xffa7c6ff),
        "M9 12L14 9V33H9Z M39 12L34 9V33H39Z M14 13H34V34H14Z M4 36H44V40H4Z",
        "M3 17L10 21V12L15 8H33L38 12V21L45 17 M4 24L10 27V33 M44 24L38 27V33 " +
        "M4 31L10 34H38L44 31 M6 38H42 M14 14V30 M34 14V30",
        "M17 17V30 M20.5 20V30 M24 13V30 M27.5 20V30 M31 17V30 M21 8H27")
    // Amsterdam – the gold lyre on the roof ridge.
    Venue.AMSTERDAM -> Motif(Color(0xffffcd62),
        "M12 10C14 20 4 30 19 35H29C44 30 34 20 36 10L30 16H18Z M10 41L24 35L38 41Z",
        "M7 41L24 35L41 41 M18 41H30 M15 16H33 M20 17V29 M24 17V31 M28 17V29",
        "M18 10C12 5 9 8 13 15C17 22 6 31 24 35C42 31 31 22 35 15C39 8 36 5 30 10 " +
        "M15 31Q24 37 33 31")
    // Milan – chandelier and the curved tiers of theatre boxes.
    Venue.SCALA -> Motif(Color(0xffff948a),
        "M4 8Q24 16 44 8V35Q24 47 4 35Z",
        "M4 9V35Q24 46 44 35V9 M4 16L12 18V36 M44 16L36 18V36 M4 22L12 24 " +
        "M44 22L36 24 M4 28L12 30 M44 28L36 30 M17 38V32Q24 29 31 32V38 M4 9Q24 16 44 9",
        "M24 6V17 M16 18Q24 24 32 18 M18 21Q24 30 30 21 M20 17V20 M28 17V20 M24 25V27")
    // New York – the long 39th Street facade of the original Metropolitan Opera House.
    Venue.MET -> Motif(Color(0xffd0b0f5),
        "M4 38V10H12V14H36V10H44V38Z M6 34H42V39H6Z",
        "M2 40H46 M4 37V10H12V14H36V10H44V37 M3 10H13 M35 10H45 M4 17H44 M4 30H44 " +
        "M8 27V23C8 19 14 19 14 23V27 M17 27V23C17 19 22 19 22 23V27 " +
        "M26 27V23C26 19 31 19 31 23V27 M34 27V23C34 19 40 19 40 23V27",
        "M8 34V37 M14 34V37 M20 34V37 M28 34V37 M34 34V37 M40 34V37 M16 10H32")
    // Wembley – tilted roof arch, cables and the oval stadium bowl.
    Venue.WEMBLEY -> Motif(Color(0xff80d7ed),
        "M3 26Q24 30 45 26L41 37Q24 43 7 37Z M9 24L20 10L32 24Z",
        "M3 25Q24 20 45 25L41 37Q24 42 7 37Z M3 25Q24 31 45 25 M6 32Q24 37 42 32 " +
        "M12 29L13 34 M20 30V35 M28 30V35 M36 29L35 34",
        "M6 24C15 -1 35 1 42 24 M12 22L18 10L20 21 M27 21L30 10L36 22")
}

@Composable
internal fun VenueMark(venue: Venue, selected: Boolean) {
    val art = remember(venue) { motif(venue) }
    val colors = MaterialTheme.colorScheme
    val night = LocalNight.current
    Canvas(Modifier.size(46.dp)) { drawVenueArt(art, colors, night, selected) }
}

internal fun DrawScope.drawVenueMark(venue: Venue, colors: ColorScheme) {
    drawVenueArt(motif(venue), colors, true, false)
}

private fun DrawScope.drawVenueArt(art: Motif, colors: ColorScheme, night: Boolean, selected: Boolean) {
    val ink = if (selected) colors.primary else colors.onSurface.copy(.90f)
    val accent = if (selected) ink else if (night) art.color else
        androidx.compose.ui.graphics.lerp(art.color, colors.onSurface, .44f)
    scale(size.width/48f, pivot = Offset.Zero) {
        drawPath(art.fill, accent.copy(if (night) .15f else .12f))
        drawPath(art.contour, ink, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(art.accent, accent, style = Stroke(2.15f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
