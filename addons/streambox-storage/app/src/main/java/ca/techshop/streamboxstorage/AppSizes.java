package ca.techshop.streamboxstorage;

import android.app.AppOpsManager;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The apps on this box with their live sizes, and whether each may be touched. Everything here may run off the main thread. */
final class AppSizes {
    static final class App {
        final ApplicationInfo info;
        final String name;
        final Protect.Guard guard;
        long code;
        long data;
        long cache;
        /** False without Usage access: code is then the APK files alone, and the rest is unknown. */
        boolean exact;

        App(ApplicationInfo info, String name, Protect.Guard guard) {
            this.info = info;
            this.name = name;
            this.guard = guard;
        }

        long total() {
            return code + data + cache;
        }
    }

    static boolean usageAccess(Context context) {
        AppOpsManager ops = context.getSystemService(AppOpsManager.class);
        int mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName());
        if (mode != AppOpsManager.MODE_DEFAULT) return mode == AppOpsManager.MODE_ALLOWED;
        return context.checkSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED;
    }

    static List<App> load(Context context) {
        PackageManager pm = context.getPackageManager();
        Set<String> homes = homes(pm);
        List<App> apps = new ArrayList<>();
        for (ApplicationInfo info : pm.getInstalledApplications(0)) {
            App app = new App(info, info.loadLabel(pm).toString(), guard(context, info, homes));
            measure(context, app);
            // Android's own small parts would only bury the apps that matter.
            if (app.guard != Protect.Guard.SYSTEM || app.total() >= 1L << 20) apps.add(app);
        }
        apps.sort((a, b) -> Long.compare(b.total(), a.total()));
        return apps;
    }

    /** One app, or null when it isn't on this box. */
    static App one(Context context, String pkg) {
        PackageManager pm = context.getPackageManager();
        try {
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            App app = new App(info, info.loadLabel(pm).toString(), guard(context, info, homes(pm)));
            measure(context, app);
            return app;
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    /** Asked again right before an uninstall. An app that can't be looked up counts as protected. */
    static Protect.Guard guardNow(Context context, String pkg) {
        PackageManager pm = context.getPackageManager();
        try {
            return guard(context, pm.getApplicationInfo(pkg, 0), homes(pm));
        } catch (PackageManager.NameNotFoundException e) {
            return Protect.Guard.SYSTEM;
        }
    }

    /** Whether another profile on this box has the app too: its app file then outlives an uninstall from this one. */
    static boolean elsewhere(Context context, String pkg) {
        LauncherApps apps = context.getSystemService(LauncherApps.class);
        for (UserHandle user : context.getSystemService(UserManager.class).getUserProfiles()) {
            if (user.equals(Process.myUserHandle())) continue;
            try {
                if (apps.getApplicationInfo(pkg, 0, user) != null) return true;
            } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
                // Not in that profile, or Android won't say.
            }
        }
        return false;
    }

    private static Protect.Guard guard(Context context, ApplicationInfo info, Set<String> homes) {
        String self = context.getPackageName();
        boolean system = (info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
        boolean sameKey = context.getPackageManager().checkSignatures(self, info.packageName) == PackageManager.SIGNATURE_MATCH;
        return Protect.guard(info.packageName, self, system, sameKey, homes);
    }

    /** The Home app. When none is the default, all the ones that could be: any of them may be what the person sees. */
    private static Set<String> homes(PackageManager pm) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        Set<String> all = new HashSet<>();
        for (ResolveInfo r : pm.queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY)) all.add(r.activityInfo.packageName);
        ResolveInfo chosen = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
        if (chosen == null || !all.contains(chosen.activityInfo.packageName)) return all;
        Set<String> one = new HashSet<>();
        one.add(chosen.activityInfo.packageName);
        return one;
    }

    private static void measure(Context context, App app) {
        if (usageAccess(context)) {
            try {
                StorageStats stats = context.getSystemService(StorageStatsManager.class)
                        .queryStatsForPackage(app.info.storageUuid, app.info.packageName, Process.myUserHandle());
                app.code = stats.getAppBytes();
                app.cache = stats.getCacheBytes();
                app.data = Sizes.dataOnly(stats.getDataBytes(), app.cache);
                app.exact = true;
                return;
            } catch (IOException | PackageManager.NameNotFoundException | RuntimeException ignored) {
                // Measured from its files below.
            }
        }
        // The firmware's own copy of a system app isn't on the storage being cleaned.
        if (app.info.sourceDir != null && app.info.sourceDir.startsWith("/data/")) {
            app.code = new File(app.info.sourceDir).length();
            if (app.info.splitSourceDirs != null) for (String split : app.info.splitSourceDirs) app.code += new File(split).length();
        }
    }

    private AppSizes() {
    }
}
