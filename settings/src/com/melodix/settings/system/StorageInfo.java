package com.melodix.settings.system;

import java.io.File;
import java.util.Locale;

/** Measures and clears temporary cache folders only; never touches databases, preferences, sessions or downloads. */
public final class StorageInfo {
    private StorageInfo() { }

    /** Total bytes under the folders (missing ones count 0). Symbolic links are not followed. */
    public static long size(File... dirs) {
        long n = 0;
        for (File d : dirs) n += size(d, 0);
        return n;
    }

    private static long size(File f, int depth) {
        if (f == null || depth > 32 || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        File[] kids = isLink(f) ? null : f.listFiles();
        long n = 0;
        if (kids != null) for (File k : kids) n += size(k, depth + 1);
        return n;
    }

    /** Deletes what is inside the folders, keeps the folders; returns the bytes freed. */
    public static long clear(File... dirs) {
        long before = size(dirs);
        for (File d : dirs) {
            File[] kids = d == null || isLink(d) ? null : d.listFiles();
            if (kids != null) for (File k : kids) delete(k, 0);
        }
        return Math.max(0, before - size(dirs));
    }

    private static void delete(File f, int depth) {
        if (depth > 32) return;
        File[] kids = isLink(f) ? null : f.listFiles();
        if (kids != null) for (File k : kids) delete(k, depth + 1);
        f.delete();
    }

    private static boolean isLink(File f) {
        try { return !f.getCanonicalPath().equals(new File(f.getParentFile() == null ? f.getAbsoluteFile().getParentFile() : f.getParentFile().getCanonicalFile(), f.getName()).getPath()); }
        catch (Exception e) { return true; }
    }

    public static String format(long bytes) {
        if (bytes < 1024) return bytes + " o";
        if (bytes < 1024 * 1024) return String.format(Locale.FRANCE, "%.1f Ko", bytes / 1024.0);
        return String.format(Locale.FRANCE, "%.1f Mo", bytes / 1048576.0);
    }
}
