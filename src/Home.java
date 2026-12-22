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
    // Home screen cell number to app. Cells count across, then down.
    private final TreeMap<Integer,String> desk = new TreeMap<>();
    private final Map<String,App> apps = new LinkedHashMap<>();
    private final ArrayList<App> results = new ArrayList<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private LinearLayout front, drawer, zones;
    private Dock dock;
    private Page page;
    private Recents recent;
    private boolean recentAllowed;
    private EditText search;
    private GridView grid;
    private TextView empty;
    private AlertDialog dialog;
    private AppMenu menu;
    private final Share share = new Share();
    private boolean opening, refreshPending;
    private String query;
    private final ExecutorService policyChecks = Executors.newSingleThreadExecutor();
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
    // Milliseconds from start until the list and its first icons were on hand.
    private long born, listed, drawn;
    private final List<Runnable> completed = new ArrayList<>();
    private boolean ready;
    // True once Android has confirmed the installed apps. Until then the list can be out of date.
    private boolean verified;
    private Saved saved;
    private List<App> restored = Collections.emptyList();
    private final Set<String> changed = new HashSet<>();
    private enum Touch { CHILD, OPEN, RAISE, PULL, DRAG, HELD, CARRY, CONSUME }
    private Touch touch = Touch.CHILD;
    private float startX, startY;
    private int slop;
    private boolean settling, closing;
    private VelocityTracker velocity;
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

    static final class App {
        final ComponentName component;
        final String id, label, match, key, sourceDir;
        final boolean system;
        final Set<Icon> targets = Collections.newSetFromMap(new WeakHashMap<>());
        int pending;
        StaticLayout layout;
        App(ResolveInfo info, PackageManager pm, String key) {
            this(new ComponentName(info.activityInfo.packageName, info.activityInfo.name).flattenToString(),
                    info.loadLabel(pm).toString().trim(), info.activityInfo.applicationInfo.sourceDir, key,
                    (info.activityInfo.applicationInfo.flags
                            & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0);
        }
        App(String id, String label, String sourceDir, String key, boolean system) {
            component = ComponentName.unflattenFromString(id);
            this.id = id;
            this.label = label;
            this.sourceDir = sourceDir;
            this.key = key;
            this.system = system;
            match = (label + "\n" + component.getPackageName()).toLowerCase(Locale.ROOT);
        }
        // Changes with the app file, icon, language or display. An equal key means an equal name and icon.
        static String key(ResolveInfo info, String config) {
            String pkg = info.activityInfo.packageName, dir = info.activityInfo.applicationInfo.sourceDir;
            String identity = new ComponentName(pkg,info.activityInfo.name).flattenToString() + "|" + dir + "|"
                    + new java.io.File(dir).lastModified() + "|" + info.getIconResource() + "|" + config;
            return pkg + "_i_" + UUID.nameUUIDFromBytes(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        born = SystemClock.uptimeMillis();
        slop = ViewConfiguration.get(this).getScaledTouchSlop();
        Share.clean(this);
        icons = new Icons(getApplicationContext(),dp(48));
        saved = new Saved(getFilesDir());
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
            String pinned = store.getString("pins",null);
            String placed = store.getString("desk","");
            List<App> list = saved.read();
            main.post(() -> {
                if (isDestroyed()) return;
                prefs = store;
                restored = list;
                if (pinned != null && !pinned.isEmpty()) Collections.addAll(pins, pinned.split("\n"));
                for (String line : placed.split("\n")) {
                    int gap = line.indexOf(' ');
                    if (gap > 0) desk.put(Integer.parseInt(line.substring(0,gap)),line.substring(gap+1));
                }
                reload();
            });
        });
        TextView sample = new TextView(this);
        sample.setTextSize(13);
        labelPaint = new TextPaint(sample.getPaint());
        labelPaint.setColor(0xffe4efed);
        deskPaint = new TextPaint(labelPaint);
        deskPaint.setColor(Color.WHITE);
        deskPaint.setShadowLayer(dp(3),0,1,0xcc000000);
        cellHeight = dp(11)+dp(46)+dp(8)+sample.getLineHeight()*2+dp(9);
        root = new FrameLayout(this);
        root.setOnLongClickListener(v -> { settings(); return true; });
        root.setContentDescription("Home settings");
        front = new LinearLayout(this);
        front.setOrientation(LinearLayout.VERTICAL);
        page = new Page();
        front.addView(page,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        LinearLayout bottom = new LinearLayout(this);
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
        FrameLayout tools = new FrameLayout(this);
        tools.addView(arrow,new FrameLayout.LayoutParams(dp(80),dp(48),Gravity.CENTER));
        ImageView button = new ImageView(this);
        button.setImageResource(R.drawable.recents);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setBackground(AppMenu.feedback(dp(24)));
        button.setContentDescription("Recent apps");
        button.setOnClickListener(v -> recents());
        tools.addView(button,new FrameLayout.LayoutParams(dp(48),dp(48),Gravity.END));
        bottom.addView(tools,MATCH_PARENT,dp(48));
        dock = new Dock();
        bottom.addView(dock,MATCH_PARENT,dp(68));
        front.addView(bottom,MATCH_PARENT,WRAP_CONTENT);
        root.addView(front,MATCH_PARENT,MATCH_PARENT);
        drawer = new LinearLayout(this);
        drawer.setVisibility(View.INVISIBLE);
        root.addView(drawer,MATCH_PARENT,MATCH_PARENT);
        zones = new LinearLayout(this);
        zones.setVisibility(View.GONE);
        zones.setPadding(dp(8),dp(8),dp(8),0);
        for (int i=0; i<2; i++) {
            TextView zone = new TextView(this);
            zone.setGravity(Gravity.CENTER);
            zone.setTextSize(15);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0,dp(56),1);
            size.setMargins(dp(4),0,dp(4),0);
            zones.addView(zone,size);
        }
        root.addView(zones,MATCH_PARENT,WRAP_CONTENT);
        recent = new Recents(this);
        root.addView(recent,MATCH_PARENT,MATCH_PARENT);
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
        drawer.setClickable(true);
        drawer.setOrientation(LinearLayout.VERTICAL);
        drawer.setPadding(dp(12),dp(9),dp(12),0);
        GradientDrawable sheet = new GradientDrawable();
        sheet.setColor(0xff101819);
        float r = dp(22);
        sheet.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});
        drawer.setBackground(sheet);
        View handle = new View(this);
        GradientDrawable grip = new GradientDrawable();
        grip.setCornerRadius(dp(2));
        grip.setColor(0xff718584);
        handle.setBackground(grip);
        LinearLayout.LayoutParams gripSize = new LinearLayout.LayoutParams(dp(36),dp(4));
        gripSize.gravity = Gravity.CENTER_HORIZONTAL;
        gripSize.bottomMargin = dp(13);
        drawer.addView(handle,gripSize);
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
        menu.setBackground(AppMenu.feedback(dp(26)));
        menu.setGravity(Gravity.CENTER);
        menu.setContentDescription("Home settings");
        menu.setOnClickListener(v -> settings());
        bar.addView(menu,dp(52),MATCH_PARENT);
        drawer.addView(bar,MATCH_PARENT,dp(54));
        grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(80));
        grid.setPadding(0,dp(8),0,dp(16));
        grid.setClipToPadding(false);
        grid.setSelector(AppMenu.feedback(dp(16)));
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p,v,i,id) -> launch(results.get(i)));
        grid.setOnItemLongClickListener((p,v,i,id) -> { hold(results.get(i),v); return true; });
        LinearLayout.LayoutParams gridSize = new LinearLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT);
        gridSize.topMargin = dp(6);
        drawer.addView(grid,gridSize);
        empty = new TextView(this);
        empty.setGravity(Gravity.CENTER);
        drawer.addView(empty,MATCH_PARENT,MATCH_PARENT);
        grid.setEmptyView(empty);
        filter();
    }

    private TextPaint labelPaint, deskPaint;
    private int cellHeight;

    // Fixed geometry keeps bitmap deliveries out of layout.
    private class Icon extends View {
        Bitmap bitmap;
        boolean placed;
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

    private class Cell extends Icon {
        protected void onMeasure(int width,int height) {
            setMeasuredDimension(MeasureSpec.getSize(width),cellHeight);
        }
        protected void onSizeChanged(int w,int h,int oldW,int oldH) {
            int x=(w-dp(46))/2;
            bounds.set(x,dp(11),x+dp(46),dp(11)+dp(46));
        }
        // Shape the text before the first swipe instead of during it.
        protected void onLayout(boolean resized,int l,int t,int r,int b) {
            label((App)getTag(),Math.max(1,getWidth()-2*dp(3)));
        }
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            App app = (App)getTag();
            int width = Math.max(1,getWidth()-2*dp(3));
            StaticLayout text = label(app,width);
            canvas.save();
            canvas.translate(dp(3),bounds.bottom+dp(6));
            text.draw(canvas);
            canvas.restore();
        }
        StaticLayout label(App app,int width) {
            if (app.layout == null || app.layout.getWidth()!=width) app.layout = lines(app,width,labelPaint);
            return app.layout;
        }
        // Lines break between words only. A long word gets smaller text, then an ellipsis.
        final StaticLayout lines(App app,int width,TextPaint paint) {
            float widest = 0;
            for (String word : app.label.split("\\s+")) widest = Math.max(widest,paint.measureText(word));
            boolean fits = widest <= width;
            if (!fits) {
                float scale = Math.max(.8f,(width-1)/widest);
                paint = new TextPaint(paint);
                paint.setTextSize(paint.getTextSize()*scale);
                fits = widest*scale <= width;
            }
            return StaticLayout.Builder.obtain(app.label,0,app.label.length(),paint,width)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(fits ? 2 : 1)
                    .setEllipsize(TextUtils.TruncateAt.END).build();
        }
    }

    // A home screen app. Its label needs a shadow to stay readable on the wallpaper.
    private final class Tile extends Cell {
        private StaticLayout text;
        StaticLayout label(App app,int width) {
            if (text == null || text.getWidth()!=width) text = lines(app,width,deskPaint);
            return text;
        }
    }

    // Children keep a fixed size. Only their translation changes, so moves never need a layout.
    private abstract class Board extends ViewGroup {
        Board() { super(Home.this); }
        abstract int childWidth(int width);
        abstract int childHeight(int height);
        // Fills the center of the icon. Returns false for an app without a place.
        abstract boolean spot(String id,float[] point);
        abstract Collection<String> ids();
        abstract boolean hides(String id);
        abstract Icon create();

        Icon find(String id) {
            for (int i=0; i<getChildCount(); i++) {
                Icon icon = (Icon)getChildAt(i);
                if (((App)icon.getTag()).id.equals(id)) return icon;
            }
            return null;
        }
        void sync() {
            for (int i=getChildCount()-1; i>=0; i--) {
                App app = (App)getChildAt(i).getTag();
                if (!ids().contains(app.id) || apps.get(app.id)!=app) removeViewAt(i);
            }
            for (String id : ids()) if (find(id) == null && apps.containsKey(id)) {
                App app = apps.get(id);
                Icon icon = create();
                icon.setContentDescription(app.label);
                icon.setOnClickListener(v -> launch(app));
                icon.setOnLongClickListener(v -> { hold(app,v); return true; });
                addView(icon);
                bind(icon,app);
            }
            arrange(true);
        }
        void arrange(boolean animate) {
            if (getWidth() == 0) return;
            float[] point = new float[2];
            for (int i=0; i<getChildCount(); i++) {
                Icon icon = (Icon)getChildAt(i);
                String id = ((App)icon.getTag()).id;
                boolean hidden = id.equals(landing) || hides(id);
                icon.setAlpha(hidden ? 0 : 1);
                if (icon.getWidth() == 0 || !spot(id,point)) continue;
                float x = point[0]-icon.bounds.exactCenterX(), y = point[1]-icon.bounds.exactCenterY();
                icon.animate().cancel();
                if (animate && icon.placed && !hidden)
                    icon.animate().translationX(x).translationY(y).setDuration(150).start();
                else {
                    icon.setTranslationX(x);
                    icon.setTranslationY(y);
                }
                icon.placed = true;
            }
        }
        protected void onMeasure(int width,int height) {
            int w = MeasureSpec.getSize(width), h = MeasureSpec.getSize(height);
            setMeasuredDimension(w,h);
            for (int i=0; i<getChildCount(); i++)
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(childWidth(w),MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(childHeight(h),MeasureSpec.EXACTLY));
        }
        protected void onLayout(boolean resized,int l,int t,int r,int b) {
            for (int i=0; i<getChildCount(); i++) {
                View child = getChildAt(i);
                child.layout(0,0,child.getMeasuredWidth(),child.getMeasuredHeight());
            }
            arrange(!resized);
        }
    }

    private final class Dock extends Board {
        // The slot kept open under a dragged app, or -1.
        int gap = -1;
        int childWidth(int width) { return width/LIMIT; }
        int childHeight(int height) { return height; }
        Collection<String> ids() { return pins; }
        Icon create() { return new Icon(); }
        boolean hides(String id) {
            return carrying() && id.equals(held.id) && (origin == dock || gap >= 0);
        }
        List<String> others() {
            List<String> list = new ArrayList<>(pins);
            if (held != null) list.remove(held.id);
            return list;
        }
        boolean spot(String id,float[] point) {
            List<String> shown = new ArrayList<>(pins);
            shown.removeIf(this::hides);
            int slot = shown.indexOf(id), count = shown.size();
            if (gap >= 0) {
                count++;
                if (slot >= gap) slot++;
            }
            if (slot < 0) return false;
            point[0] = (slot+.5f)*getWidth()/count;
            point[1] = getHeight()/2f;
            return true;
        }
        int slotAt(float x) {
            int count = others().size();
            if (count >= LIMIT) return -1;
            return Math.max(0,Math.min(count,(int)(x*(count+1)/getWidth())));
        }
    }

    private final class Page extends Board {
        private static final int COLUMNS = 4;
        private final Paint highlight = new Paint(Paint.ANTI_ALIAS_FLAG);
        // The keyboard can shrink this view, so keep the full height.
        private int tall;
        int mark = -1;
        Page() {
            setWillNotDraw(false);
            highlight.setColor(0x40ffffff);
        }
        int rows() { return Math.max(1,tall/cellHeight); }
        int size() { return rows()*COLUMNS; }
        int childWidth(int width) { return width/COLUMNS; }
        int childHeight(int height) { return cellHeight; }
        Collection<String> ids() { return desk.values(); }
        Icon create() { return new Tile(); }
        boolean hides(String id) { return carrying() && origin == page && id.equals(held.id); }
        boolean spot(String id,float[] point) {
            int cell = cellOf(id);
            if (cell < 0) return false;
            point[0] = (cell%COLUMNS+.5f)*getWidth()/COLUMNS;
            point[1] = (cell/COLUMNS+.5f)*tall/rows()-cellHeight/2f+dp(11)+dp(46)/2f;
            return true;
        }
        int cellAt(float x,float y) {
            int column = Math.max(0,Math.min(COLUMNS-1,(int)(x*COLUMNS/getWidth())));
            int row = Math.max(0,Math.min(rows()-1,(int)(y*rows()/tall)));
            return row*COLUMNS+column;
        }
        // Finds the free cell closest to the wanted one, or -1 on a full page.
        int free(int wanted) {
            int best = -1, distance = Integer.MAX_VALUE;
            for (int cell=0; cell<size(); cell++) {
                if (desk.containsKey(cell)) continue;
                int across = cell%COLUMNS-wanted%COLUMNS, down = cell/COLUMNS-wanted/COLUMNS;
                int far = across*across+down*down;
                if (far < distance) { best = cell; distance = far; }
            }
            return best;
        }
        void arrange(boolean animate) {
            // A larger font or display size can leave fewer rows than before.
            if (tall > 0) for (int cell : new ArrayList<>(desk.tailMap(size()).keySet())) {
                int spare = free(size()-1);
                if (spare >= 0) desk.put(spare,desk.remove(cell));
            }
            super.arrange(animate);
        }
        protected void onMeasure(int width,int height) {
            tall = Math.max(tall,MeasureSpec.getSize(height));
            super.onMeasure(width,height);
        }
        protected void onDraw(Canvas canvas) {
            if (mark < 0) return;
            float w = getWidth()/(float)COLUMNS, h = tall/(float)rows();
            float x = mark%COLUMNS*w, y = mark/COLUMNS*h;
            canvas.drawRoundRect(x+dp(4),y+dp(4),x+w-dp(4),y+h-dp(4),dp(18),dp(18),highlight);
        }
    }

    private int cellOf(String id) {
        for (Map.Entry<Integer,String> entry : desk.entrySet())
            if (entry.getValue().equals(id)) return entry.getKey();
        return -1;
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
        if (opening && !search.hasFocus() && !results.isEmpty()) { refreshPending = true; return; }
        query = q;
        results.clear();
        for (App app : apps.values())
            if (q.isEmpty() || app.match.contains(q)) results.add(app);
        empty.setText(!ready ? "" : q.isEmpty() ? "No apps installed" : "No matching apps");
        adapter.notifyDataSetChanged();
    }

    private Map<String,ResolveInfo> availableApps() {
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Map<String,ResolveInfo> available = new LinkedHashMap<>();
        for (ResolveInfo info : getPackageManager().queryIntentActivities(intent,0)) {
            ActivityInfo activity = info.activityInfo;
            if (activity.exported && !getPackageName().equals(activity.packageName))
                available.put(new ComponentName(activity.packageName,activity.name).flattenToString(),info);
        }
        return available;
    }

    // Android may skip a package notification while Home is in the background.
    // Leave the grid and pending icon loads alone when the installed apps match.
    private void checkApps() {
        if (prefs == null) return;
        int version = generation;
        worker.execute(() -> {
            if (version != generation) return;
            Map<String,ResolveInfo> available = availableApps();
            main.post(() -> {
                if (version != generation) return;
                boolean different = apps.size() != available.size();
                for (App app : apps.values()) {
                    ResolveInfo info = available.get(app.id);
                    if (info == null || !app.sourceDir.equals(info.activityInfo.applicationInfo.sourceDir)) {
                        different = true;
                        String pkg = app.component.getPackageName();
                        if (changed.add(pkg)) loader.post(() -> icons.invalidate(pkg));
                    }
                }
                if (different) {
                    dismissMenu();
                    reload(available);
                }
            });
        });
    }

    private void reload() { reload(null); }

    private void reload(Map<String,ResolveInfo> scanned) {
        if (prefs == null) return;
        int version = ++generation;
        if (!ready && !restored.isEmpty()) {
            show(restored);
            request(restored);
        }
        restored = Collections.emptyList();
        List<App> shown = ready ? new ArrayList<>(apps.values()) : null;
        List<String> first = new ArrayList<>(pins);
        first.addAll(desk.values());
        Map<String,App> reuse = new HashMap<>(apps);
        reuse.values().removeIf(a -> changed.contains(a.component.getPackageName()));
        boolean early = !ready && !first.isEmpty();
        String config = dp(48) + "|" + getResources().getConfiguration().uiMode + "|" + Locale.getDefault();
        boolean waitForChanges = !changed.isEmpty();
        worker.execute(() -> {
            if (version != generation) return;
            PackageManager pm = getPackageManager();
            Map<String,ResolveInfo> available = scanned == null ? availableApps() : scanned;
            if (early) {
                Map<String,App> favourites = new LinkedHashMap<>();
                for (String id : first) {
                    ResolveInfo info = available.get(id);
                    if (info != null) favourites.put(id,new App(info,pm,App.key(info,config)));
                }
                reuse.putAll(favourites);
                publish(waitForChanges, () -> {
                    if (version != generation) return;
                    apps.clear();
                    apps.putAll(favourites);
                    drawHome();
                });
            }
            ArrayList<App> list = new ArrayList<>();
            for (String id : available.keySet()) {
                if (version != generation) return;
                App old = reuse.get(id);
                ResolveInfo info = available.get(id);
                String key = App.key(info,config);
                list.add(old != null && old.key.equals(key) ? old : new App(info,pm,key));
            }
            Collator order = Collator.getInstance();
            list.sort((a,b) -> order.compare(a.label,b.label));
            boolean same = list.equals(shown);
            if (!same) saved.write(list);
            publish(waitForChanges, () -> {
                if (version != generation) return;
                verified = true;
                changed.clear();
                if (!same) {
                    apps.clear();
                    for (App app : list) apps.put(app.id,app);
                }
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
                if (same) drawHome();
                else show(list);
                request(list);
            });
        });
    }

    private void show(List<App> list) {
        apps.clear();
        for (App app : list) apps.put(app.id,app);
        ready = true;
        if (listed == 0) listed = SystemClock.uptimeMillis()-born;
        drawHome();
        query = null;
        filter();
    }

    // FIFO order puts the first screen immediately after the home screen.
    private void request(List<App> list) {
        List<String> home = new ArrayList<>(pins);
        home.addAll(desk.values());
        for (String id : home) if (apps.containsKey(id)) request(apps.get(id));
        for (App app : list) request(app);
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
        if (drawn == 0 && ready && results.size() > 0) {
            int first = Math.min(28,results.size());
            for (int i=0; i<first; i++) if (icons.peek(results.get(i).key) == null) return;
            drawn = SystemClock.uptimeMillis()-born;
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
                +" renders="+icons.renders+" binds="+binds+" misses="+misses+" pins="+pins.size()+" desk="+desk.size()+" listed="+listed+"ms drawn="+drawn+"ms");
    }

    private void save() {
        List<String> placed = new ArrayList<>();
        desk.forEach((cell,id) -> placed.add(cell+" "+id));
        prefs.edit().putString("pins",TextUtils.join("\n",pins))
                .putString("desk",TextUtils.join("\n",placed)).apply();
    }

    private void drawHome() {
        if (verified) {
            boolean gone = pins.removeIf(id -> !apps.containsKey(id));
            gone |= desk.values().removeIf(id -> !apps.containsKey(id));
            if (gone) save();
        }
        dock.sync();
        page.sync();
    }

    private void edit(App app, Runnable change) {
        if (apps.get(app.id)!=app) return;
        change.run();
        save();
        drawHome();
    }

    private void movePin(App app, int step) {
        int from = pins.indexOf(app.id), to = from+step;
        if (from >= 0 && to >= 0 && to < pins.size()) edit(app,() -> Collections.swap(pins,from,to));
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
        touch = Touch.CHILD;
        dismissMenu();
        Bitmap bitmap = ((Icon)anchor).bitmap;
        AppMenu panel = new AppMenu(this,app.label,bitmap != null ? bitmap : icons.peek(app.key));
        menu = panel;
        int pos = pins.indexOf(app.id);
        boolean onDock = anchor.getParent() == dock, onPage = anchor.getParent() == page;
        if (!onDock) {
            if (cellOf(app.id) < 0) panel.action(R.drawable.add, "Add to home screen", () -> {
                int cell = page.free(page.size()-Page.COLUMNS);
                if (cell < 0) toast("The home screen is full");
                else edit(app,() -> desk.put(cell,app.id));
            });
            else panel.action(R.drawable.remove, "Remove from home screen",
                    () -> edit(app,() -> desk.values().remove(app.id)));
        }
        if (pos<0) {
            panel.action(R.drawable.pin, "Add to bottom bar", () -> {
                if (pins.size()>=LIMIT) toast("The bottom bar is full");
                else edit(app,() -> pins.add(app.id));
            });
        } else if (!onPage) {
            panel.action(R.drawable.remove, "Remove from bottom bar", () -> edit(app,() -> pins.remove(app.id)));
            if (pos>0) panel.action(R.drawable.left, "Move left", () -> movePin(app,-1));
            if (pos<pins.size()-1) panel.action(R.drawable.right, "Move right", () -> movePin(app,1));
        }
        String pkg = app.component.getPackageName();
        Uri uri = Uri.fromParts("package",pkg,null);
        panel.action(R.drawable.info, "App info", () -> start(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,uri)));
        panel.action(R.drawable.share, "Share", () -> share.show(this,pkg));
        policyChecks.execute(() -> {
            boolean uninstall = !app.system && canUninstall(pkg);
            main.post(() -> {
                if (held==app) {
                    removable = uninstall;
                    if (carrying()) labelZones();
                }
                if (menu!=panel || !anchor.isShown() || apps.get(app.id)!=app || anchor.getTag()!=app) return;
                if (uninstall) panel.action(R.drawable.uninstall, "Uninstall", () -> start(new Intent(Intent.ACTION_DELETE,uri)));
                panel.show(anchor);
            });
        });
    }

    // Holding an app opens its menu. Moving the finger after that picks the app up.
    private void hold(App app, View view) {
        endCarry();
        options(app,view);
        held = app;
        origin = view.getParent();
        removable = false;
        touch = Touch.HELD;
    }

    private App held;
    private ViewParent origin;
    private boolean removable;
    private Icon ghost;
    // The app whose icon is still moving to its new place.
    private String landing;
    private enum Drop { NONE, DOCK, PAGE, REMOVE, UNINSTALL }
    private Drop drop = Drop.NONE;
    private int dropAt;

    private boolean carrying() { return touch == Touch.CARRY; }

    private void labelZones() {
        TextView remove = (TextView)zones.getChildAt(0), uninstall = (TextView)zones.getChildAt(1);
        remove.setText(origin == dock || origin == page ? "Remove" : "Cancel");
        uninstall.setText("Uninstall");
        uninstall.setVisibility(removable ? View.VISIBLE : View.GONE);
        paintZone(remove,drop == Drop.REMOVE,0xff2f6f5e);
        paintZone(uninstall,drop == Drop.UNINSTALL,0xff9c3b34);
    }

    private void paintZone(TextView zone, boolean active, int color) {
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(dp(28));
        pill.setColor(active ? color : 0xe6202c2c);
        zone.setBackground(pill);
        zone.setTextColor(Color.WHITE);
    }

    private void pickUp(MotionEvent e) {
        cancelChild(e);
        dismissMenu();
        close();
        touch = Touch.CARRY;
        drop = Drop.NONE;
        ghost = new Icon();
        ghost.bitmap = icons.peek(held.key);
        ghost.setScaleX(1.2f);
        ghost.setScaleY(1.2f);
        root.addView(ghost,dp(64),dp(64));
        labelZones();
        zones.setVisibility(View.VISIBLE);
        dock.arrange(true);
        page.arrange(true);
        carry(e);
    }

    private float[] inside(View view, float x, float y) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return new float[]{x-at[0],y-at[1]};
    }

    private void carry(MotionEvent e) {
        float[] finger = inside(root,e.getX(),e.getY());
        ghost.setTranslationX(finger[0]-dp(32));
        ghost.setTranslationY(finger[1]-dp(32));
        Drop next;
        int at = 0;
        if (zones.getHeight() > 0 && finger[1] < zones.getHeight()) {
            next = removable && finger[0] > root.getWidth()/2f ? Drop.UNINSTALL : Drop.REMOVE;
        } else if (inside(dock,e.getX(),e.getY())[1] >= -dp(16)) {
            next = Drop.DOCK;
            at = dock.slotAt(inside(dock,e.getX(),e.getY())[0]);
        } else {
            next = Drop.PAGE;
            float[] point = inside(page,e.getX(),e.getY());
            at = page.cellAt(point[0],point[1]);
        }
        if (next == drop && at == dropAt) return;
        if (drop != Drop.NONE) root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        drop = next;
        dropAt = at;
        dock.gap = next == Drop.DOCK ? at : -1;
        dock.arrange(true);
        page.mark = next == Drop.PAGE ? at : -1;
        page.invalidate();
        labelZones();
    }

    // Returns the board that shows the app after the drop, or null when it left the home screen.
    private Board place() {
        String id = held.id;
        Board back = origin == dock ? dock : origin == page ? page : null;
        if (drop == Drop.DOCK) {
            if (dropAt < 0) { toast("The bottom bar is full"); return back; }
            if (origin == page) desk.values().remove(id);
            pins.remove(id);
            pins.add(Math.min(dropAt,pins.size()),id);
            return dock;
        }
        if (drop == Drop.PAGE) {
            int from = cellOf(id), to = dropAt, slot = origin == dock ? pins.indexOf(id) : -1;
            if (from == to && slot < 0) return page;
            String other = from == to ? null : desk.get(to);
            if (from >= 0) desk.remove(from);
            if (other != null) {
                if (from >= 0) desk.put(from,other);
                else if (slot >= 0 && !pins.contains(other)) pins.add(slot,other);
                else to = page.free(to);
            }
            if (to < 0) { toast("The home screen is full"); return back; }
            desk.put(to,id);
            if (slot >= 0) pins.remove(id);
            return page;
        }
        if (drop == Drop.REMOVE) {
            if (origin == dock) pins.remove(id);
            else if (origin == page) desk.values().remove(id);
            return null;
        }
        if (drop == Drop.UNINSTALL)
            start(new Intent(Intent.ACTION_DELETE,Uri.fromParts("package",held.component.getPackageName(),null)));
        return back;
    }

    private void putDown() {
        if (apps.get(held.id)!=held) { endCarry(); return; }
        Board target = place();
        save();
        landing = target == null ? null : held.id;
        dock.gap = page.mark = -1;
        page.invalidate();
        zones.setVisibility(View.GONE);
        touch = Touch.CONSUME;
        held = null;
        drawHome();
        ViewPropertyAnimator motion = ghost.animate().setDuration(150).withEndAction(this::endCarry);
        float[] point = new float[2];
        if (target != null && target.spot(landing,point)) {
            int[] at = new int[2], base = new int[2];
            target.getLocationInWindow(at);
            root.getLocationInWindow(base);
            motion.translationX(at[0]-base[0]+point[0]-dp(32)).translationY(at[1]-base[1]+point[1]-dp(32))
                    .scaleX(1).scaleY(1);
        } else motion.alpha(0).scaleX(.6f).scaleY(.6f);
        motion.start();
    }

    // Clears any drag. Without putDown() first, every app stays where it was.
    private void endCarry() {
        if (touch == Touch.CARRY) touch = Touch.CONSUME;
        held = null;
        if (ghost == null) return;
        ghost.animate().cancel();
        root.removeView(ghost);
        ghost = null;
        landing = null;
        dock.gap = page.mark = -1;
        page.invalidate();
        zones.setVisibility(View.GONE);
        dock.arrange(true);
        page.arrange(true);
    }

    // The visible home screen, and the time of a square button press made in another app.
    private static Home shown;
    private static long squareAt;

    // Returns false when the phone must first go to the home screen, which then opens the list.
    static boolean pressSquare() {
        if (shown == null) {
            squareAt = SystemClock.uptimeMillis();
            return false;
        }
        Home home = shown;
        boolean open = home.recent.isShown();
        home.stopMotion();
        home.close();
        if (!open) home.recents();
        return true;
    }

    private boolean warned;
    // Android gives the service a moment to connect after a restart, so check late.
    private final Runnable checkSquare = () -> {
        if (shown != this || warned || !SquareButton.lost(this) || (dialog != null && dialog.isShowing())) return;
        warned = true;
        dialog = new AlertDialog.Builder(this).setTitle("The square button stopped")
                .setMessage("Android turned it off. Open settings and find Still Home. Turn it off if it is on, then turn it on.")
                .setPositiveButton("Open settings",(d,i) -> start(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                .setNegativeButton("Not now",null).show();
    };

    private void recents() {
        recentAllowed = Recents.allowed(this);
        if (recentAllowed) {
            worker.execute(() -> {
                List<String> packages = Recents.packages(this);
                main.post(() -> showRecents(packages));
            });
            return;
        }
        dialog = new AlertDialog.Builder(this).setTitle("Turn on recent apps")
                .setMessage("Android needs your permission once. Open settings, find Still Home and allow usage access. "
                        + "Then you can see your open apps here and swipe them up to close them.")
                .setPositiveButton("Open settings",(d,i) -> start(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)))
                .setNegativeButton("Not now",null).show();
    }

    private void showRecents(List<String> packages) {
        if (shown != this || drawer.isShown() || carrying()) return;
        List<App> open = new ArrayList<>();
        for (String pkg : packages)
            for (App app : apps.values()) if (pkg.equals(app.component.getPackageName())) {
                open.add(app);
                break;
            }
        front.setVisibility(View.INVISIBLE);
        recent.show(open);
    }

    void recentsHidden() { front.setVisibility(View.VISIBLE); }

    View icon(App app) {
        Icon icon = new Icon();
        bind(icon,app);
        return icon;
    }

    private void choose(String title,String[] names,java.util.function.IntConsumer selected) {
        dialog = new AlertDialog.Builder(this).setTitle(title)
                .setItems(names,(d,i) -> selected.accept(i)).show();
    }

    private void settings() {
        touch = Touch.CHILD;
        boolean right = prefs != null && prefs.getBoolean("squareRight",false);
        String square = !SquareButton.on() ? "Make the square button work"
                : right ? "Square button is on the left" : "Square button is on the right";
        choose("Still Home",new String[]{"Wallpaper","Choose home app (switch to XOS)",square}, i -> {
            if (i == 2 && SquareButton.on()) {
                prefs.edit().putBoolean("squareRight",!right).apply();
                SquareButton.refresh();
            } else start(new Intent(i==0 ? Intent.ACTION_SET_WALLPAPER : i==1 ? Settings.ACTION_HOME_SETTINGS
                    : Settings.ACTION_ACCESSIBILITY_SETTINGS));
        });
    }

    private void toast(String msg) { Toast.makeText(this,msg,Toast.LENGTH_SHORT).show(); }

    private void start(Intent intent) {
        try { startActivity(intent); }
        catch (ActivityNotFoundException | SecurityException e) { toast("Unavailable on this device"); }
    }

    void launch(App app) {
        close();
        start(Intent.makeMainActivity(app.component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
    }

    private void open() {
        if (drawer.isShown()) return;
        raise();
        settle(false);
    }

    // Shows the app list just below the screen, ready to follow the finger.
    private void raise() {
        checkApps();
        if (search == null) makeDrawer();
        opening = true;
        drawer.setTranslationY(root.getHeight());
        drawer.setVisibility(View.VISIBLE);
        drawer.requestFocus();
    }

    private float lastY, restY;
    private boolean fromBar;

    // A short finger movement brings the list all the way up.
    private int reach() { return Math.min(root.getHeight(),dp(420)); }

    // Stopping halfway through a swipe from the bottom bar opens the recent apps.
    private final Runnable rest = () -> {
        float up = startY-lastY;
        if (touch != Touch.RAISE || up < dp(40) || up > reach()*.7f) return;
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        close();
        resetTouch();
        touch = Touch.CONSUME;
        recents();
    };

    private void follow(float y) {
        lastY = y;
        float part = Math.max(0,Math.min(1,(startY-y)/reach()));
        drawer.setTranslationY(root.getHeight()*(1-part));
        if (fromBar && recentAllowed && Math.abs(y-restY) > dp(6)) {
            restY = y;
            main.removeCallbacks(rest);
            main.postDelayed(rest,250);
        }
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
        recent.hide();
        if (!drawer.isShown()) return;
        hideKeyboard();
        closing = settling = false;
        drawer.animate().cancel();
        drawer.setTranslationY(0);
        front.setVisibility(View.VISIBLE);
        drawer.setVisibility(View.INVISIBLE);
        finishOpening();
        if (search.length()!=0) search.setText("");
        grid.setSelection(0);
    }

    private void hideKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(),0);
        drawer.requestFocus();
    }

    private void settle(boolean dismiss) {
        closing = dismiss;
        settling = true;
        if (dismiss) hideKeyboard();
        // The keyboard can release space while the drawer is moving.
        drawer.animate().translationY(dismiss ? getResources().getDisplayMetrics().heightPixels : 0)
                .setDuration(dismiss ? 180 : 155)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(() -> {
                    settling = false;
                    if (dismiss) close();
                    else {
                        front.setVisibility(View.INVISIBLE);
                        finishOpening();
                    }
                }).start();
    }

    private void stopMotion() {
        drawer.animate().cancel();
        endCarry();
        if (closing || touch == Touch.RAISE) close();
        else if (settling || touch == Touch.DRAG) {
            settling = false;
            drawer.setTranslationY(0);
            front.setVisibility(View.INVISIBLE);
            finishOpening();
        }
        resetTouch();
    }

    private void resetTouch() {
        touch = Touch.CHILD;
        main.removeCallbacks(rest);
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
    }

    private void cancelChild(MotionEvent event) {
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        // The recent apps screen handles its own swipes once the opening gesture ends.
        if (recent.isShown() && touch != Touch.CONSUME) return super.dispatchTouchEvent(e);
        if (action == MotionEvent.ACTION_DOWN) {
            dismissMenu();
            boolean interrupted = closing;
            stopMotion();
            startX = e.getX();
            startY = e.getY();
            if (!drawer.isShown()) {
                touch = Touch.OPEN;
                velocity = VelocityTracker.obtain();
                fromBar = inside(page,startX,startY)[1] >= page.getHeight();
                // A quick reverse swipe can reopen without tapping a newly exposed pin.
                if (interrupted) {
                    velocity.addMovement(e);
                    return true;
                }
            } else {
                int[] location = new int[2];
                grid.getLocationInWindow(location);
                // Decide once. Scrolling back to the first row never dismisses the drawer.
                if (!grid.isShown() || startY < location[1] || !grid.canScrollList(-1)) {
                    touch = Touch.PULL;
                    velocity = VelocityTracker.obtain();
                }
            }
        }
        if (velocity != null) velocity.addMovement(e);
        if (action == MotionEvent.ACTION_POINTER_DOWN && touch != Touch.CONSUME) {
            if (touch == Touch.DRAG) settle(false);
            else if (touch == Touch.RAISE) settle(true);
            else if (touch == Touch.CARRY) endCarry();
            else cancelChild(e);
            touch = Touch.CONSUME;
        }
        float dy = e.getY()-startY;
        if ((action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP)
                && (touch == Touch.PULL || touch == Touch.OPEN)) {
            float dx = Math.abs(e.getX()-startX);
            if (dx > slop && dx >= Math.abs(dy)) touch = Touch.CHILD;
            else if (touch == Touch.PULL && dy < -slop) touch = Touch.CHILD;
            else if (touch == Touch.PULL && dy > slop) {
                cancelChild(e);
                touch = Touch.DRAG;
                front.setVisibility(View.VISIBLE);
            } else if (touch == Touch.OPEN && dy < -slop) {
                cancelChild(e);
                touch = Touch.RAISE;
                restY = startY;
                raise();
            }
        }
        if (touch == Touch.HELD && action == MotionEvent.ACTION_MOVE
                && Math.hypot(e.getX()-startX,dy) > slop) pickUp(e);
        else if (touch == Touch.CARRY && action == MotionEvent.ACTION_MOVE) carry(e);
        if (touch == Touch.RAISE && action != MotionEvent.ACTION_CANCEL) follow(e.getY());
        if (touch == Touch.DRAG && action == MotionEvent.ACTION_MOVE)
            drawer.setTranslationY(Math.max(0,dy-slop));
        boolean consumed = touch == Touch.DRAG || touch == Touch.RAISE || touch == Touch.CARRY || touch == Touch.CONSUME;
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (touch == Touch.DRAG) {
                velocity.computeCurrentVelocity(1000);
                // A short flick can arrive with no intermediate move samples.
                long elapsed = Math.max(1,e.getEventTime()-e.getDownTime());
                float speed = velocity.getYVelocity();
                if (speed == 0 && elapsed < 140) speed = dy*1000f/elapsed;
                settle(action == MotionEvent.ACTION_UP && (dy >= dp(122)
                        || (dy >= dp(28) && speed >= dp(850))));
            } else if (touch == Touch.RAISE) {
                velocity.computeCurrentVelocity(1000);
                long elapsed = Math.max(1,e.getEventTime()-e.getDownTime());
                float speed = velocity.getYVelocity();
                if (speed == 0 && elapsed < 140) speed = dy*1000f/elapsed;
                boolean up = speed <= -dp(300) || (-dy >= reach()*.3f && speed < dp(300));
                settle(action == MotionEvent.ACTION_CANCEL || !up);
            } else if (touch == Touch.CARRY) {
                if (action == MotionEvent.ACTION_UP) putDown();
                else endCarry();
            }
            resetTouch();
        }
        return consumed || super.dispatchTouchEvent(e);
    }

    @Override public void onBackPressed() { stopMotion(); close(); }
    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); stopMotion(); close(); }
    @Override protected void onResume() {
        super.onResume();
        recentAllowed = Recents.allowed(this);
        checkApps();
        shown = this;
        main.removeCallbacks(checkSquare);
        main.postDelayed(checkSquare,4000);
        if (squareAt != 0 && SystemClock.uptimeMillis()-squareAt < 3000) main.post(this::recents);
        squareAt = 0;
    }
    @Override protected void onPause() {
        if (shown == this) shown = null;
        stopMotion();
        dismissMenu();
        recent.hide();
        share.dismiss();
        super.onPause();
    }

    @Override protected void onDestroy() {
        dismissMenu();
        share.dismiss();
        policyChecks.shutdownNow();
        if (dialog != null) dialog.dismiss();
        ++generation;
        unregisterReceiver(changes);
        worker.shutdownNow();

        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
