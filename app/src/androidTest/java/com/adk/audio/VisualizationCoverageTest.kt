package com.adk.audio

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.Color
import com.adk.audio.platform.*
import com.adk.audio.ui.drawOutputBackdrop
import com.adk.audio.ui.drawFaderMeter
import org.junit.Assert.*
import org.junit.Test

/** Synthetic visual inputs only: no media playback, output switches or EQ changes. */
class VisualizationCoverageTest {
    @Test fun threeCirclesReachEveryScreenEdgeInBothOrientations() {
        val frame = Light(red = .35f, green = .35f, blue = .35f, level = .45f)
        listOf(240 to 520, 520 to 240, 420 to 220).forEach { (width, height) ->
            val image = widgetBitmap(width, height) { drawRect(Color.Black); drawOutputBackdrop(frame, true) }
            val edge = (0..4).flatMap { step ->
                val x = (width - 1) * step / 4
                val y = (height - 1) * step / 4
                listOf(x to 0, x to height - 1, 0 to y, width - 1 to y)
            }
            edge.forEach { (x, y) ->
                val color = image.getPixel(x, y)
                assertTrue("$width x $height, edge ($x,$y)",
                    maxOf(AndroidColor.red(color), AndroidColor.green(color), AndroidColor.blue(color)) > 10)
            }
            image.recycle()
        }
    }

    @Test fun silenceLeavesTheBackgroundUntouched() {
        listOf(true, false).forEach { dark ->
            val background = if (dark) Color.Black else Color(0xffedf1f7)
            val image = widgetBitmap(240, 520) { drawRect(background); drawOutputBackdrop(Light(), dark) }
            val first = image.getPixel(0, 0)
            for (y in 0 until image.height step 13) for (x in 0 until image.width step 11)
                assertEquals(first, image.getPixel(x, y))
            image.recycle()
        }
    }

    private fun bar(level: Float): Bitmap = widgetBitmap(80, 160) {
        drawRect(Color.Black)
        drawFaderMeter(40f, 20f, 140f, 20f, Color.Green, level)
    }

    @Test fun meterRisesInTheThumbColorFromTheBottomOfTheBar() {
        val quiet = bar(0f)
        val low = bar(.25f)
        val high = bar(.75f)
        assertEquals(AndroidColor.BLACK, quiet.getPixel(40, 120))
        assertEquals(AndroidColor.GREEN, low.getPixel(40, 120))
        assertEquals(AndroidColor.BLACK, low.getPixel(40, 70))
        assertEquals(AndroidColor.GREEN, high.getPixel(40, 70))
        assertEquals(AndroidColor.BLACK, high.getPixel(40, 10))
        listOf(quiet, low, high).forEach(Bitmap::recycle)
    }
}
