package ca.techshop.streamboxstorage;

import java.util.Locale;

final class Sizes {
    /** "1.4 GB", "85 MB" or "12 KB" from bytes. */
    static String text(long bytes) {
        if (bytes < 0) bytes = 0;
        if (bytes >= 1L << 30) return String.format(Locale.getDefault(), "%.1f GB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return Math.round(bytes / (double) (1L << 20)) + " MB";
        return Math.round(bytes / 1024.0) + " KB";
    }

    /** Android counts the cache inside the data; this is the data without it. */
    static long dataOnly(long dataBytes, long cacheBytes) {
        return Math.max(0, dataBytes - cacheBytes);
    }

    private Sizes() {
    }
}
