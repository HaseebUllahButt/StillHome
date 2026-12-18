package dev.stillhome;

import android.app.*;
import android.app.admin.DevicePolicyManager;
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
    private AppMenu menu;
    private final Share share = new Share();
    private boolean opening, refreshPending;
    private String query;
    private final ExecutorService shortcuts = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private volatile int generation;
    private Icons icons;
    // Serialize cache writes even across activity and density changes.
    private static final Handler loader;
    static {
        HandlerThread thread = new HandlerThread("icons");
        thread.start();
        loader = new Handler(thread.getLooper());
    }
    private int binds, misses;
    private final List<Runnable> completed = new ArrayList<>();
    private boolean ready;
    private final Set<String> changed = new HashSet<>();
    private float startY;
    private boolean swipe;
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        public void onReceive(Context context, Intent event) {
            if (Intent.ACTION_PACKAGE_REMOVED.equals(event.getAction())
                    && event.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
            String pkg = event.getData().getSchemeSpecificPart();
            dismissMenu();
            changed.add(pkg);
            loader.post(() -> icons.invalidate(pkg));
            reload();
        }
    };

    private static class App {
        final ComponentName component;
        final String id, label, match, key;
        final boolean system;
        final Set<Icon> targets = Collections.newSetFromMap(new WeakHashMap<>());
        int pending;
        StaticLayout layout;
        App(ResolveInfo info, PackageManager pm, String config) {
            component = new ComponentName(info.activityInfo.packageName, info.activityInfo.name);
            id = component.flattenToString();
            label = info.loadLabel(pm).toString().trim();
            String pkg = component.getPackageName();
            match = (label + "\n" + pkg).toLowerCase(Locale.ROOT);
            ApplicationInfo ai = info.activityInfo.applicationInfo;
            system = (ai.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
            String identity = id + "|" + ai.sourceDir + "|" + new java.io.File(ai.sourceDir).lastModified() + "|"
                    + info.getIconResource() + "|" + config;
            key = pkg + "_i_" + UUID.nameUUIDFromBytes(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Share.clean(this);
        icons = new Icons(getApplicationContext(),dp(48));
        Display display = getDisplay();
        if (display != null) {
            Display.Mode current = display.getMode();
            for (Display.Mode mode : display.getSupportedModes()) {
                if (mode.getPhysicalWidth() == current.getPhysicalWidth()
                        && mode.getPhysicalHeight() == current.getPhysicalHeight()
                        && Math.abs(mode.getRefreshRate()-90f) < .5f) {
                    WindowManager.LayoutParams params = getWindow().getAttributes();
                    params.preferredDisplayModeId = mode.getModeId();
                    getWindow().setAttributes(params);
                    break;
                }
            }
        }
        worker.execute(() -> {
            SharedPreferences store = getSharedPreferences("home", MODE_PRIVATE);
            String saved = store.getString("pins",null);
            main.post(() -> {
                if (isDestroyed()) return;
                prefs = store;
                if (saved != null && !saved.isEmpty()) Collections.addAll(pins, saved.split("\n"));
                reload();
            });
        });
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
        drawer = new LinearLayout(this);
        drawer.setVisibility(View.INVISIBLE);
        root.addView(drawer,MATCH_PARENT,MATCH_PARENT);
        root.postOnAnimation(() -> {
            if (!isDestroyed() && search == null) makeDrawer();
        });
        setContentView(root);
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        filter.addDataScheme("package");
        registerReceiver(changes,filter);
    }

    private void makeDrawer() {
        drawer.setOrientation(LinearLayout.VERTICAL);
        drawer.setPadding(dp(12),dp(18),dp(12),0);
        drawer.setBackgroundColor(0xff101819);
        drawer.setVisibility(View.INVISIBLE);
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
        TextView sample = new TextView(this);
        sample.setTextSize(12);
        labelPaint = new TextPaint(sample.getPaint());
        labelPaint.setColor(sample.getCurrentTextColor());
        cellHeight = dp(11)+dp(46)+dp(13)+sample.getLineHeight()*2+dp(10);
        grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(80));
        grid.setPadding(0,dp(20),0,dp(16));
        grid.setClipToPadding(false);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p,v,i,id) -> launch(results.get(i)));
        grid.setOnItemLongClickListener((p,v,i,id) -> { options(results.get(i),v); return true; });
        drawer.addView(grid,MATCH_PARENT,MATCH_PARENT);
        empty = new TextView(this);
        empty.setGravity(Gravity.CENTER);
        drawer.addView(empty,MATCH_PARENT,MATCH_PARENT);
        grid.setEmptyView(empty);
        filter();
    }

    private TextPaint labelPaint;
    private int cellHeight;

    // Fixed geometry keeps bitmap deliveries out of layout.
    private class Icon extends View {
        Bitmap bitmap;
        final Rect bounds = new Rect();
        Icon() { super(Home.this); }
        protected void onSizeChanged(int w,int h,int oldW,int oldH) {
            int side = Math.min(dp(48),w-dp(8));
            int x=(w-side)/2, y=(h-side)/2;
            bounds.set(x,y,x+side,y+side);
        }
        protected void onDraw(Canvas canvas) {
            if (bitmap != null) canvas.drawBitmap(bitmap,null,bounds,iconPaint);
        }
    }

    private final Paint iconPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    private final class Cell extends Icon {
        protected void onMeasure(int width,int height) {
            setMeasuredDimension(MeasureSpec.getSize(width),cellHeight);
        }
        protected void onSizeChanged(int w,int h,int oldW,int oldH) {
            int x=(w-dp(46))/2;
            bounds.set(x,dp(11),x+dp(46),dp(11)+dp(46));
        }
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            App app = (App)getTag();
            int width = Math.max(1,getWidth()-2*dp(3));
            if (app.layout == null || app.layout.getWidth()!=width) {
                app.layout = StaticLayout.Builder.obtain(app.label,0,app.label.length(),labelPaint,width)
                        .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(2)
                        .setEllipsize(TextUtils.TruncateAt.END).build();
            }
            canvas.save();
            canvas.translate(dp(3),bounds.bottom+dp(6));
            app.layout.draw(canvas);
            canvas.restore();
        }
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        public int getCount(){ return results.size(); }
        public App getItem(int i){ return results.get(i); }
        public long getItemId(int i){ return i; }
        public View getView(int i, View recycled, ViewGroup parent) {
            Cell cell = recycled == null ? new Cell() : (Cell)recycled;
            App app = getItem(i);
            if (cell.getTag()!=app) {
                bind(cell,app);
                cell.setContentDescription(app.label);
                cell.invalidate();
            }
            return cell;
        }
    };

    private void filter() {
        if (search == null) return;
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        if (q.equals(query)) return;
        if (opening && !search.hasFocus()) { refreshPending = true; return; }
        query = q;
        results.clear();
        for (App app : apps.values())
            if (q.isEmpty() || app.match.contains(q)) results.add(app);
        empty.setText(!ready ? "Loading apps…" : q.isEmpty() ? "No apps installed" : "No matching apps");
        adapter.notifyDataSetChanged();
    }

    private void reload() {
        if (prefs == null) return;
        int version = ++generation;
        List<String> first = new ArrayList<>(pins);
        Map<String,App> reuse = new HashMap<>(apps);
        reuse.values().removeIf(a -> changed.contains(a.component.getPackageName()));
        boolean early = !ready && !first.isEmpty();
        String config = dp(48) + "|" + getResources().getConfiguration().uiMode + "|" + Locale.getDefault();
        boolean waitForChanges = !changed.isEmpty();
        worker.execute(() -> {
            if (version != generation) return;
            PackageManager pm = getPackageManager();
            Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            Map<String,ResolveInfo> available = new LinkedHashMap<>();
            for (ResolveInfo info : pm.queryIntentActivities(query,0)) {
                ActivityInfo activity = info.activityInfo;
                if (activity.exported && !getPackageName().equals(activity.packageName))
                    available.put(new ComponentName(activity.packageName,activity.name).flattenToString(),info);
            }
            if (early) {
                Map<String,App> favourites = new LinkedHashMap<>();
                for (String id : first) {
                    ResolveInfo info = available.get(id);
                    if (info != null) favourites.put(id,new App(info,pm,config));
                }
                reuse.putAll(favourites);
                publish(waitForChanges, () -> {
                    if (version != generation) return;
                    apps.clear();
                    apps.putAll(favourites);
                    drawDock();
                });
            }
            ArrayList<App> list = new ArrayList<>();
            for (String id : available.keySet()) {
                if (version != generation) return;
                App old = reuse.get(id);
                list.add(old != null ? old : new App(available.get(id),pm,config));
            }
            Collator order = Collator.getInstance();
            list.sort((a,b) -> order.compare(a.label,b.label));
            publish(waitForChanges, () -> {
                if (version != generation) return;
                apps.clear();
                for (App app : list) apps.put(app.id,app);
                ready = true;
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
                if (!early) drawDock();
                // FIFO order puts the first screen immediately after the dock.
                for (String id : pins) request(apps.get(id));
                for (App app : list) request(app);
                this.query = null;
                filter();
            });
        });
    }

    private void publish(boolean waitForChanges, Runnable update) {
        if (waitForChanges) loader.post(() -> main.post(update));
        else main.post(update);
    }

    private void pinPackage(String pkg) {
        for (App a : apps.values()) if (pkg.equals(a.component.getPackageName())) {
            pins.add(a.id);
            break;
        }
    }

    private void bind(Icon image, App app) {
        App old = (App)image.getTag();
        if (old == app) return;
        if (old != null) old.targets.remove(image);
        image.setTag(app);
        image.bitmap = icons.peek(app.key);
        binds++;
        if (image.bitmap == null) {
            misses++;
            app.targets.add(image);
            if (changed.isEmpty()) request(app);
        }
    }

    private void request(App app) {
        int version = generation;
        if (app.pending == version) return;
        Bitmap cached = icons.peek(app.key);
        if (cached != null) {
            deliver(app,cached);
            return;
        }
        app.pending = version;
        loader.post(() -> {
            if (version != generation) return;
            Bitmap bitmap = icons.load(app.key,app.component);
            if (version != generation) return;
            synchronized (completed) {
                if (completed.isEmpty()) main.postDelayed(this::flush,12);
                completed.add(() -> {
                    if (version != generation || apps.get(app.id)!=app) return;
                    app.pending = 0;
                    deliver(app,bitmap);
                });
            }
        });
    }

    private void flush() {
        synchronized (completed) {
            for (Runnable update : completed) update.run();
            completed.clear();
        }
    }

    private void deliver(App app,Bitmap bitmap) {
        if (app.targets.isEmpty()) return;
        for (Icon image : app.targets) {
            if (image.getTag()!=app) continue;
            image.bitmap = bitmap;
            image.invalidate();
        }
        app.targets.clear();
    }

    @Override public void dump(String prefix, java.io.FileDescriptor fd, java.io.PrintWriter out, String[] args) {
        super.dump(prefix,fd,out,args);
        int count = 0;
        for (App app : apps.values()) if (icons.peek(app.key)!=null) count++;
        out.println(prefix+"StillIcons apps="+apps.size()+" ready="+count+" disk="+icons.disk
                +" renders="+icons.renders+" binds="+binds+" misses="+misses+" pins="+pins.size());
    }

    private void save() {
        prefs.edit().putString("pins",TextUtils.join("\n",pins)).apply();
    }

    private void drawDock() {
        if (pins.removeIf(id -> !apps.containsKey(id))) save();
        for (int i=0; i<pins.size(); i++) {
            App app = apps.get(pins.get(i));
            if (i<dock.getChildCount() && dock.getChildAt(i).getTag()==app) continue;
            if (i<dock.getChildCount()) dock.removeViewAt(i);
            Icon icon = new Icon();
            icon.setContentDescription(app.label);
            icon.setOnClickListener(v -> launch(app));
            icon.setOnLongClickListener(v -> { options(app,v); return true; });
            dock.addView(icon,i,new LinearLayout.LayoutParams(0,MATCH_PARENT,1));
            bind(icon,app);
        }
        while (dock.getChildCount()>pins.size()) dock.removeViewAt(pins.size());
    }

    private void editPin(App app, int pos, Runnable change) {
        if (apps.get(app.id)!=app || pins.indexOf(app.id)!=pos) return;
        change.run();
        save();
        drawDock();
    }

    private void dismissMenu() {
        if (menu != null) menu.dismiss();
        menu = null;
    }

    private boolean canUninstall(String pkg) {
        try {
            UserManager users = getSystemService(UserManager.class);
            if (users.hasUserRestriction(UserManager.DISALLOW_UNINSTALL_APPS)
                    || users.hasUserRestriction(UserManager.DISALLOW_APPS_CONTROL)) return false;
            DevicePolicyManager policy = getSystemService(DevicePolicyManager.class);
            List<ComponentName> admins = policy == null ? null : policy.getActiveAdmins();
            if (admins != null)
                for (ComponentName admin : admins)
                    if (pkg.equals(admin.getPackageName())) return false;
        } catch (SecurityException ignored) {
            // Android enforces any other restrictions during confirmation.
        }
        return true;
    }

    private void options(App app, View anchor) {
        swipe = false;
        dismissMenu();
        Bitmap bitmap = ((Icon)anchor).bitmap;
        AppMenu panel = new AppMenu(this,app.label,bitmap != null ? bitmap : icons.peek(app.key));
        menu = panel;
        int pos = pins.indexOf(app.id);
        if (pos<0) {
            panel.action("Pin to home", () -> {
                if (pins.size()>=LIMIT) toast("Remove a pin first");
                else editPin(app,pos,() -> pins.add(app.id));
            });
        } else {
            panel.action("Remove from home", () -> editPin(app,pos,() -> pins.remove(pos)));
            if (pos>0) panel.action("Move left", () -> editPin(app,pos,() -> Collections.swap(pins,pos,pos-1)));
            if (pos<pins.size()-1) panel.action("Move right", () -> editPin(app,pos,() -> Collections.swap(pins,pos,pos+1)));
        }
        String pkg = app.component.getPackageName();
        Uri uri = Uri.fromParts("package",pkg,null);
        panel.action("App info", () -> start(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,uri)));
        panel.action("Share", () -> share.show(this,pkg));
        shortcuts.execute(() -> {
            boolean uninstall = !app.system && canUninstall(pkg);
            List<ShortcutInfo> list = panel.shortcuts(app.component);
            main.post(() -> {
                if (menu!=panel || !anchor.isShown() || apps.get(app.id)!=app || anchor.getTag()!=app) return;
                if (uninstall) panel.action("Uninstall", () -> start(new Intent(Intent.ACTION_DELETE,uri)));
                panel.show(anchor,list);
            });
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
        if (search == null) makeDrawer();
        bottom.setVisibility(View.INVISIBLE);
        drawer.setVisibility(View.VISIBLE);
        drawer.requestFocus();
        drawer.setTranslationY(dp(24));
        opening = true;
        drawer.animate().translationY(0).setDuration(115).withEndAction(this::finishOpening).start();
    }

    private void finishOpening() {
        opening = false;
        if (refreshPending) {
            refreshPending = false;
            filter();
        }
    }

    private void close() {
        dismissMenu();
        share.dismiss();
        if (dialog != null) dialog.dismiss();
        if (!drawer.isShown()) return;
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(),0);

        search.clearFocus();
        drawer.animate().cancel();
        drawer.setTranslationY(0);
        bottom.setVisibility(View.VISIBLE);
        drawer.setVisibility(View.INVISIBLE);
        finishOpening();
        if (search.length()!=0) search.setText("");
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked()==MotionEvent.ACTION_DOWN) {
            dismissMenu();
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
    @Override protected void onPause() {
        dismissMenu();
        share.dismiss();
        super.onPause();
    }

    @Override protected void onDestroy() {
        dismissMenu();
        share.dismiss();
        shortcuts.shutdownNow();
        if (dialog != null) dialog.dismiss();
        ++generation;
        unregisterReceiver(changes);
        worker.shutdownNow();

        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
