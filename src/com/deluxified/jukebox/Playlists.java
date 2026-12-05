package com.deluxified.jukebox;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The music on the phone: .m3u/.m3u8 playlists under /sdcard/Music, plus "All music". A folder works as a
 *  playlist too: its songs, A to Z (that's the queue when a song is opened from a file manager). */
final class Playlists {
    static final File MUSIC = new File("/sdcard/Music");
    static final String ALL = "all:";

    static boolean audio(String name) {
        String n = name.toLowerCase();
        return n.endsWith(".mp3") || n.endsWith(".m4a") || n.endsWith(".flac") || n.endsWith(".ogg")
            || n.endsWith(".opus") || n.endsWith(".wav") || n.endsWith(".aac");
    }

    /** Every playlist file under the Music folder, by name, with "All music" first. */
    static List<String> find() {
        List<File> found = new ArrayList<>();
        walk(MUSIC, 0, found, true);
        found.sort((a, b) -> name(a.getPath()).compareToIgnoreCase(name(b.getPath())));
        List<String> out = new ArrayList<>();
        out.add(ALL);
        for (File f : found) out.add(f.getPath());
        return out;
    }

    private static void walk(File dir, int depth, List<File> out, boolean lists) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) { if (depth < 5 && !f.getName().startsWith(".")) walk(f, depth + 1, out, lists); continue; }
            String n = f.getName().toLowerCase();
            if (lists ? playlist(n) : audio(n)) out.add(f);
        }
    }

    static boolean playlist(String name) {
        String n = name.toLowerCase();
        return n.endsWith(".m3u") || n.endsWith(".m3u8");
    }

    static String name(String path) {
        if (ALL.equals(path)) return "All music";
        String n = new File(path).getName();
        if (new File(path).isDirectory()) return n;
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    /** The playable files of a playlist, in playlist order. Missing entries are skipped. */
    static List<File> read(String path) {
        List<File> out = new ArrayList<>();
        if (ALL.equals(path)) {
            walk(MUSIC, 0, out, false);
            Collections.sort(out);
            return out;
        }
        File list = new File(path), dir = list.getParentFile();
        if (list.isDirectory()) {
            File[] fs = list.listFiles();
            if (fs != null) for (File f : fs) if (f.isFile() && audio(f.getName())) out.add(f);
            Collections.sort(out);
            return out;
        }
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(list), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                line = line.replace("﻿", "").trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                line = line.replace('\\', '/');
                File f = line.startsWith("/") ? new File(line) : new File(dir, line);
                if (f.isFile() && audio(f.getName())) out.add(f);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** {title, artist} guessed from a file name like "07 Whitney Houston - I'm Your Baby Tonight.mp3"
     *  until the tags are read. */
    static String[] guess(File f) {
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        n = n.replaceFirst("^\\d{1,3}\\s*([-.–_]+\\s*)?", "").trim();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\((.+?)\\)\\s*-\\s*(.+)$").matcher(n);   // "(A-Ha)- Take On Me"
        if (m.matches()) return new String[]{m.group(2).trim(), m.group(1).trim()};
        int dash = n.indexOf(" - ");
        if (dash > 0) return new String[]{n.substring(dash + 3).trim(), n.substring(0, dash).trim()};
        return new String[]{n, ""};
    }
}
