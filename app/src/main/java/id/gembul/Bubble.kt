package id.gembul

import android.animation.ValueAnimator
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.IBinder
import android.view.*
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView

fun Context.mediaKey(code: Int) {
    val a = getSystemService(AudioManager::class.java)
    a.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
    a.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
}

/**
 * Floating Bubble Mengambang ala AssistiveTouch / CarPlay:
 * Tetap melayang di atas Split Screen, bisa digeser bebas,
 * punya indikator animasi AI & tombol kontrol cepat.
 */
class Bubble : Service() {
    companion object {
        var isRunning = false
    }

    private var wm: WindowManager? = null
    private var rootView: LinearLayout? = null
    private var pulseAnim: ValueAnimator? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        wm = getSystemService(WindowManager::class.java)
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val bg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xE6101B38.toInt(), 0xE6080E20.toInt())
        ).apply {
            cornerRadius = dp(26).toFloat()
            setStroke(dp(2), 0xFF38BDF8.toInt())
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = bg
            setPadding(dp(8), dp(10), dp(8), dp(10))
            elevation = dp(12).toFloat()
        }

        fun pillButton(label: String, tintBg: Int, action: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 18f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(tintBg)
                }
                val lp = LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                    setMargins(0, dp(4), 0, dp(4))
                }
                layoutParams = lp
                setOnClickListener { action() }
            }
        }

        // Tombol AI / Gembul Orb (berdenyut)
        val orbBtn = pillButton("🎙", 0xFF0284C7.toInt()) {
            val i = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("action", "talk")
            }
            startActivity(i)
        }

        pulseAnim = ValueAnimator.ofFloat(0.92f, 1.08f).apply {
            duration = 1100
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val s = it.animatedValue as Float
                orbBtn.scaleX = s
                orbBtn.scaleY = s
            }
            start()
        }

        container.addView(orbBtn)
        container.addView(pillButton("⏯", 0x33FFFFFF) { mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) })
        container.addView(pillButton("⏭", 0x33FFFFFF) { mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) })
        container.addView(pillButton("🏠", 0xFF2563EB.toInt()) {
            startActivity(Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            })
            stopSelf()
        })

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = dp(12)
            y = 0
        }

        // Fitur geser (drag) floating bubble dengan mulus
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = lp.x
                    initY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = initX - (event.rawX - touchX).toInt()
                    lp.y = initY + (event.rawY - touchY).toInt()
                    runCatching { wm?.updateViewLayout(container, lp) }
                    true
                }
                else -> false
            }
        }

        wm?.addView(container, lp)
        rootView = container
    }

    override fun onDestroy() {
        isRunning = false
        pulseAnim?.cancel()
        rootView?.let { runCatching { wm?.removeView(it) } }
        super.onDestroy()
    }
}
