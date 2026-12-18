package dev.stillhome;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.text.Collator;
import java.util.*;
import java.util.concurrent.*;
import static android.view.ViewGroup.LayoutParams.*;

public final class Home extends Activity {
    private static final String[] DEFAULTS = {
        "org.chromium.webapk.a82c5a45297833318_v2",
        "org.chromium.webapk.a6b8021fba2bb1e85_v2",
        "dev.player", "org.Rekhta"
    };
    private static final int LIMIT = 5;
    private final List<String> pins = new ArrayList<>();
    private final Map<String,App> apps = new LinkedHashMap<>();
    private final ArrayList<App> results = new ArrayList<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private LinearLayout bottom, dock, drawer;
    private EditText search;
    private GridView grid;
    private TextView empty;
    private AlertDialog dialog;
    private SharedPreferences prefs;
    private int generation;
    private final Set<String> changed = new HashSet<>();
    private float startY;
    private boolean swipe;
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        public void onReceive(Context context, Intent event) {
            if (Intent.ACTION_PACKAGE_REMOVED.equals(event.getAction())
                    && event.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
            changed.add(event.getData().getSchemeSpecificPart());
            reload();
        }
    };

    private static class App {
        final ComponentName component;
        final String id, label;
        volatile Bitmap icon;
        App(ResolveInfo info, PackageManager pm) {
            component = new ComponentName(info.activityInfo.packageName, info.activityInfo.name);
            id = component.flattenToString();
            label = info.loadLabel(pm).toString().trim();
        }
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("home", MODE_PRIVATE);
        String saved = prefs.getString("pins", "");
        if (!saved.isEmpty()) Collections.addAll(pins, saved.split("\n"));
        FrameLayout root = new FrameLayout(this);
        root.setOnLongClickListener(v -> { settings(); return true; });
        root.setContentDescription("Home settings");
        bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER);
        bottom.setPadding(dp(8),0,dp(8),dp(12));
        GradientDrawable shade = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0,0x55000000});
        bottom.setBackground(shade);
        View arrow = new View(this) {
            protected void onDraw(Canvas c) {
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setColor(Color.WHITE);
                p.setStrokeWidth(dp(2));
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setShadowLayer(dp(3),0,1,Color.BLACK);
                int x=getWidth()/2, y=getHeight()/2;
                c.drawLine(x-dp(7),y+dp(2),x,y-dp(3),p);
                c.drawLine(x,y-dp(3),x+dp(7),y+dp(2),p);
            }
        };
        arrow.setContentDescription("All apps");
        arrow.setOnClickListener(v -> open());
        bottom.addView(arrow,dp(80),dp(48));
        dock = new LinearLayout(this);
        dock.setGravity(Gravity.CENTER);
        bottom.addView(dock,MATCH_PARENT,dp(68));
        root.addView(bottom,new FrameLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT,Gravity.BOTTOM));
        makeDrawer();
        root.addView(drawer,MATCH_PARENT,MATCH_PARENT);
        setContentView(root);
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        filter.addDataScheme("package");
        registerReceiver(changes,filter);
        reload();
    }

    private void makeDrawer() {
        drawer = new LinearLayout(this);
        drawer.setOrientation(LinearLayout.VERTICAL);
        drawer.setPadding(dp(12),dp(18),dp(12),0);
        drawer.setBackgroundColor(0xff101819);
        drawer.setVisibility(View.GONE);
        drawer.setFocusableInTouchMode(true);
        LinearLayout bar = new LinearLayout(this);
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(0xff253031);
        pill.setCornerRadius(dp(28));
        bar.setBackground(pill);
        search = new EditText(this);
        search.setHint("Search apps");
        search.setBackground(null);
        search.setPadding(dp(20),0,0,0);
        search.setTextSize(17);
        search.setSingleLine();
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setOnEditorActionListener((v,id,e) -> {
            if (!results.isEmpty()) launch(results.get(0));
            return true;
        });
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(Editable s){ filter(); grid.setSelection(0); }
        });
        bar.addView(search,new LinearLayout.LayoutParams(0,MATCH_PARENT,1));
        TextView menu = new TextView(this);
        menu.setText("⋮");
        menu.setTextSize(26);
        menu.setGravity(Gravity.CENTER);
        menu.setContentDescription("Home settings");
        menu.setOnClickListener(v -> settings());
        bar.addView(menu,dp(52),MATCH_PARENT);
        drawer.addView(bar,MATCH_PARENT,dp(54));
        grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(80));
        grid.setPadding(0,dp(20),0,dp(16));
        grid.setClipToPadding(false);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p,v,i,id) -> launch(results.get(i)));
        grid.setOnItemLongClickListener((p,v,i,id) -> { options(results.get(i)); return true; });
        drawer.addView(grid,MATCH_PARENT,MATCH_PARENT);
        empty = new TextView(this);
        empty.setGravity(Gravity.CENTER);
        drawer.addView(empty,MATCH_PARENT,MATCH_PARENT);
        grid.setEmptyView(empty);
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        public int getCount(){ return results.size(); }
        public App getItem(int i){ return results.get(i); }
        public long getItemId(int i){ return i; }
        public View getView(int i, View recycled, ViewGroup parent) {
            LinearLayout cell = (LinearLayout)recycled;
            if (cell == null) {
                cell = new LinearLayout(Home.this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(dp(3),dp(8),dp(3),dp(10));
                cell.addView(new ImageView(Home.this),dp(52),dp(52));
                TextView name = new TextView(Home.this);
                name.setTextSize(13);
                name.setLines(2);
                name.setGravity(Gravity.CENTER_HORIZONTAL);
                name.setPadding(0,dp(6),0,0);
                name.setEllipsize(TextUtils.TruncateAt.END);
                cell.addView(name,MATCH_PARENT,WRAP_CONTENT);
            }
            App app = getItem(i);
            bind((ImageView)cell.getChildAt(0),app);
            ((TextView)cell.getChildAt(1)).setText(app.label);
            return cell;
        }
    };

    private void filter() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        results.clear();
        for (App app : apps.values())
            if (app.label.toLowerCase(Locale.ROOT).contains(q)
                || app.component.getPackageName().toLowerCase(Locale.ROOT).contains(q)) results.add(app);
        empty.setText(q.isEmpty() ? "No apps installed" : "No matching apps");
        adapter.notifyDataSetChanged();
    }

    private void reload() {
        int version = ++generation;
        worker.execute(() -> {
            PackageManager pm = getPackageManager();
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            ArrayList<App> list = new ArrayList<>();
            for (ResolveInfo info : pm.queryIntentActivities(query,0)) {
                if (info.activityInfo.exported && !getPackageName().equals(info.activityInfo.packageName))
                    list.add(new App(info,pm));
            }
            Collator order = Collator.getInstance();
            list.sort((a,b) -> order.compare(a.label,b.label));
            main.post(() -> {
                if (version != generation) return;
                Map<String,App> previous = new HashMap<>(apps);
                apps.clear();
                for (App app : list) {
                    App old = previous.get(app.id);
                    if (old != null && !changed.contains(app.component.getPackageName()))
                        app.icon = old.icon;
                    apps.put(app.id,app);
                }
                changed.clear();
                if (!prefs.contains("pins")) {
                    for (String pkg : DEFAULTS) pinPackage(pkg);
                    for (String pkg : new String[]{"com.android.dialer","com.google.android.dialer",
                            "com.android.chrome","com.android.camera","com.android.camera2","com.android.settings"}) {
                        if (pins.size() >= 4) break;
                        pinPackage(pkg);
                    }
                    for (String id : apps.keySet()) {
                        if (pins.size() >= 4) break;
                        if (!pins.contains(id)) pins.add(id);
                    }
                    save();
                }
                drawDock();
                filter();
            });
        });
    }

    private void pinPackage(String pkg) {
        for (App a : apps.values()) if (pkg.equals(a.component.getPackageName())) {
            pins.add(a.id);
            break;
        }
    }

    private final Set<App> pending = new HashSet<>();
    private void bind(ImageView image, App app) {
        image.setImageBitmap(app.icon);
        image.setTag(app);
        if (app.icon != null || !pending.add(app)) return;
        int size = dp(54);
        worker.execute(() -> {
            PackageManager pm = getPackageManager();
            Bitmap bitmap = Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);
            try {
                Drawable icon = pm.getActivityIcon(app.component);
                icon.setBounds(0,0,size,size);
                icon.draw(new Canvas(bitmap));
            } catch (PackageManager.NameNotFoundException | RuntimeException ex) {
                Drawable icon = pm.getDefaultActivityIcon();
                icon.setBounds(0,0,size,size);
                icon.draw(new Canvas(bitmap));
            }
            app.icon = bitmap;
            main.post(() -> {
                pending.remove(app);
                for (int i=0;i<dock.getChildCount();i++) {
                    View v = dock.getChildAt(i);
                    if (v.getTag()==app) ((ImageView)v).setImageBitmap(bitmap);
                }
                for (int i=0;i<grid.getChildCount();i++) {
                    View v = ((LinearLayout)grid.getChildAt(i)).getChildAt(0);
                    if (v.getTag()==app) ((ImageView)v).setImageBitmap(bitmap);
                }
            });
        });
    }

    private void save() {
        prefs.edit().putString("pins",TextUtils.join("\n",pins)).apply();
    }

    private void drawDock() {
        dock.removeAllViews();
        if (pins.removeIf(id -> !apps.containsKey(id))) save();
        for (String id : pins) {
            App app = apps.get(id);
            ImageView icon = new ImageView(this);
            icon.setContentDescription(app.label);
            icon.setPadding(dp(4),dp(7),dp(4),dp(7));
            icon.setOnClickListener(v -> launch(app));
            icon.setOnLongClickListener(v -> { options(app); return true; });
            bind(icon,app);
            dock.addView(icon,new LinearLayout.LayoutParams(0,MATCH_PARENT,1));
        }
    }

    private void options(App app) {
        ArrayList<String> actions = new ArrayList<>();
        int pos = pins.indexOf(app.id);
        if (pos < 0) actions.add("Pin to home");
        else {
            if (pos>0) actions.add("Move left");
            if (pos<pins.size()-1) actions.add("Move right");
            actions.add("Remove from home");
        }
        actions.add("App info");
        choose(app.label,actions.toArray(new String[0]),i -> {
            if (!apps.containsKey(app.id) || pins.indexOf(app.id) != pos) return;
            switch (actions.get(i)) {
                case "Pin to home":
                    if (pins.size() >= LIMIT) { toast("Remove a pin first"); return; }
                    pins.add(app.id);
                    break;
                case "Move left": Collections.swap(pins,pos,pos-1); break;
                case "Move right": Collections.swap(pins,pos,pos+1); break;
                case "Remove from home": pins.remove(app.id); break;
                default:
                    start(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package",app.component.getPackageName(),null)));
                    return;
            }
            save();
            drawDock();
        });
    }

    private void choose(String title,String[] names,java.util.function.IntConsumer selected) {
        dialog = new AlertDialog.Builder(this).setTitle(title)
                .setItems(names,(d,i) -> selected.accept(i)).show();
    }

    private void settings() {
        choose("Still Home",new String[]{"Wallpaper","Choose home app (switch to XOS)"}, i ->
            start(new Intent(i==0 ? Intent.ACTION_SET_WALLPAPER : Settings.ACTION_HOME_SETTINGS)));
    }

    private void toast(String msg) { Toast.makeText(this,msg,Toast.LENGTH_SHORT).show(); }

    private void start(Intent intent) {
        try { startActivity(intent); }
        catch (ActivityNotFoundException | SecurityException e) { toast("Unavailable on this device"); }
    }

    private void launch(App app) {
        close();
        start(Intent.makeMainActivity(app.component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
    }

    private void open() {
        if (drawer.isShown()) return;
        bottom.setVisibility(View.INVISIBLE);
        drawer.setVisibility(View.VISIBLE);
        drawer.requestFocus();
        drawer.setTranslationY(dp(64));
        drawer.setAlpha(0);
        drawer.animate().alpha(1).translationY(0).setDuration(190).start();
    }

    private void close() {
        if (dialog != null) dialog.dismiss();
        if (!drawer.isShown()) return;
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(),0);
        search.setText("");
        search.clearFocus();
        drawer.animate().cancel();
        bottom.setVisibility(View.VISIBLE);
        drawer.setVisibility(View.GONE);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked()==MotionEvent.ACTION_DOWN) {
            startY=e.getY();
            swipe=!drawer.isShown();
        } else if (swipe && e.getActionMasked()==MotionEvent.ACTION_MOVE && startY-e.getY()>dp(42)) {
            swipe=false;
            MotionEvent cancel=MotionEvent.obtain(e);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            open();
            return true;
        }
        return super.dispatchTouchEvent(e);
    }

    @Override public void onBackPressed() { close(); }
    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); close(); }
    @Override protected void onDestroy() {
        if (dialog != null) dialog.dismiss();
        ++generation;
        unregisterReceiver(changes);
        worker.shutdownNow();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
