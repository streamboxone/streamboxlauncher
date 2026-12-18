package ca.techshop.streamboxstorage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import ca.techshop.streamboxstorage.Protect.Guard;
import java.util.Collections;
import java.util.Set;
import org.junit.Test;

public class ProtectTest {
    private static final String SELF = "ca.techshop.streamboxstorage";
    private static final Set<String> NO_HOME = Collections.emptySet();

    private static Guard plain(String pkg) {
        return Protect.guard(pkg, SELF, false, false, NO_HOME);
    }

    @Test public void streamboxAppsAreProtected() {
        for (String pkg : new String[] {"com.gathin.tvhome", "ca.techshop.streamboxupdates", "com.orbit.tv",
                "com.streambox.support", "com.streambox.support.dev"}) {
            assertEquals(pkg, Guard.STREAMBOX, plain(pkg));
            assertFalse(pkg, Protect.mayUninstall(plain(pkg)));
            assertFalse(pkg, Protect.mayGuideClearing(pkg));
        }
    }

    @Test public void thisAppIsProtectedWhateverItsPackage() {
        assertEquals(Guard.SELF, plain(SELF));
        assertEquals(Guard.SELF, Protect.guard("x.y", "x.y", false, false, NO_HOME));
        assertFalse(Protect.mayUninstall(Protect.guard(SELF, "x.y", false, false, NO_HOME)));
    }

    @Test public void remoteSupportIsProtected() {
        assertEquals(Guard.SUPPORT, plain("com.carriez.flutter_hbb"));
    }

    @Test public void currentHomeIsProtected() {
        Set<String> homes = Collections.singleton("com.wolf.firelauncher");
        assertEquals(Guard.HOME, Protect.guard("com.wolf.firelauncher", SELF, false, false, homes));
        assertEquals(Guard.NONE, plain("com.wolf.firelauncher"));
    }

    @Test public void sameKeyIsProtected() {
        assertEquals(Guard.STREAMBOX, Protect.guard("com.streambox.future", SELF, false, true, NO_HOME));
    }

    @Test public void systemAppsCannotBeUninstalled() {
        assertEquals(Guard.SYSTEM, Protect.guard(Protect.PLAY_SERVICES, SELF, true, false, NO_HOME));
    }

    @Test public void onlyUnguardedAppsCanBeUninstalled() {
        for (Guard guard : Guard.values()) assertEquals(guard == Guard.NONE, Protect.mayUninstall(guard));
        assertTrue(Protect.mayUninstall(plain("com.tubitv")));
    }

    @Test public void lookalikesAreNotProtected() {
        assertEquals(Guard.NONE, plain("com.orbit.tv.other"));
        assertEquals(Guard.NONE, plain("ca.techshop.streamboxupdater"));
    }

    @Test public void noNameIsRefused() {
        assertFalse(Protect.mayUninstall(plain(null)));
        assertFalse(Protect.mayUninstall(plain("")));
    }

    @Test public void guidedClearingIsThreePackagesOnly() {
        assertTrue(Protect.mayGuideClearing("com.google.android.gms"));
        assertTrue(Protect.mayGuideClearing("com.google.android.tts"));
        assertTrue(Protect.mayGuideClearing("com.android.providers.tv"));
        assertFalse(Protect.mayGuideClearing("com.android.vending"));
        assertFalse(Protect.mayGuideClearing("com.tubitv"));
        assertFalse(Protect.mayGuideClearing(null));
    }
}
