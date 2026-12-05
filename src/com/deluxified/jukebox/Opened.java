package com.deluxified.jukebox;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;

/**
 * A song (or .m3u) handed over by another app with "Open with", as a file on disk. File managers send content://
 * links; with all-files access the real path is usually recoverable, so the rest of that folder can be the queue.
 * When it isn't (an attachment, a download from a cloud app), the song is copied into the cache and played alone.
 */
final class Opened {
    static File file(Context c, Uri u) {
        if (u == null) return null;
        if ("file".equals(u.getScheme())) return readable(new File(u.getPath()));
        if (!"content".equals(u.getScheme())) return null;
        File f = null;
        try {
            // Files / DocumentsUI: "primary:Music/Artist/song.mp3", or "1234-ABCD:..." for an SD card
            if (DocumentsContract.isDocumentUri(c, u) && "com.android.externalstorage.documents".equals(u.getAuthority())) {
                String[] id = DocumentsContract.getDocumentId(u).split(":", 2);
                if (id.length == 2) f = readable(new File("primary".equalsIgnoreCase(id[0])
                    ? "/storage/emulated/0" : "/storage/" + id[0], id[1]));
            }
        } catch (Exception ignored) {}
        if (f == null) f = readable(dataColumn(c, u));   // MediaStore, Samsung My Files
        return f != null ? f : copy(c, u);
    }

    static File readable(File f) { return f != null && f.isFile() && f.canRead() ? f : null; }

    static File dataColumn(Context c, Uri u) {
        try (Cursor q = c.getContentResolver().query(u, new String[]{"_data"}, null, null, null)) {
            if (q != null && q.moveToFirst() && !q.isNull(0)) return new File(q.getString(0));
        } catch (Exception ignored) {}
        return null;
    }

    /** Into a folder of its own, so "the rest of the folder" is just this song. */
    static File copy(Context c, Uri u) {
        String name = null;
        try (Cursor q = c.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (q != null && q.moveToFirst()) name = q.getString(0);
        } catch (Exception ignored) {}
        if (name == null || name.isEmpty()) name = "song";
        name = name.replace('/', '_');
        if (!Playlists.audio(name) && !Playlists.playlist(name)) name += ext(c.getContentResolver().getType(u));
        File dir = new File(c.getCacheDir(), "opened");
        File[] old = dir.listFiles();
        if (old != null) for (File o : old) o.delete();
        dir.mkdirs();
        File out = new File(dir, name);
        try (InputStream in = c.getContentResolver().openInputStream(u); OutputStream os = new FileOutputStream(out)) {
            if (in == null) return null;
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) os.write(buf, 0, n);
            return out;
        } catch (Exception e) {
            out.delete();
            return null;
        }
    }

    // the extension Playlists.audio() needs; MediaPlayer itself goes by the contents
    static String ext(String mime) {
        if (mime == null) return ".mp3";
        if (mime.contains("mp4") || mime.contains("aac") || mime.contains("m4a")) return ".m4a";
        if (mime.contains("flac")) return ".flac";
        if (mime.contains("opus")) return ".opus";
        if (mime.contains("ogg")) return ".ogg";
        if (mime.contains("wav")) return ".wav";
        if (mime.contains("mpegurl")) return ".m3u8";
        return ".mp3";
    }
}
