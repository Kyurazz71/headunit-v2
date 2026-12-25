package id.gembul

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.KeyEvent

data class NavCue(
    val active: Boolean = false,
    val distance: String = "",
    val instruction: String = "",
    val road: String = "",
    val eta: String = "",
    val direction: NavDirection = NavDirection.STRAIGHT
)

enum class NavDirection {
    LEFT, RIGHT, SLIGHT_LEFT, SLIGHT_RIGHT, U_TURN, ROUNDABOUT, STRAIGHT, ARRIVE
}

object NavStateHolder {
    @Volatile
    var currentNav: NavCue = NavCue()
}

class Media : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        if (pkg == "com.google.android.apps.maps" || pkg == "com.waze") {
            parseNavigationNotification(sbn.notification)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        if (pkg == "com.google.android.apps.maps" || pkg == "com.waze") {
            NavStateHolder.currentNav = NavCue(active = false)
        }
    }

    private fun parseNavigationNotification(notification: Notification) {
        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()

        val combined = "$title $text $bigText".lowercase()
        if (combined.isBlank()) return

        // Extract distance like "250 m", "1.2 km", "800 m"
        val distRegex = Regex("(\d+(?:[.,]\d+)?\s*(?:m|km|meter|mnt|min))", RegexOption.IGNORE_CASE)
        val distMatch = distRegex.find(title) ?: distRegex.find(text)
        val distance = distMatch?.groupValues?.get(1) ?: ""

        val dir = when {
            "putar balik" in combined || "u-turn" in combined -> NavDirection.U_TURN
            "bundaran" in combined || "roundabout" in combined -> NavDirection.ROUNDABOUT
            "serong kiri" in combined || "slight left" in combined -> NavDirection.SLIGHT_LEFT
            "serong kanan" in combined || "slight right" in combined -> NavDirection.SLIGHT_RIGHT
            "kiri" in combined || "left" in combined -> NavDirection.LEFT
            "kanan" in combined || "right" in combined -> NavDirection.RIGHT
            "tiba" in combined || "tujuan" in combined || "arrive" in combined -> NavDirection.ARRIVE
            else -> NavDirection.STRAIGHT
        }

        val road = when {
            text.isNotBlank() && text != distance -> text
            title.isNotBlank() && title != distance -> title.replace(distance, "").trim()
            else -> "Ikuti rute peta"
        }

        val instruction = when (dir) {
            NavDirection.LEFT -> "Belok Kiri"
            NavDirection.RIGHT -> "Belok Kanan"
            NavDirection.SLIGHT_LEFT -> "Serong Kiri"
            NavDirection.SLIGHT_RIGHT -> "Serong Kanan"
            NavDirection.U_TURN -> "Putar Balik"
            NavDirection.ROUNDABOUT -> "Masuk Bundaran"
            NavDirection.ARRIVE -> "Tiba di Tujuan"
            NavDirection.STRAIGHT -> "Lurus Terus"
        }

        NavStateHolder.currentNav = NavCue(
            active = true,
            distance = distance.ifBlank { "Rute Aktif" },
            instruction = instruction,
            road = road,
            eta = subText,
            direction = dir
        )
    }
}

class PowerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_POWER_CONNECTED) {
            val prefs = context.getSharedPreferences("gembul", Context.MODE_PRIVATE)
            if (prefs.getBoolean("auto_launch", true)) {
                val launch = Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra("from_power", true)
                }
                runCatching { context.startActivity(launch) }
            }
        }
    }
}

fun Context.mediaKey(code: Int) {
    val am = getSystemService(AudioManager::class.java)
    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
}
