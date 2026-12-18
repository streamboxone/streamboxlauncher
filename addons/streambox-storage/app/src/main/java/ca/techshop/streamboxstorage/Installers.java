package ca.techshop.streamboxstorage;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Finds installer files left in shared storage, and deletes one only while it is still the file that was shown. */
final class Installers {
    private static final int MAX_DEPTH = 10;
    private static final Pattern BUNDLE = Pattern.compile(".+\\.(xapk|apkm|apks)", Pattern.CASE_INSENSITIVE);
    private static final Pattern APK = Pattern.compile(".+\\.apk", Pattern.CASE_INSENSITIVE);
    /** A browser's or Downloader's unfinished download of one. */
    private static final Pattern PARTIAL =
            Pattern.compile(".+\\.(apk|xapk|apkm|apks)\\.(part|partial|crdownload|download|tmp)", Pattern.CASE_INSENSITIVE);

    enum Kind { APK, BUNDLE, PARTIAL, OTHER }

    enum Deleted { DONE, GONE, CHANGED, REFUSED, FAILED }

    enum State { NOT_INSTALLED, SAME, NEWER, OLDER }

    static final class Found {
        final File file;
        final long size;
        final long modified;

        Found(File file) {
            this.file = file;
            size = file.length();
            modified = file.lastModified();
        }
    }

    static Kind kind(String name) {
        if (APK.matcher(name).matches()) return Kind.APK;
        if (BUNDLE.matcher(name).matches()) return Kind.BUNDLE;
        if (PARTIAL.matcher(name).matches()) return Kind.PARTIAL;
        return Kind.OTHER;
    }

    static List<Found> find(File root) {
        List<Found> found = new ArrayList<>();
        walk(root, root, 0, found);
        found.sort((a, b) -> Long.compare(b.size, a.size));
        return found;
    }

    private static void walk(File root, File dir, int depth, List<Found> found) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (Files.isSymbolicLink(child.toPath())) continue;
            if (child.isDirectory()) {
                if (depth < MAX_DEPTH && !isAppFolder(root, child)) walk(root, child, depth + 1, found);
            } else if (mayDelete(root, child)) {
                found.add(new Found(child));
            }
        }
    }

    /** /sdcard/Android holds the apps' own files. */
    private static boolean isAppFolder(File root, File dir) {
        return root.equals(dir.getParentFile()) && dir.getName().equalsIgnoreCase("Android");
    }

    /** Only a regular installer file, really inside shared storage once links and .. are resolved, and not an app's own. */
    static boolean mayDelete(File root, File file) {
        if (kind(file.getName()) == Kind.OTHER) return false;
        try {
            if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) return false;
            Path base = root.toPath().toRealPath();
            Path real = file.toPath().toRealPath();
            if (real.equals(base) || !real.startsWith(base)) return false;
            return !base.relativize(real).getName(0).toString().toLowerCase(Locale.ROOT).equals("android");
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    static Deleted delete(File root, Found shown) {
        File file = shown.file;
        if (!file.exists()) return Deleted.GONE;
        if (!mayDelete(root, file)) return Deleted.REFUSED;
        if (file.length() != shown.size || file.lastModified() != shown.modified) return Deleted.CHANGED;
        return file.delete() ? Deleted.DONE : Deleted.FAILED;
    }

    /** installed is -1 when the app isn't on this box. */
    static State state(long inFile, long installed) {
        if (installed < 0) return State.NOT_INSTALLED;
        if (inFile == installed) return State.SAME;
        return inFile > installed ? State.NEWER : State.OLDER;
    }

    private Installers() {
    }
}
