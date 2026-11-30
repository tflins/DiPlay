package com.shilapi.xcertplay

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import com.shilapi.xcertplay.glance.CarPlayGlance
import com.shilapi.xcertplay.host.R
import kotlin.math.min
import kotlin.math.roundToInt

internal class HudPreviewView(context: Context, private val setStatus: (Int) -> Unit) : View(context) {
    companion object {
        fun show(activity: Activity) {
            val dialog = AlertDialog.Builder(activity)
                .setTitle(R.string.settings_hud_preview)
                .setPositiveButton(R.string.close, null)
                .create()
            dialog.setView(HudPreviewView(activity) { dialog.setTitle(it) })
            dialog.show()
        }
    }

    private val renderer = HudRenderer(context)
    private val startedAt = SystemClock.uptimeMillis()
    private var sawConnection = false
    private var status = 0
    private var frame: HudFrame? = null
    private val refresh = object : Runnable {
        override fun run() {
            update(CarPlayGlance.snapshot(), SystemClock.uptimeMillis() - startedAt)
            postDelayed(this, 100)
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        removeCallbacks(refresh)
        if (visibility == VISIBLE && isAttachedToWindow) post(refresh)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(refresh)
        super.onDetachedFromWindow()
    }

    internal fun update(state: CarPlayGlance.Snapshot, elapsedMs: Long) {
        if (state.connected) sawConnection = true
        val nextFrame = if (sawConnection) HudFrame.from(state) else sample(elapsedMs)
        val nextStatus = when {
            !sawConnection -> R.string.hud_preview_demo
            !state.connected -> R.string.widget_not_connected
            nextFrame == null -> R.string.hud_preview_empty
            else -> R.string.hud_preview_live
        }
        if (nextStatus != status) {
            status = nextStatus
            setStatus(nextStatus)
        }
        if (frame != nextFrame) {
            frame = nextFrame
            contentDescription = nextFrame?.let { current ->
                val distance = current.arrow?.let { context.getString(R.string.widget_distance_meters, current.distance) }
                listOfNotNull(distance, current.road, current.song).filter(String::isNotBlank).joinToString(", ")
            }
            invalidate()
        }
    }

    private fun sample(elapsedMs: Long): HudFrame {
        val step = (elapsedMs / 1000) % 6
        val arrow = if (step < 3) R.drawable.ic_maneuver_left else R.drawable.ic_maneuver_right
        return HudFrame(arrow, 300 - 100 * (step % 3).toInt(), context.getString(R.string.hud_preview_road),
            context.getString(R.string.hud_preview_song))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = (width.toFloat() * HudRenderer.HEIGHT / HudRenderer.WIDTH).roundToInt()
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val current = frame ?: return
        val scale = min(width.toFloat() / HudRenderer.WIDTH, height.toFloat() / HudRenderer.HEIGHT)
        val save = canvas.save()
        canvas.translate((width - HudRenderer.WIDTH * scale) / 2f, (height - HudRenderer.HEIGHT * scale) / 2f)
        canvas.scale(scale, scale)
        renderer.draw(canvas, current)
        canvas.restoreToCount(save)
    }
}
