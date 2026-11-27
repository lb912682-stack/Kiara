package com.kiara.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Display
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** Screen padhna, tap karna, type karna, scroll aur back/home. User ko Settings mein ise ON karna padta hai. */
class KiaraAccess : AccessibilityService() {
    companion object { @Volatile var instance: KiaraAccess? = null }

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun readScreen(): String {
        val root = rootInActiveWindow ?: return "screen unavailable"
        val sb = StringBuilder()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null || sb.length > 3500) return
            val t = n.text?.toString() ?: n.contentDescription?.toString()
            if (!t.isNullOrBlank()) sb.append(if (n.isClickable) "[btn] " else "").append(t.take(80)).append('\n')
            for (k in 0 until n.childCount) walk(n.getChild(k))
        }
        walk(root)
        return sb.toString().ifBlank { "screen empty" }
    }

    fun tap(text: String): String {
        val root = rootInActiveWindow ?: return "screen unavailable"
        for (n in root.findAccessibilityNodeInfosByText(text)) {
            var x: AccessibilityNodeInfo? = n
            while (x != null && !x.isClickable) x = x.parent
            if (x != null && x.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return "tapped"
        }
        return "not found on screen"
    }

    private fun findEditable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (n == null) return null
        if (n.isEditable) return n
        for (k in 0 until n.childCount) findEditable(n.getChild(k))?.let { return it }
        return null
    }

    fun typeText(text: String): String {
        val root = rootInActiveWindow ?: return "screen unavailable"
        val f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findEditable(root) ?: return "no input field"
        val b = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return if (f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) "typed" else "failed"
    }

    private fun findScrollable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (n == null) return null
        if (n.isScrollable) return n
        for (k in 0 until n.childCount) findScrollable(n.getChild(k))?.let { return it }
        return null
    }

    fun scroll(down: Boolean): String {
        val s = findScrollable(rootInActiveWindow) ?: return "nothing to scroll"
        val act = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        return if (s.performAction(act)) "scrolled" else "failed"
    }

    fun press(k: String): String {
        val g = when (k) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            else -> return "unknown key"
        }
        return if (performGlobalAction(g)) "done" else "failed"
    }

    /** Android 11+: screen ka screenshot JPEG base64 mein. */
    fun screenshotB64(): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        val latch = CountDownLatch(1)
        var out: String? = null
        takeScreenshot(Display.DEFAULT_DISPLAY, Executors.newSingleThreadExecutor(), object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                try {
                    val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                    val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    r.hardwareBuffer.close()
                    if (bmp != null) {
                        val w = 720
                        val sc = Bitmap.createScaledBitmap(bmp, w, bmp.height * w / bmp.width, true)
                        val bo = ByteArrayOutputStream()
                        sc.compress(Bitmap.CompressFormat.JPEG, 60, bo)
                        out = Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP)
                    }
                } catch (e: Exception) {}
                latch.countDown()
            }
            override fun onFailure(errorCode: Int) { latch.countDown() }
        })
        latch.await(8, TimeUnit.SECONDS)
        return out
    }
}
