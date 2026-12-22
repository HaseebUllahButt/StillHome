package dev.stillhome;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.view.accessibility.AccessibilityEvent;

// Android lets only an accessibility service open the system's recent apps screen.
// The service asks for no events and cannot read the screen.
public final class Recents extends AccessibilityService {
    private static Recents active;

    static boolean on() { return active != null; }

    static boolean show() {
        return active != null && active.performGlobalAction(GLOBAL_ACTION_RECENTS);
    }

    @Override protected void onServiceConnected() { active = this; }
    @Override public boolean onUnbind(Intent intent) { active = null; return false; }
    @Override public void onDestroy() { active = null; super.onDestroy(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}
}
