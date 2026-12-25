package id.gembul

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.view.accessibility.AccessibilityEvent

class Media : NotificationListenerService()

class Split : AccessibilityService() {
    companion object {
        var me: Split? = null
    }
    override fun onServiceConnected() { me = this }
    override fun onUnbind(i: Intent?): Boolean { me = null; return false }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}
