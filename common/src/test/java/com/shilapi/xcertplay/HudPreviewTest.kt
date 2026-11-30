package com.shilapi.xcertplay

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.shilapi.xcertplay.glance.CarPlayGlance
import com.shilapi.xcertplay.host.R
import java.io.File
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HudPreviewTest {
    @Test fun previewShowsDemoThenLiveAndClearsAfterDisconnect() {
        val context = RuntimeEnvironment.getApplication()
        var title = 0
        val preview = HudPreviewView(context) { title = it }
        val offline = CarPlayGlance.Snapshot()
        preview.update(offline, 0)
        assertEquals(R.string.hud_preview_demo, title)
        val demo = preview.contentDescription
        preview.update(offline, 1000)
        assertNotEquals(demo, preview.contentDescription)
        preview.update(offline.copy(connected = true), 2000)
        assertEquals(R.string.hud_preview_empty, title)
        assertNull(preview.contentDescription)
        preview.update(offline.copy(connected = true, maneuverType = 2, distanceMeters = 80, road = "Lake Road"), 3000)
        assertEquals(R.string.hud_preview_live, title)
        assertTrue(preview.contentDescription.contains("Lake Road"))
        preview.update(offline, 4000)
        assertEquals(R.string.widget_not_connected, title)
        assertNull(preview.contentDescription)
    }

    @Test fun demoRendersAtCompactAndFullWidthsWithLargeText() {
        val base = RuntimeEnvironment.getApplication()
        for ((width, language) in listOf(320 to "zh-CN", 960 to "zh-CN", 320 to "ar")) {
            val config = Configuration(base.resources.configuration).apply {
                fontScale = 1.5f
                setLocale(Locale.forLanguageTag(language))
            }
            val context = base.createConfigurationContext(config)
            val title = TextView(context).apply { textSize = 20f }
            val preview = HudPreviewView(context) { title.setText(it) }
            preview.update(CarPlayGlance.Snapshot(), 0)
            val layout = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(preview)
            }
            layout.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            layout.layout(0, 0, width, layout.measuredHeight)
            assertEquals(width * HudRenderer.HEIGHT / HudRenderer.WIDTH, preview.height)
            val bitmap = Bitmap.createBitmap(width, layout.height, Bitmap.Config.ARGB_8888)
            try {
                layout.draw(Canvas(bitmap))
                assertTrue((title.height until bitmap.height).any { y ->
                    (0 until width).any { x -> Color.red(bitmap.getPixel(x, y)) > 150 }
                })
                val output = File("build/reports/hud-preview", "$width-$language.png")
                output.parentFile!!.mkdirs()
                output.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
        }
    }
}
