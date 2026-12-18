package ca.techshop.streamboxstorage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeNoException;

import ca.techshop.streamboxstorage.Installers.Deleted;
import ca.techshop.streamboxstorage.Installers.Found;
import ca.techshop.streamboxstorage.Installers.Kind;
import ca.techshop.streamboxstorage.Installers.State;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class InstallersTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private File root;

    @Before public void setUp() throws IOException {
        root = temp.newFolder("sdcard");
    }

    private File file(File base, String path, int size) throws IOException {
        File f = new File(base, path);
        assertTrue(f.getParentFile().isDirectory() || f.getParentFile().mkdirs());
        Files.write(f.toPath(), new byte[size]);
        return f;
    }

    private void link(File link, File target) {
        try {
            Files.createSymbolicLink(link.toPath(), target.toPath());
        } catch (IOException | UnsupportedOperationException e) {
            assumeNoException("this computer doesn't allow symbolic links", e);
        }
    }

    @Test public void kinds() {
        assertEquals(Kind.APK, Installers.kind("app.apk"));
        assertEquals(Kind.APK, Installers.kind("App (1).APK"));
        assertEquals(Kind.BUNDLE, Installers.kind("app.xapk"));
        assertEquals(Kind.BUNDLE, Installers.kind("app.apkm"));
        assertEquals(Kind.PARTIAL, Installers.kind("app.apk.part"));
        assertEquals(Kind.PARTIAL, Installers.kind("app.apk.crdownload"));
        for (String other : new String[] {"movie.mp4", "apk", ".apk", "app.apk.mp4", "notes.part", "app.apk.zip"})
            assertEquals(other, Kind.OTHER, Installers.kind(other));
    }

    @Test public void findsInstallersLargestFirst() throws IOException {
        file(root, "Download/small.apk", 10);
        file(root, "Download/Downloader/big.apk", 30);
        file(root, "Downloader/middle.xapk", 20);
        file(root, "Download/movie.mp4", 99);
        List<Found> found = Installers.find(root);
        assertEquals(3, found.size());
        assertEquals("big.apk", found.get(0).file.getName());
        assertEquals("small.apk", found.get(2).file.getName());
    }

    @Test public void leavesAppFoldersAlone() throws IOException {
        File own = file(root, "Android/data/com.x/files/base.apk", 5);
        file(root, "Download/Android/mine.apk", 5);
        assertEquals(1, Installers.find(root).size());
        assertFalse(Installers.mayDelete(root, own));
        assertEquals(Deleted.REFUSED, Installers.delete(root, new Found(own)));
        assertTrue(own.exists());
    }

    @Test public void deletesTheFileThatWasShown() throws IOException {
        File f = file(root, "Download/a.apk", 5);
        File other = file(root, "Download/b.apk", 5);
        assertEquals(Deleted.DONE, Installers.delete(root, new Found(f)));
        assertFalse(f.exists());
        assertTrue(other.exists());
    }

    @Test public void refusesAFileThatChanged() throws IOException {
        File f = file(root, "Download/a.apk", 5);
        Found shown = new Found(f);
        Files.write(f.toPath(), new byte[9]);
        assertEquals(Deleted.CHANGED, Installers.delete(root, shown));
        assertTrue(f.exists());
    }

    @Test public void reportsAFileAlreadyGone() throws IOException {
        File f = file(root, "Download/a.apk", 5);
        Found shown = new Found(f);
        assertTrue(f.delete());
        assertEquals(Deleted.GONE, Installers.delete(root, shown));
    }

    @Test public void refusesOutsideSharedStorage() throws IOException {
        File outside = file(temp.getRoot(), "elsewhere/a.apk", 5);
        assertEquals(Deleted.REFUSED, Installers.delete(root, new Found(outside)));
        File climbing = new File(root, "../elsewhere/a.apk");
        assertEquals(Deleted.REFUSED, Installers.delete(root, new Found(climbing)));
        File sibling = file(temp.getRoot(), "sdcard2/a.apk", 5);
        assertEquals(Deleted.REFUSED, Installers.delete(root, new Found(sibling)));
        assertTrue(outside.exists() && sibling.exists());
    }

    @Test public void refusesOtherFilesAndFolders() throws IOException {
        File movie = file(root, "Download/movie.mp4", 5);
        File folder = new File(root, "Download/folder.apk");
        assertTrue(folder.mkdir());
        assertEquals(Deleted.REFUSED, Installers.delete(root, new Found(movie)));
        assertEquals(Deleted.REFUSED, Installers.delete(root, new Found(folder)));
        assertTrue(movie.exists() && folder.exists());
    }

    @Test public void refusesLinks() throws IOException {
        File outside = file(temp.getRoot(), "elsewhere/a.apk", 5);
        file(root, "Download/real.apk", 5);
        File link = new File(root, "Download/link.apk");
        link(link, outside);
        link(new File(root, "folder"), outside.getParentFile());
        assertEquals(1, Installers.find(root).size());
        assertEquals(Deleted.REFUSED, Installers.delete(root, new Found(link)));
        assertEquals(Deleted.REFUSED, Installers.delete(root, new Found(new File(root, "folder/a.apk"))));
        assertTrue(outside.exists());
    }

    @Test public void installedState() {
        assertEquals(State.NOT_INSTALLED, Installers.state(3, -1));
        assertEquals(State.SAME, Installers.state(3, 3));
        assertEquals(State.NEWER, Installers.state(4, 3));
        assertEquals(State.OLDER, Installers.state(2, 3));
    }
}
