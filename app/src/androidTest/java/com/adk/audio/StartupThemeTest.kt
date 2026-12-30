package com.adk.audio

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.util.TypedValue
import android.view.ContextThemeWrapper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class StartupThemeTest {
    @Test fun bothSystemThemesStartBlackWithTheAdkWordmark() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            val config = Configuration(app.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
            }
            val context = ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_ADKAudio)
            fun attribute(id: Int): TypedValue = TypedValue().also {
                assertTrue(context.theme.resolveAttribute(id, it, true))
            }
            assertEquals(Color.BLACK, attribute(android.R.attr.colorBackground).data)
            assertEquals(R.drawable.adk_launch_background, attribute(android.R.attr.windowBackground).resourceId)
            if (Build.VERSION.SDK_INT >= 31) {
                assertEquals(Color.BLACK, attribute(android.R.attr.windowSplashScreenBackground).data)
                assertEquals(R.drawable.adk_splash_logo, attribute(android.R.attr.windowSplashScreenAnimatedIcon).resourceId)
            }
            val logo = checkNotNull(context.getDrawable(R.drawable.adk_splash_logo))
            val size = (288 * context.resources.displayMetrics.density).toInt()
            val center = size / 2
            val radius = (80 * context.resources.displayMetrics.density).toInt()
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            try {
                logo.setBounds(0, 0, size, size)
                logo.draw(Canvas(bitmap))
                var lightPixels = 0
                for (y in 0 until size) for (x in 0 until size) {
                    val pixel = bitmap.getPixel(x, y)
                    if (Color.alpha(pixel) > 128 && Color.red(pixel) > 200) {
                        lightPixels++
                        // The system splash masks the outer third of the icon.
                        assertTrue((x-center)*(x-center) + (y-center)*(y-center) <= radius*radius)
                    }
                }
                assertTrue("ADK wordmark must be visible", lightPixels > 500)
            } finally { bitmap.recycle() }
        }
    }
}
