package dev.stillhome;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.*;
import android.content.res.Configuration;
import android.content.pm.ResolveInfo;
import android.graphics.*;
import android.os.Build;
import android.provider.Settings;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;

// XOS ignores its square button while another launcher is the home app. This clear touch area lies over
// that button and opens Still Home's recent apps instead. The service cannot read the screen.
public final class SquareButton extends AccessibilityService {
    private static SquareButton active;
    private WindowManager windows;
    private View area;
    // Android ends this thin strip above the button bar, or at the screen edge in a full-screen app.
    private View strip;
    private final BroadcastReceiver lock = new BroadcastReceiver() {
        public void onReceive(Context context, Intent event) { place(); }
    };

    static boolean on() { return active != null; }
    // True when the button worked before and nobody turned it off. A crash or a forced stop leaves this set.
    static boolean lost(Context context) {
        return active == null && context.getSharedPreferences("home",MODE_PRIVATE).getBoolean("square",false);
    }

    private void remember(boolean on) {
        getSharedPreferences("home",MODE_PRIVATE).edit().putBoolean("square",on).apply();
    }

    static void refresh() { if (active != null) active.place(); }

    @Override protected void onServiceConnected() {
        active = this;
        remember(true);
        windows = getSystemService(WindowManager.class);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(lock,filter);
        WindowManager.LayoutParams at = new WindowManager.LayoutParams(1,WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
        at.gravity = Gravity.TOP | Gravity.LEFT;
        at.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
        at.setTitle("Still Home bar check");
        strip = new View(this);
        strip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        strip.addOnLayoutChangeListener((v,l,t,right,b,ol,ot,or,ob) -> v.post(this::place));
        windows.addView(strip,at);
    }

    private boolean barShown(int screen, int height) {
        int[] top = new int[2];
        strip.getLocationOnScreen(top);
        return strip.getHeight() > 0 && top[1]+strip.getHeight() <= screen-height/2;
    }

    private int barHeight() {
        int id = getResources().getIdentifier("navigation_bar_height","dimen","android");
        return id == 0 ? 0 : getResources().getDimensionPixelSize(id);
    }

    // Covers the button only where it is on screen: unlocked, upright and with three buttons.
    private void place() {
        if (strip == null) return;
        boolean wanted = getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT
                && Settings.Secure.getInt(getContentResolver(),"navigation_mode",0) == 0
                && !getSystemService(KeyguardManager.class).isKeyguardLocked();
        int height = barHeight();
        Point screen = new Point();
        getSystemService(android.hardware.display.DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY)
                .getRealSize(screen);
        if (!wanted || height == 0 || !barShown(screen.y,height)) { remove(); return; }
        WindowManager.LayoutParams at = new WindowManager.LayoutParams(screen.x/5,height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,PixelFormat.TRANSLUCENT);
        at.gravity = Gravity.TOP | Gravity.LEFT;
        boolean right = getSharedPreferences("home",MODE_PRIVATE).getBoolean("squareRight",false);
        at.x = screen.x*(right ? 3 : 1)/4-at.width/2;
        at.y = screen.y-height;
        at.setTitle("Still Home square button");
        if (Build.VERSION.SDK_INT >= 30) {
            at.setFitInsetsTypes(0);
            at.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        if (area != null) { windows.updateViewLayout(area,at); return; }
        area = new View(this);
        area.setBackground(AppMenu.feedback(height/2));
        area.setContentDescription("Recent apps");
        area.setOnClickListener(v -> press());
        windows.addView(area,at);
    }

    private void remove() {
        if (area != null) windows.removeView(area);
        area = null;
    }

    private void press() {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo current = getPackageManager().resolveActivity(home,0);
        boolean ours = current != null && getPackageName().equals(current.activityInfo.packageName);
        if (!ours) performGlobalAction(GLOBAL_ACTION_RECENTS);
        else if (!Home.pressSquare()) performGlobalAction(GLOBAL_ACTION_HOME);
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        place();
    }
    @Override public boolean onUnbind(Intent intent) {
        remember(false);
        return super.onUnbind(intent);
    }
    @Override public void onDestroy() {
        if (active == this) {
            active = null;
            unregisterReceiver(lock);
            remove();
            windows.removeView(strip);
            strip = null;
        }
        super.onDestroy();
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}
}
