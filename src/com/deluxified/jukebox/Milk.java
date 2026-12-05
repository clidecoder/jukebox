package com.deluxified.jukebox;

import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The full-screen visuals: MilkDrop presets drawn by projectM (native/milk.cpp, libjukeviz.so).
 * A visual is named "" (the now-playing scene with bars), "milk" (every preset) or "milk:Fractal"
 * (one folder of them). Presets come from /sdcard/Music/.milk when that exists (presets/<Folder>/….milk
 * and textures/), otherwise from the small set packed in the APK, unpacked on first use.
 */
final class Milk {
    static final boolean OK;
    static {
        boolean ok = false;
        try { System.loadLibrary("jukeviz"); ok = true; } catch (Throwable e) { /* another CPU: bars only */ }
        OK = ok;
    }

    /** Whether a visual is one of the MilkDrop ones (the rest are drawn by TvView). */
    static boolean uses(String visual) { return visual.equals("match") || visual.startsWith("milk"); }

    static native long create(int w, int h, String textures);
    static native void resize(long pm, int w, int h);
    static native void load(long pm, String preset, boolean smooth);
    static native void pcm(long pm, byte[] samples, int n);
    static native void pcm16(long pm, short[] samples, int from, int n);
    static native boolean render(long pm);
    static native void destroy(long pm);

    static final File USER = new File("/sdcard/Music/.milk");
    static final int BUNDLE = 2;   // bump when assets/milk.zip changes, so it is unpacked again

    static synchronized File root(Context c) {
        if (new File(USER, "presets").isDirectory()) return USER;
        File dir = new File(c.getFilesDir(), "milk"), mark = new File(dir, ".v" + BUNDLE);
        if (!mark.exists()) {
            wipe(dir);
            byte[] buf = new byte[65536];
            try (ZipInputStream z = new ZipInputStream(c.getAssets().open("milk.zip"))) {
                for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                    File f = new File(dir, e.getName());
                    if (!f.getCanonicalPath().startsWith(dir.getCanonicalPath() + "/")) continue;
                    if (e.isDirectory()) { f.mkdirs(); continue; }
                    f.getParentFile().mkdirs();
                    try (FileOutputStream o = new FileOutputStream(f)) { for (int n; (n = z.read(buf)) > 0; ) o.write(buf, 0, n); }
                }
                mark.createNewFile();
            } catch (Exception ignored) {}
        }
        return dir;
    }

    private static void wipe(File f) {
        File[] in = f.listFiles();
        if (in != null) for (File x : in) wipe(x);
        f.delete();
    }

    /** The preset folders, A to Z. */
    static List<String> folders(Context c) {
        List<String> out = new ArrayList<>();
        File[] in = new File(root(c), "presets").listFiles();
        if (in != null) for (File f : in) if (f.isDirectory() && !f.getName().startsWith("!") && !f.getName().startsWith(".")) out.add(f.getName());
        out.sort(String::compareToIgnoreCase);
        return out;
    }

    /** For "match": the presets in match.tsv (tools/pick.py chose them: they answer the beat and leave most of the
     *  screen dark), in its order, calmest first. Any other visual: every preset, or one folder's. */
    static List<File> presets(Context c, String visual) {
        List<File> out = new ArrayList<>();
        File dir = new File(root(c), "presets");
        if (visual.equals("match")) {
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(new File(root(c), "match.tsv")))) {
                for (String l; (l = r.readLine()) != null; ) {
                    File f = new File(dir, l.split("\t")[0]);
                    if (f.isFile()) out.add(f);
                }
            } catch (Exception ignored) {}
            if (!out.isEmpty()) return out;
        }
        if (visual.startsWith("milk:")) walk(new File(dir, visual.substring(5)), out);
        else for (String f : folders(c)) walk(new File(dir, f), out);
        return out;
    }

    private static void walk(File dir, List<File> out) {
        File[] in = dir.listFiles();
        if (in == null) return;
        Arrays.sort(in);
        for (File f : in) {
            if (f.isDirectory()) walk(f, out);
            else if (f.getName().toLowerCase().endsWith(".milk")) out.add(f);
        }
    }

    static String textures(Context c) { return new File(root(c), "textures").getPath(); }
}
