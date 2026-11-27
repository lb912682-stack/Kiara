package com.kiara.assistant

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.abs

/** Screen par tairta hua Kiara bubble (drag kar sakte ho, tap = bolo). */
class Overlay(private val ctx: Context, private val onTap: () -> Unit) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val tv = TextView(ctx)
    private val size = (56 * ctx.resources.displayMetrics.density).toInt()
    private val lp = WindowManager.LayoutParams(
        size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    )

    init {
        tv.text = "🌸"; tv.textSize = 24f; tv.gravity = Gravity.CENTER; tv.alpha = 0.9f
        tv.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#E0568B")) }
        lp.gravity = Gravity.TOP or Gravity.START; lp.x = 20; lp.y = 400
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        tv.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - sx).toInt(); val dy = (e.rawY - sy).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    lp.x = ox + dx; lp.y = oy + dy; wm.updateViewLayout(tv, lp); true
                }
                MotionEvent.ACTION_UP -> { if (!moved) onTap(); true }
                else -> false
            }
        }
        wm.addView(tv, lp)
    }

    fun state(s: String) { tv.post { tv.text = s } }
    fun remove() { try { wm.removeView(tv) } catch (e: Exception) {} }
}
