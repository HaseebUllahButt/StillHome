package dev.stillhome;

import android.app.Activity;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import static android.view.ViewGroup.LayoutParams.*;

final class AppMenu {
    private final Activity home;
    private final LinearLayout rows;
    private final PopupWindow popup;

    private int dp(int value) {
        return Math.round(value * home.getResources().getDisplayMetrics().density);
    }

    AppMenu(Activity home, String label, Bitmap icon) {
        this.home = home;
        ScrollView scroll = new ScrollView(home);
        rows = new LinearLayout(home);
        rows.setPadding(dp(4),0,dp(4),dp(4));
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
        title.setMinHeight(dp(54));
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
        text.setTextSize(15);
        text.setMaxLines(1);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        text.setPaddingRelative(dp(14),dp(6),dp(14),dp(6));
        text.setMinHeight(dp(48));
        rows.addView(text,MATCH_PARENT,WRAP_CONTENT);
        return text;
    }

    static Drawable feedback(int radius) {
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(0x1ca2e6ce);
        fill.setCornerRadius(radius);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed},fill);
        states.addState(new int[]{android.R.attr.state_focused},fill);
        return states;
    }

    void action(int resource, String label, Runnable run) {
        TextView text = row(label);
        boolean destructive = resource == R.drawable.uninstall;
        text.setTextColor(destructive ? 0xffffaea6 : 0xffeef8f6);
        Drawable symbol = home.getDrawable(resource).mutate();
        symbol.setTint(destructive ? 0xffffaea6 : 0xffa2d8cb);
        text.setCompoundDrawablesRelativeWithIntrinsicBounds(symbol,null,null,null);
        text.setCompoundDrawablePadding(dp(12));
        text.setBackground(feedback(dp(14)));
        text.setFocusable(true);
        text.setOnClickListener(v -> {
            dismiss();
            run.run();
        });
    }

    void show(View anchor) {
        Rect area = new Rect();
        anchor.getWindowVisibleDisplayFrame(area);
        area.inset(dp(8),dp(8));
        if (area.isEmpty()) return;
        int[] point = new int[2];
        anchor.getLocationOnScreen(point);
        int width = Math.min(dp(236),area.width());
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
