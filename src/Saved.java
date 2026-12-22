package dev.stillhome;

import java.io.*;
import java.util.*;

// Keeps the finished app list, so a fresh start can show it before Android reports the installed apps.
final class Saved {
    private static final int FORMAT = 1;
    private final File file;

    Saved(File dir) { file = new File(dir,"apps"); }

    List<Home.App> read() {
        List<Home.App> list = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (in.readInt() != FORMAT) return list;
            for (int left = in.readInt(); left > 0; left--)
                list.add(new Home.App(in.readUTF(),in.readUTF(),in.readUTF(),in.readUTF(),in.readBoolean()));
        } catch (IOException | RuntimeException ex) {
            // The full scan replaces a missing or damaged list.
            list.clear();
        }
        return list;
    }

    void write(List<Home.App> list) {
        File next = new File(file.getPath()+".new");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(next)))) {
            out.writeInt(FORMAT);
            out.writeInt(list.size());
            for (Home.App app : list) {
                out.writeUTF(app.id);
                out.writeUTF(app.label);
                out.writeUTF(app.sourceDir);
                out.writeUTF(app.key);
                out.writeBoolean(app.system);
            }
        } catch (IOException ex) {
            next.delete();
            return;
        }
        if (!next.renameTo(file)) next.delete();
    }
}
