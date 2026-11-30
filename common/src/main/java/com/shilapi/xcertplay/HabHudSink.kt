package com.shilapi.xcertplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import com.shilapi.xcertplay.glance.CarPlayGlance
import com.shilapi.xcertplay.host.R
import java.io.Closeable

internal data class HudFrame(val arrow: Int?, val distance: Int, val road: String, val song: String) {
    companion object {
        fun from(state: CarPlayGlance.Snapshot): HudFrame? {
            if (!state.connected) return null
            val song = state.song?.takeIf { state.playing }.orEmpty()
            val arrow = state.maneuverType?.let { NavigationWidgetUpdater.arrow(it, state.drivingSide) }
            if (arrow == null && song.isBlank()) return null
            return HudFrame(arrow, if (arrow != null) state.distanceMeters else 0,
                if (arrow != null) state.road else "", song)
        }
    }
}

internal interface HudSink : Closeable {
    fun show(frame: HudFrame)
    fun clear()
}

internal class HudRenderer(private val context: Context) {
    companion object {
        const val WIDTH = 1920
        const val HEIGHT = 720
    }

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    fun draw(canvas: Canvas, frame: HudFrame) {
        if (frame.arrow != null) {
            context.getDrawable(frame.arrow)?.mutate()?.let { icon ->
                icon.setTint(Color.WHITE)
                icon.setBounds(96, 176, 272, 352)
                icon.draw(canvas)
            }
            drawLine(canvas, context.getString(R.string.widget_distance_meters, frame.distance), 320f, 260f, 78f)
            drawLine(canvas, frame.road, 320f, 348f, 60f)
        }
        drawLine(canvas, frame.song, 320f, 464f, 48f)
    }

    private fun drawLine(canvas: Canvas, text: String, x: Float, baseline: Float, size: Float) {
        paint.textSize = size
        val visible = TextUtils.ellipsize(text, paint, WIDTH - x - 96f, TextUtils.TruncateAt.END)
        canvas.drawText(visible.toString(), x, baseline, paint)
    }
}

internal class HabHudSink(context: Context, endpoint: Int) : HudSink {
    private val bitmap = Bitmap.createBitmap(HudRenderer.WIDTH, HudRenderer.HEIGHT, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val renderer = HudRenderer(context)
    private var handle = HabHudSender.open(endpoint)

    override fun show(frame: HudFrame) {
        bitmap.eraseColor(Color.TRANSPARENT)
        renderer.draw(canvas, frame)
        HabHudSender.submit(handle, bitmap)
    }

    override fun clear() = HabHudSender.submit(handle, null)

    override fun close() {
        val previous = handle
        handle = 0
        try {
            if (previous != 0L) HabHudSender.close(previous)
        } finally {
            bitmap.recycle()
        }
    }
}

private object HabHudSender {
    init { System.loadLibrary("geely_hab_hud") }
    external fun open(endpoint: Int): Long
    external fun submit(handle: Long, bitmap: Bitmap?)
    external fun close(handle: Long)
}
