package com.melodix.settings.system;

import java.io.File;
import java.nio.file.Files;

public class StorageInfoTest {
    static void check(boolean c, String m) { if (!c) { System.out.println("FAIL " + m); System.exit(1); } }
    public static void main(String[] a) throws Exception {
        File cache = Files.createTempDirectory("cache").toFile(), keep = Files.createTempDirectory("keep").toFile();
        File sub = new File(cache, "http/x"); sub.mkdirs();
        Files.write(new File(sub, "a").toPath(), new byte[1500]); Files.write(new File(cache, "b").toPath(), new byte[500]);
        File data = new File(keep, "user.db"); Files.write(data.toPath(), new byte[999]);
        check(StorageInfo.size(cache) == 2000, "size " + StorageInfo.size(cache));
        check(StorageInfo.size(cache, new File(cache, "missing"), null) == 2000, "missing and null count 0");
        check(StorageInfo.clear(cache) == 2000, "freed");
        check(cache.isDirectory() && cache.list().length == 0, "folder kept, emptied");
        check(data.length() == 999, "outside folder untouched");
        File link = new File(cache, "link"); Files.createSymbolicLink(link.toPath(), keep.toPath());
        check(StorageInfo.size(cache) == 0, "link not followed");
        StorageInfo.clear(cache);
        check(data.exists() && data.length() == 999, "link target survives clear");
        check(StorageInfo.format(512).equals("512 o") && StorageInfo.format(2048).contains("2,0 Ko") && StorageInfo.format(3 * 1048576).contains("3,0 Mo"), "format");
        System.out.println("OK");
    }
}
