package com.shiftlens.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ActivityScenario
import com.shiftlens.MainActivity
import com.shiftlens.core.ShiftSchedule
import com.shiftlens.service.BadgeRenderer
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.time.LocalDate

/**
 * Renders the app and the overlay badges to PNG files for a visual check. Only runs when
 * -Dshiftlens.screenshots=<dir> is given, so normal test runs stay fast.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {
    private val outDir = System.getProperty("shiftlens.screenshots")?.let { File(it) }

    @Test fun home() {
        assumeTrue(outDir != null)
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            sc.onActivity { a ->
                ShadowLooper.idleMainLooper()
                val v = a.window.decorView
                val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                v.draw(Canvas(bmp))
                save(bmp, "app.png")
                a.onBackPressedDispatcher.onBackPressed()
                ShadowLooper.idleMainLooper()
                val bmp2 = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                v.draw(Canvas(bmp2))
                save(bmp2, "home.png")
            }
        }
    }

    @Test fun badges() {
        assumeTrue(outDir != null)
        val density = 3f
        val r = BadgeRenderer(density)
        val s = ShiftSchedule()
        val bmp = Bitmap.createBitmap(1080, 900, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 16 * density }
        val start = LocalDate.of(2026, 12, 16)
        for ((half, dark) in listOf(0 to false, 1 to true)) {
            val x0 = half * 540f
            val bg = Paint().apply { color = if (dark) Color.rgb(20, 22, 28) else Color.WHITE }
            c.drawRect(x0, 0f, x0 + 540f, 900f, bg)
            paint.color = if (dark) Color.rgb(232, 234, 237) else Color.rgb(32, 33, 36)
            var y = 70f
            for (i in 0 until 7) {
                val d = start.plusDays(i.toLong())
                val label = "${d.dayOfMonth} Dec 2026"
                c.drawText(label, x0 + 30f, y, paint)
                val shifts = s.shiftsBetween(d, d)
                val (_, h) = r.measure(shifts)
                val cy = y + (paint.ascent() + paint.descent()) / 2
                r.draw(c, x0 + 30f + paint.measureText(label) + 12f, cy - h / 2f, shifts)
                y += 100f
            }
            val label = "18–22 Dec"
            c.drawText(label, x0 + 30f, y, paint)
            val shifts = s.shiftsBetween(LocalDate.of(2026, 12, 18), LocalDate.of(2026, 12, 22))
            val (_, h) = r.measure(shifts)
            r.draw(c, x0 + 30f + paint.measureText(label) + 12f, y + (paint.ascent() + paint.descent()) / 2 - h / 2f, shifts)
        }
        save(bmp, "badges.png")
    }

    private fun save(bmp: Bitmap, name: String) {
        outDir!!.mkdirs()
        File(outDir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
