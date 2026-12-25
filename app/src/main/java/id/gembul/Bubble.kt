package id.gembul

import android.app.Service
import android.content.*
import android.graphics.PixelFormat
import android.media.AudioManager
import android.view.*
import android.widget.*

fun Context.mediaKey(code: Int) {
    val a = getSystemService(AudioManager::class.java)
    a.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
    a.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
}

class Bubble : Service() {
    private var panel: LinearLayout? = null
    override fun onBind(i: Intent?) = null
    override fun onCreate() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun button(t: String, f: () -> Unit) = box.addView(Button(this).apply { text = t; textSize = 20f; setOnClickListener { f() } })
        button("🏠") {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            stopSelf()
        }
        button("⏯") { mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
        button("⏭") { mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) }
        val lp = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        getSystemService(WindowManager::class.java).addView(box, lp)
        panel = box
    }
    override fun onDestroy() { panel?.let { getSystemService(WindowManager::class.java).removeView(it) } }
}
