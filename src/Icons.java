package dev.stillhome;

import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.util.LruCache;
import java.io.*;
import java.util.*;

// Only the icon worker touches files. The UI reads completed bitmaps from memory.
final class Icons {
    private final Context context;
    private final int size;
    private final LinkedHashSet<File> files = new LinkedHashSet<>();
    private File dir;
    private final LruCache<String,Bitmap> memory;

    volatile int disk, renders;

    Icons(Context context, int size) {
        this.context = context;
        this.size = size;
        long budget = Math.min(24L*1024*1024, Runtime.getRuntime().maxMemory()/16);
        memory = new LruCache<>((int)Math.max(1, budget/(size*size*4L)));
    }

    Bitmap peek(String key) { return memory.get(key); }

    private void init() {
        if (dir != null) return;
        dir = new File(context.getCacheDir(),"icons1");
        dir.mkdirs();
        File[] saved = dir.listFiles();
        if (saved != null) Collections.addAll(files,saved);
    }

    void invalidate(String pkg) {
        init();
        String prefix = pkg + "_i_";
        for (String key : memory.snapshot().keySet())
            if (key.startsWith(prefix)) memory.remove(key);
        files.removeIf(file -> file.getName().startsWith(prefix) && file.delete());
    }

    Bitmap load(String key, ComponentName component) {
        Bitmap bitmap = peek(key);
        if (bitmap != null) return bitmap;
        init();
        File file = new File(dir,key);
        if (files.remove(file)) {
            files.add(file);
            disk++;
            bitmap = BitmapFactory.decodeFile(file.getPath());
            if (bitmap != null && bitmap.getWidth()==size && bitmap.getHeight()==size) {
                bitmap.prepareToDraw();
                memory.put(key,bitmap);
                return bitmap;
            }
        }
        renders++;
        PackageManager pm = context.getPackageManager();
        try {
            bitmap = render(pm.getActivityIcon(component));
        } catch (PackageManager.NameNotFoundException | RuntimeException ex) {
            bitmap = render(pm.getDefaultActivityIcon());
            memory.put(key,bitmap);
            return bitmap;
        }
        bitmap.prepareToDraw();
        memory.put(key,bitmap);
        if (!files.contains(file) && files.size() >= 192) {
            File oldest = files.iterator().next();
            if (!oldest.delete() && oldest.exists()) return bitmap;
            files.remove(oldest);
        }
        files.add(file);
        try (FileOutputStream out = new FileOutputStream(file)) {
            bitmap.compress(Bitmap.CompressFormat.PNG,100,out);
        } catch (IOException ignored) {
            file.delete();
        }
        return bitmap;
    }

    private Bitmap render(Drawable icon) {
        Bitmap raw = Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);
        icon.setBounds(0,0,size,size);
        icon.draw(new Canvas(raw));
        if (icon instanceof AdaptiveIconDrawable) return raw;
        int edge = size-1;
        for (int x : new int[]{0,edge})
            for (int y : new int[]{0,edge})
                if (Color.alpha(raw.getPixel(x,y)) < 240) return raw;
        Bitmap rounded = Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setShader(new BitmapShader(raw,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP));
        float r = size * .22f;
        new Canvas(rounded).drawRoundRect(0,0,size,size,r,r,paint);
        return rounded;
    }
}
