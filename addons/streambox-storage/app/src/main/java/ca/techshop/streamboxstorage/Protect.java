package ca.techshop.streamboxstorage;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Which apps this one refuses to touch. The screens use it to hide the options, and the action code asks again right
 * before it acts, so a stale list can't get a protected app removed.
 */
final class Protect {
    enum Guard {
        NONE, SELF, STREAMBOX, SUPPORT, HOME, SYSTEM
    }

    private static final Set<String> STREAMBOX = set(
            "com.gathin.tvhome",              // StreamBox Launcher
            "ca.techshop.streamboxupdates",   // StreamBox Updates
            "com.orbit.tv",                   // StreamboxTV
            "com.streambox.support",          // Streambox Support
            "com.streambox.support.dev",
            "ca.techshop.streamboxstorage");  // this app

    private static final Set<String> SUPPORT = set("com.carriez.flutter_hbb");   // RustDesk

    /** The only packages the guided clearing may open Android's page for. */
    static final String PLAY_SERVICES = "com.google.android.gms";
    static final String SPEECH = "com.google.android.tts";
    static final String TV_GUIDE = "com.android.providers.tv";
    private static final Set<String> GUIDED = set(PLAY_SERVICES, SPEECH, TV_GUIDE);

    /**
     * @param system  part of the firmware, updated or not
     * @param sameKey signed with the key this app is signed with, so a StreamBox app newer than the list above
     * @param homes   the app that is Home now, or every app that could be when none is chosen
     */
    static Guard guard(String pkg, String self, boolean system, boolean sameKey, Set<String> homes) {
        if (pkg == null || pkg.isEmpty() || pkg.equals(self)) return Guard.SELF;
        if (STREAMBOX.contains(pkg) || sameKey) return Guard.STREAMBOX;
        if (SUPPORT.contains(pkg)) return Guard.SUPPORT;
        if (homes.contains(pkg)) return Guard.HOME;
        if (system) return Guard.SYSTEM;
        return Guard.NONE;
    }

    static boolean mayUninstall(Guard guard) {
        return guard == Guard.NONE;
    }

    static boolean mayGuideClearing(String pkg) {
        return GUIDED.contains(pkg);
    }

    private static Set<String> set(String... packages) {
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(packages)));
    }

    private Protect() {
    }
}
