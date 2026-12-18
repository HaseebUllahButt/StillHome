package dev.stillhome;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import android.widget.Toast;
import java.io.*;
import java.util.ArrayList;
import java.util.concurrent.*;
import java.util.zip.*;

final class Share {
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private AlertDialog dialog;
    private volatile int generation;

    static void clean(Context context) {
        Context app = context.getApplicationContext();
        worker.execute(() -> ShareProvider.clean(app));
    }

    void dismiss() {
        generation++;
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    void show(Activity home, String pkg) {
        dismiss();
        int request = generation;
        worker.execute(() -> {
            try {
                PackageManager pm = home.getPackageManager();
                ApplicationInfo info = pm.getApplicationInfo(pkg, PackageManager.GET_META_DATA);
                // WebAPK manifests can contain private start URLs.
                if (pkg.contains(".webapk.") || (info.metaData != null &&
                        info.metaData.containsKey("org.chromium.webapk.shell_apk.startUrl"))) {
                    unavailable(home, request);
                    return;
                }
                boolean file = (info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0
                        && readable(info);
                boolean link = pkg.equals("com.whatsapp") || pkg.equals("com.whatsapp.w4b");
                try {
                    link |= "com.android.vending".equals(pm.getInstallSourceInfo(pkg).getInstallingPackageName());
                } catch (SecurityException | PackageManager.NameNotFoundException ignored) {}
                boolean play = link;
                main.post(() -> options(home, request, info, play, file));
            } catch (PackageManager.NameNotFoundException | RuntimeException e) {
                unavailable(home, request);
            }
        });
    }

    private static boolean readable(ApplicationInfo info) {
        if (info.splitNames != null && (info.splitSourceDirs == null || info.splitNames.length != info.splitSourceDirs.length)) return false;
        if (!new File(info.publicSourceDir).canRead() || !info.sourceDir.equals(info.publicSourceDir)) return false;
        if (info.splitSourceDirs != null)
            for (String path : info.splitSourceDirs) if (!new File(path).canRead()) return false;
        return true;
    }

    private static boolean split(ApplicationInfo info) {
        return info.splitSourceDirs != null && info.splitSourceDirs.length > 0;
    }

    private void options(Activity home, int request, ApplicationInfo info, boolean link, boolean file) {
        if (generation != request) return;
        ArrayList<String> choices = new ArrayList<>();
        if (link) choices.add("Play Store link");
        if (file) choices.add(split(info) ? "All APKs (ZIP)" : "APK file");
        if (choices.isEmpty()) {
            unavailable(home, request);
            return;
        }
        dialog = new AlertDialog.Builder(home).setTitle("Share app")
                .setItems(choices.toArray(new String[0]), (d, index) -> {
                    if (link && index == 0) {
                        send(home, request, new Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, "https://play.google.com/store/apps/details?id=" + info.packageName));
                    } else {
                        Toast.makeText(home, "Preparing file…", Toast.LENGTH_SHORT).show();
                        worker.execute(() -> prepare(home, request, info));
                    }
                }).show();
    }

    private void prepare(Activity home, int request, ApplicationInfo info) {
        File copy = null;
        try {
            boolean archive = split(info);
            copy = ShareProvider.create(home, info.packageName + (archive ? ".zip" : ".apk"));
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(copy))) {
                if (archive) {
                    try (ZipOutputStream zip = new ZipOutputStream(out)) {
                        zip.setLevel(0);
                        zip.putNextEntry(new ZipEntry("base.apk"));
                        write(request, info.sourceDir, zip);
                        int n = 0;
                        for (String path : info.splitSourceDirs) {
                            zip.putNextEntry(new ZipEntry("split_" + (++n) + ".apk"));
                            write(request, path, zip);
                        }
                    }
                } else write(request, info.sourceDir, out);
            }
            Uri uri = ShareProvider.uri(copy);
            Intent send = new Intent(Intent.ACTION_SEND)
                    .setType(archive ? "application/zip" : "application/vnd.android.package-archive")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(ClipData.newRawUri("App", uri));
            Context app = home.getApplicationContext();
            main.postDelayed(() -> clean(app), ShareProvider.HOUR + 1000);
            main.post(() -> send(home, request, send));
        } catch (IOException | RuntimeException e) {
            if (copy != null) copy.delete();
            unavailable(home, request);
        }
    }

    private void write(int request, String path, OutputStream out) throws IOException {
        try (InputStream in = new FileInputStream(path)) {
            byte[] buffer = new byte[65536];
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (request != generation) throw new InterruptedIOException();
                out.write(buffer, 0, count);
            }
        }
    }

    private void send(Activity home, int request, Intent intent) {
        if (request != generation || home.isDestroyed() || home.isFinishing()) return;
        try {
            home.startActivity(Intent.createChooser(intent, null));
        } catch (ActivityNotFoundException | SecurityException e) {
            unavailable(home, request);
        }
    }

    private void unavailable(Activity home, int request) {
        main.post(() -> {
            if (request == generation) Toast.makeText(home, "Sharing unavailable for this app", Toast.LENGTH_SHORT).show();
        });
    }
}
