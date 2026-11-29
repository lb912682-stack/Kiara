package com.kiara.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.View
import kotlin.math.min
import kotlin.math.sin

/** Ghoomta hua rang-birangi orb. state: idle, listening, thinking, speaking. */
class OrbView(ctx: Context) : View(ctx) {
    var state: String = "idle"
        set(v) { field = v; invalidate() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#12122B") }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private var angle = 0f
    private var shader: Shader? = null

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        shader = SweepGradient(
            w / 2f, h / 2f,
            intArrayOf(Color.parseColor("#FF7AD9"), Color.parseColor("#7B5CFF"), Color.parseColor("#5CC8FF"), Color.parseColor("#FF7AD9")),
            null
        )
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val base = min(cx, cy) - 14f
        val speed = when (state) { "listening" -> 3f; "thinking" -> 7f; "speaking" -> 4f; else -> 0.7f }
        angle = (angle + speed) % 360f
        val pulse = if (state == "idle") 0.01f else 0.045f
        val r = base * (1f + pulse * sin(Math.toRadians((angle * 4).toDouble())).toFloat())
        c.drawCircle(cx, cy, r, fill)
        ring.strokeWidth = base * 0.09f
        ring.shader = shader
        c.save(); c.rotate(angle, cx, cy); c.drawCircle(cx, cy, r, ring); c.restore()
        if (state != "idle") {
            glow.strokeWidth = base * 0.04f
            glow.color = Color.argb(70, 160, 120, 255)
            c.drawCircle(cx, cy, r + base * 0.1f, glow)
        }
        icon.textSize = base * 0.7f
        val ty = cy - (icon.descent() + icon.ascent()) / 2f
        c.drawText(when (state) { "thinking" -> "💭"; "speaking" -> "🔊"; else -> "🎤" }, cx, ty, icon)
        postInvalidateOnAnimation()
    }
}
