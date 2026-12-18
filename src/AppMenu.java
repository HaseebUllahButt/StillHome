package dev.stillhome;

import android.app.Activity;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;
import static android.view.ViewGroup.LayoutParams.*;

final class AppMenu {
    private final Activity home;
    private final LinearLayout rows;
    private final PopupWindow popup;
    private final LauncherApps launcher;

    private int dp(int value) {
        return Math.round(value * home.getResources().getDisplayMetrics().density);
    }

    AppMenu(Activity home, String label, Bitmap icon) {
        this.home = home;
        launcher = home.getSystemService(LauncherApps.class);
        ScrollView scroll = new ScrollView(home);
        rows = new LinearLayout(home);
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows,MATCH_PARENT,WRAP_CONTENT);
        popup = new PopupWindow(scroll,WRAP_CONTENT,WRAP_CONTENT,true);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xff202c2c);
        background.setCornerRadius(dp(20));
        popup.setBackgroundDrawable(background);
        popup.setElevation(dp(12));
        popup.setOutsideTouchable(true);
        popup.setIsLaidOutInScreen(true);
        popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NEEDED);
        TextView title = row(label);
        title.setTextSize(17);
        title.setTextColor(0xffa2e6ce);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setAccessibilityHeading(true);
        if (icon != null) {
            BitmapDrawable image = new BitmapDrawable(home.getResources(),icon);
            image.setBounds(0,0,dp(32),dp(32));
            title.setCompoundDrawablesRelative(image,null,null,null);
            title.setCompoundDrawablePadding(dp(12));
        }
        title.setMinHeight(dp(58));
        divider();
    }

    private void divider() {
        View line = new View(home);
        line.setBackgroundColor(0x25ffffff);
        rows.addView(line,MATCH_PARENT,1);
    }

    private TextView row(String label) {
        TextView text = new TextView(home);
        text.setText(label);
        text.setTextSize(16);
        text.setMaxLines(1);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        text.setPaddingRelative(dp(18),dp(6),dp(18),dp(6));
        text.setMinHeight(dp(48));
        rows.addView(text,MATCH_PARENT,WRAP_CONTENT);
        return text;
    }

    void action(String label, Runnable run) {
        TextView text = row(label);
        text.setBackgroundResource(android.R.drawable.list_selector_background);
        text.setFocusable(true);
        text.setOnClickListener(v -> {
            dismiss();
            run.run();
        });
    }

    List<ShortcutInfo> shortcuts(ComponentName app) {
        try {
            if (launcher.hasShortcutHostPermission()) {
                List<ShortcutInfo> found = launcher.getShortcuts(new LauncherApps.ShortcutQuery()
                        .setPackage(app.getPackageName()).setActivity(app)
                        .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST |
                                LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC),android.os.Process.myUserHandle());
                if (found != null) {
                    List<ShortcutInfo> enabled = new ArrayList<>();
                    for (ShortcutInfo item : found)
                        if (item.isEnabled() && !TextUtils.isEmpty(item.getShortLabel())) enabled.add(item);
                    enabled.sort(Comparator.comparingInt(ShortcutInfo::getRank));
                    return enabled;
                }
            }
        } catch (RuntimeException ignored) { /* Host permission can change. */ }
        return Collections.emptyList();
    }

    void show(View anchor, List<ShortcutInfo> shortcuts) {
        if (!shortcuts.isEmpty()) divider();
        for (ShortcutInfo item : shortcuts) {
            action(item.getShortLabel().toString(), () -> {
                try {
                    launcher.startShortcut(item,null,null);
                } catch (RuntimeException e) {
                    Toast.makeText(home,"Shortcut unavailable",Toast.LENGTH_SHORT).show();
                }
            });
        }
        Rect area = new Rect();
        anchor.getWindowVisibleDisplayFrame(area);
        area.inset(dp(8),dp(8));
        if (area.isEmpty()) return;
        int[] point = new int[2];
        anchor.getLocationOnScreen(point);
        int width = Math.min(dp(232),area.width());
        rows.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
        int height = Math.min(rows.getMeasuredHeight(),area.height());
        int x = point[0]+(anchor.getWidth()-width)/2;
        int y = point[1]-height-dp(4);
        if (y<area.top) y = point[1]+anchor.getHeight()+dp(4);
        popup.setWidth(width);
        popup.setHeight(height);
        popup.showAtLocation(anchor,Gravity.TOP | Gravity.LEFT,
                Math.max(area.left,Math.min(x,area.right-width)),
                Math.max(area.top,Math.min(y,area.bottom-height)));
    }

    void dismiss() { popup.dismiss(); }
}
