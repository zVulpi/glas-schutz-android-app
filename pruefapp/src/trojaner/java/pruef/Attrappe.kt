package pruef

/** Leere Bedienungshilfe ohne jede Funktion. */
class Attrappe : android.accessibilityservice.AccessibilityService() {
    override fun onAccessibilityEvent(e: android.view.accessibility.AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
}

/** Geräteverwaltung ohne jede Befugnis. */
class Verwaltung : android.app.admin.DeviceAdminReceiver()
