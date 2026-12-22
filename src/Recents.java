package dev.stillhome;

import android.animation.LayoutTransition;
import android.app.*;
import android.app.usage.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import java.util.*;
import static android.view.ViewGroup.LayoutParams.*;

// Some phones turn off their recent apps screen when another launcher is the home app.
// This one lists the apps used since the phone started, newest first. Swiping a card up closes its app.
final class Recents extends FrameLayout {
    private static final long DAY = 24*60*60*1000L;
    private final Home home;
    private final LinearLayout row;
    private final HorizontalScrollView scroll;
    private final TextView none, all;

    static boolean allowed(Context context) {
        return context.getSystemService(AppOpsManager.class).unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),context.getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }

    private static SharedPreferences closed(Context context) {
        return context.getSharedPreferences("closed",Context.MODE_PRIVATE);
    }

    // Reads the usage log, so call it away from the main thread.
    static List<String> packages(Context context) {
        long now = System.currentTimeMillis();
        long from = Math.max(now-DAY,now-SystemClock.elapsedRealtime());
        Map<String,Long> used = new HashMap<>();
        UsageEvents events = context.getSystemService(UsageStatsManager.class).queryEvents(from,now);
        UsageEvents.Event event = new UsageEvents.Event();
        while (events != null && events.getNextEvent(event))
            if (event.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED)
                used.put(event.getPackageName(),event.getTimeStamp());
        SharedPreferences closed = closed(context);
        used.entrySet().removeIf(e -> e.getValue() <= closed.getLong(e.getKey(),0));
        // Another launcher is not an open app.
        Intent launchers = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (android.content.pm.ResolveInfo info : context.getPackageManager().queryIntentActivities(launchers,0))
            if (info.priority >= 0) used.remove(info.activityInfo.packageName);
        List<String> list = new ArrayList<>(used.keySet());
        list.sort((a,b) -> Long.compare(used.get(b),used.get(a)));
        return list;
    }

    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }

    Recents(Home home) {
        super(home);
        this.home = home;
        setBackgroundColor(0xb3080d0e);
        setOnClickListener(v -> hide());
        setContentDescription("Close recent apps");
        setVisibility(GONE);
        scroll = new HorizontalScrollView(home);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        scroll.setPadding(dp(16),0,dp(16),0);
        setClipChildren(false);
        row = new LinearLayout(home);
        row.setClipChildren(false);
        LayoutTransition moves = new LayoutTransition();
        moves.disableTransitionType(LayoutTransition.APPEARING);
        moves.disableTransitionType(LayoutTransition.DISAPPEARING);
        moves.disableTransitionType(LayoutTransition.CHANGE_APPEARING);
        moves.setStartDelay(LayoutTransition.CHANGE_DISAPPEARING,0);
        moves.setDuration(LayoutTransition.CHANGE_DISAPPEARING,180);
        row.setLayoutTransition(moves);
        scroll.addView(row,WRAP_CONTENT,MATCH_PARENT);
        addView(scroll,new LayoutParams(MATCH_PARENT,dp(280),Gravity.CENTER));
        none = text("No open apps",16);
        addView(none,new LayoutParams(WRAP_CONTENT,WRAP_CONTENT,Gravity.CENTER));
        all = text("Close all",15);
        all.setGravity(Gravity.CENTER);
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(0xff253031);
        pill.setCornerRadius(dp(24));
        all.setBackground(pill);
        all.setOnClickListener(v -> closeAll());
        LayoutParams place = new LayoutParams(dp(132),dp(48),Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        place.bottomMargin = dp(56);
        addView(all,place);
    }

    private TextView text(String value, int size) {
        TextView view = new TextView(getContext());
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(0xffeef8f6);
        return view;
    }

    void show(List<Home.App> apps) {
        row.removeAllViews();
        for (Home.App app : apps) {
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(156),dp(236));
            size.gravity = Gravity.CENTER_VERTICAL;
            size.setMargins(dp(6),0,dp(6),0);
            row.addView(new Card(app),size);
        }
        scroll.scrollTo(0,0);
        update();
        setVisibility(VISIBLE);
        setAlpha(0);
        animate().alpha(1).setDuration(160).start();
        scroll.setTranslationY(dp(160));
        scroll.animate().translationY(0).setDuration(220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
    }

    void hide() {
        if (getVisibility() != VISIBLE) return;
        animate().cancel();
        setVisibility(GONE);
        row.removeAllViews();
        home.recentsHidden();
    }

    private void update() {
        boolean empty = row.getChildCount() == 0;
        none.setVisibility(empty ? VISIBLE : GONE);
        all.setVisibility(empty ? GONE : VISIBLE);
    }

    private void end(Home.App app) {
        String pkg = app.component.getPackageName();
        closed(home).edit().putLong(pkg,System.currentTimeMillis()).apply();
        // Android keeps an app that is still working for the user, such as one that plays music.
        home.getSystemService(ActivityManager.class).killBackgroundProcesses(pkg);
    }

    private void closeAll() {
        all.setVisibility(GONE);
        int count = row.getChildCount();
        for (int i=0; i<count; i++) ((Card)row.getChildAt(i)).leave(Math.min(i,4)*40);
    }

    private final class Card extends LinearLayout {
        private final Home.App app;
        private final int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        private float startX, startY;
        private boolean moving, leaving;
        private VelocityTracker speed;

        Card(Home.App app) {
            super(home);
            this.app = app;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            setPadding(dp(10),dp(10),dp(10),dp(10));
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(0xff202c2c);
            shape.setCornerRadius(dp(24));
            setBackground(shape);
            setElevation(dp(6));
            setContentDescription(app.label);
            setOnClickListener(v -> home.launch(app));
            addView(home.icon(app),dp(64),dp(64));
            TextView name = text(app.label,15);
            name.setGravity(Gravity.CENTER);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(0,dp(12),0,0);
            name.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(name,MATCH_PARENT,WRAP_CONTENT);
        }

        void leave(long delay) {
            if (leaving) return;
            leaving = true;
            animate().translationY(-Recents.this.getHeight()*.75f).alpha(0).setStartDelay(delay).setDuration(180)
                    .withEndAction(() -> {
                        if (getParent() != row) return;
                        end(app);
                        row.removeView(this);
                        update();
                        if (row.getChildCount() == 0) hide();
                    }).start();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (leaving) return true;
            // The card moves with the finger, so measure against the screen.
            float x = e.getRawX(), y = e.getRawY();
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                startX = x;
                startY = y;
                moving = false;
                if (speed != null) speed.recycle();
                speed = VelocityTracker.obtain();
            }
            if (speed != null) {
                MotionEvent screen = MotionEvent.obtain(e);
                screen.setLocation(x,y);
                speed.addMovement(screen);
                screen.recycle();
            }
            float up = startY-y;
            if (action == MotionEvent.ACTION_MOVE && !moving && Math.abs(up) > slop && Math.abs(up) > Math.abs(x-startX)) {
                moving = true;
                setPressed(false);
                cancelLongPress();
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            if (!moving) {
                if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) recycle();
                return super.onTouchEvent(e);
            }
            float shift = up > 0 ? -up : -up*.2f;
            setTranslationY(shift);
            setAlpha(Math.max(.4f,1-Math.max(0,up)/dp(420)));
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                speed.computeCurrentVelocity(1000);
                boolean flung = speed.getYVelocity() < -dp(500) && up > dp(24);
                recycle();
                if (action == MotionEvent.ACTION_UP && (up > dp(100) || flung)) leave(0);
                else animate().translationY(0).alpha(1).setStartDelay(0).setDuration(160).start();
            }
            return true;
        }

        private void recycle() {
            if (speed != null) speed.recycle();
            speed = null;
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS);
        }
        @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
            if (action != AccessibilityNodeInfo.ACTION_DISMISS) return super.performAccessibilityAction(action,arguments);
            leave(0);
            return true;
        }
    }
}
