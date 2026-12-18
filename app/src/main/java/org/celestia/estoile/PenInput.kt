package org.celestia.estoile

import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin

// DBY2-W00 landscape, M-Pencil barrel direction: right is +X, down is +Y.
internal fun landscapeTilt(degrees: Float, orientation: Float) =
    Pair(-degrees * sin(orientation), degrees * cos(orientation))

internal class PenInput(private val send: (ByteArray) -> Unit) {
    private var active = false
    private var x = 0f
    private var y = 0f

    fun leave() {
        if (!active) return
        sample(SystemClock.uptimeMillis(), 4, x, y, 0f, 0f, 0f)
    }

    private fun sample(time: Long, phase: Int, px: Float, py: Float, force: Float, tilt: Float, angle: Float) {
        active = phase != 4
        x = px
        y = py
        val (tx, ty) = landscapeTilt(Math.toDegrees(tilt.toDouble()).toFloat(), angle)
        val pressure = if (phase == 1 || phase == 2) force.coerceIn(0f, 1f) else 0f
        send(ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(time).putInt(phase).putFloat(x).putFloat(y).putFloat(pressure)
            .putFloat(tx).putFloat(ty).array())
    }

    fun handle(e: MotionEvent, i: Int, area: Rect, width: Int = 1280, height: Int = 800) {
        val phase = when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> 0
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 1
            MotionEvent.ACTION_MOVE -> 2
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> 3
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_HOVER_EXIT -> return leave()
            else -> return
        }
        if (!active && !area.contains(e.getX(i).toInt(), e.getY(i).toInt())) return
        for (h in 0..e.historySize) {
            val current = h == e.historySize
            fun axis(a: Int) = if (current) e.getAxisValue(a, i) else e.getHistoricalAxisValue(a, i, h)
            sample(if (current) e.eventTime else e.getHistoricalEventTime(h),
                if (!current && phase == 3) 2 else phase,
                ((axis(MotionEvent.AXIS_X)-area.left)*width/area.width()).coerceIn(0f,width-1f),
                ((axis(MotionEvent.AXIS_Y)-area.top)*height/area.height()).coerceIn(0f,height-1f),
                axis(MotionEvent.AXIS_PRESSURE), axis(MotionEvent.AXIS_TILT), axis(MotionEvent.AXIS_ORIENTATION))
        }
        if (phase == 3) leave()
    }

    // Long press the test header to replay a batched Android stroke without hardware.
    fun replay(area: Rect, width: Int = 1280, height: Int = 800) {
        if (active || area.isEmpty) return
        val start = SystemClock.uptimeMillis() - 100
        val prop = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS }
        fun coords(n: Int) = MotionEvent.PointerCoords().apply {
            x = area.left + area.width() * (n+4)/16f
            y = area.exactCenterY()
            pressure = (n+1)/8f
            // Right, down, left, up, repeated across historical samples.
            orientation = when (n % 4) {
                0 -> -Math.PI.toFloat()/2
                1 -> 0f
                2 -> Math.PI.toFloat()/2
                else -> Math.PI.toFloat()
            }
            setAxisValue(MotionEvent.AXIS_TILT, Math.toRadians(10.25 + n*5).toFloat())
        }
        fun event(action: Int, n: Int) = MotionEvent.obtain(start, start+n*10, action, 1,
            arrayOf(prop), arrayOf(coords(n)), 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_STYLUS, 0)
        fun dispatch(e: MotionEvent) { handle(e, 0, area, width, height); e.recycle() }
        dispatch(event(MotionEvent.ACTION_DOWN, 0))
        val move = event(MotionEvent.ACTION_MOVE, 1)
        for (n in 2..7) move.addBatch(start+n*10, arrayOf(coords(n)), 0)
        dispatch(move)
        dispatch(event(MotionEvent.ACTION_UP, 8))
    }
}
