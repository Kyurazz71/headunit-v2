package id.gembul

import android.accessibilityservice.AccessibilityService
import android.content.*
import android.graphics.*
import android.service.notification.NotificationListenerService
import android.view.View
import android.view.accessibility.AccessibilityEvent

class Media : NotificationListenerService()

class Split : AccessibilityService() {
    companion object { var me: Split? = null }
    override fun onServiceConnected() { me = this }
    override fun onUnbind(i: Intent?): Boolean { me = null; return false }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}

/** Jalan neon, mobil, dan speedometer. */
class Road(c: Context) : View(c) {
    var speed = 0
    private var phase = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val x = w / 2; val horizon = h * 0.45f
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(0xFF030A24.toInt(), 0xFF0C55B8.toInt(), 0xFF020718.toInt()), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(0f, 0f, w, h, 40f, 40f, p); p.shader = null
        p.color = 0xAA35D6FF.toInt(); p.strokeWidth = 4f
        for (i in -5..5) c.drawLine(x, horizon, x + i * w * .22f, h, p)
        for (i in 0..5) { val t = ((i + phase) / 6f); val y = horizon + (h - horizon) * t * t
            c.drawLine(x - w * t * .6f, y, x + w * t * .6f, y, p) }
        val u = h / 100
        p.color = Color.BLACK; c.drawRoundRect(x - 23*u, 83*u, x - 14*u, 94*u, 3*u, 3*u, p); c.drawRoundRect(x + 14*u, 83*u, x + 23*u, 94*u, 3*u, 3*u, p)
        p.color = 0xFFC9D3E3.toInt(); c.drawRoundRect(x - 24*u, 72*u, x + 24*u, 89*u, 7*u, 7*u, p)
        c.drawPath(Path().apply { moveTo(x - 17*u, 73*u); lineTo(x - 11*u, 62*u); lineTo(x + 11*u, 62*u); lineTo(x + 17*u, 73*u); close() }, p)
        p.color = 0xFF17233D.toInt(); c.drawRoundRect(x - 11*u, 64*u, x + 11*u, 72*u, 2*u, 2*u, p)
        p.color = 0xFFFF3048.toInt(); c.drawRect(x - 21*u, 77*u, x - 10*u, 80*u, p); c.drawRect(x + 10*u, 77*u, x + 21*u, 80*u, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 3*u
        p.color = 0x55FFFFFF; c.drawArc(x - 24*u, 6*u, x + 24*u, 54*u, 150f, 240f, false, p)
        p.color = 0xFF35E6FF.toInt(); c.drawArc(x - 24*u, 6*u, x + 24*u, 54*u, 150f, 240f * (speed / 180f).coerceAtMost(1f), false, p)
        p.style = Paint.Style.FILL; p.color = Color.WHITE; p.textAlign = Paint.Align.CENTER
        p.textSize = 19*u; c.drawText("$speed", x, 35*u, p); p.textSize = 6*u; c.drawText("km/jam", x, 45*u, p)
        if (speed > 0) { phase = (phase + speed / 600f) % 1f; postInvalidateDelayed(33) } else invalidate0()
    }
    private fun invalidate0() { postInvalidateDelayed(500) }
}
