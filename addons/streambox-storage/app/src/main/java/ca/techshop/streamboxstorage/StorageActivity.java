package ca.techshop.streamboxstorage;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.UserManager;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.util.LruCache;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.io.File;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Three lists in one panel: apps by size, leftover installer files, and the few things worth clearing by hand.
 * Every action that removes something is checked again when it runs (Protect, Installers), not only when it is drawn.
 */
public final class StorageActivity extends Activity {
    private static final String ACTION_DONE = "ca.techshop.streamboxstorage.DONE";

    private enum Tab { APPS, INSTALLERS, CLEAR }

    private static final class Row {
        final String name;
        final String detail;
        final Runnable open;
        String size = "";
        ApplicationInfo icon;
        boolean locked;

        Row(String name, String detail, Runnable open) {
            this.name = name;
            this.detail = detail;
            this.open = open;
        }
    }

    private static final class Result {
        final List<Row> rows = new ArrayList<>();
        String status = "";
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final LruCache<String, Drawable> icons = new LruCache<>(40);
    private final Rows rows = new Rows();
    private Tab tab = Tab.APPS;
    private int loading;
    private TextView status;
    private ListView list;
    /** What the last action did, said above the list until the next one: coming back from Android's prompt loads the list twice. */
    private String outcome;
    private String uninstallingName;
    private boolean uninstallingElsewhere;
    private int nextRequest;

    private final BroadcastReceiver finished = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            int code = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (code == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) startActivity(confirm);
                return;
            }
            if (uninstallingName == null) return;
            outcome = getString(code != PackageInstaller.STATUS_SUCCESS ? R.string.not_uninstalled
                    : uninstallingElsewhere ? R.string.uninstalled_here : R.string.uninstalled, uninstallingName);
            uninstallingName = null;
            show(tab);
        }
    };

    @SuppressLint("UnspecifiedRegisterReceiverFlag")   // only below Android 13, which has no such flag
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_storage);
        status = findViewById(R.id.status);
        list = findViewById(R.id.list);
        list.setAdapter(rows);
        list.setOnItemClickListener((parent, view, position, id) -> rows.getItem(position).open.run());
        // The row keeps its selected look when the pills take the focus, unless it is drawn again.
        list.setOnFocusChangeListener((view, focused) -> rows.notifyDataSetChanged());
        findViewById(R.id.showApps).setOnClickListener(v -> show(Tab.APPS));
        findViewById(R.id.showInstallers).setOnClickListener(v -> show(Tab.INSTALLERS));
        findViewById(R.id.showClear).setOnClickListener(v -> show(Tab.CLEAR));
        findViewById(R.id.close).setOnClickListener(v -> finish());
        findViewById(R.id.showApps).requestFocus();
        IntentFilter filter = new IntentFilter(ACTION_DONE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(finished, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(finished, filter);
    }

    /** Also back from Settings or one of Android's questions, when the sizes and the permissions may have changed. */
    @Override
    protected void onResume() {
        super.onResume();
        show(tab);
    }

    /** From a long list, Back goes up to the buttons first. */
    @Override
    public void onBackPressed() {
        if (!list.hasFocus()) {
            super.onBackPressed();
            return;
        }
        list.setSelection(0);
        pill(tab).requestFocus();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(finished);
        main.removeCallbacksAndMessages(null);
        worker.shutdownNow();
        super.onDestroy();
    }

    private void show(Tab next) {
        boolean same = next == tab;
        tab = next;
        findViewById(R.id.showApps).setActivated(tab == Tab.APPS);
        findViewById(R.id.showInstallers).setActivated(tab == Tab.INSTALLERS);
        findViewById(R.id.showClear).setActivated(tab == Tab.CLEAR);
        showStorage();
        if (!same) {
            outcome = null;
            rows.set(new ArrayList<>());
        }
        status.setText(tab == Tab.INSTALLERS ? R.string.looking : R.string.measuring);
        int ticket = ++loading;
        worker.execute(() -> {
            Result result = load(next);
            main.post(() -> {
                if (ticket != loading) return;   // another list was asked for since
                int position = list.getSelectedItemPosition();
                status.setText(outcome != null ? outcome : result.status);
                // An empty list can't hold the focus.
                if (result.rows.isEmpty() && list.hasFocus()) pill(tab).requestFocus();
                rows.set(result.rows);
                if (same && position > 0 && !result.rows.isEmpty()) list.setSelection(Math.min(position, result.rows.size() - 1));
            });
        });
    }

    private View pill(Tab which) {
        return findViewById(which == Tab.APPS ? R.id.showApps : which == Tab.INSTALLERS ? R.id.showInstallers : R.id.showClear);
    }

    private Result load(Tab which) {
        switch (which) {
            case INSTALLERS: return installers();
            case CLEAR: return clearing();
            default: return apps();
        }
    }

    private void showStorage() {
        StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
        long total = stat.getTotalBytes();
        long free = stat.getAvailableBytes();
        ((TextView) findViewById(R.id.storageText)).setText(getString(R.string.storage, Sizes.text(free), Sizes.text(total)));
        ((ProgressBar) findViewById(R.id.storageBar)).setProgress(total == 0 ? 0 : (int) ((total - free) * 100 / total));
    }

    // Apps.

    private Result apps() {
        Result result = new Result();
        boolean access = AppSizes.usageAccess(this);
        result.status = getString(access ? R.string.apps_hint : R.string.apps_partial);
        if (!access) result.rows.add(usageRow());
        for (AppSizes.App app : AppSizes.load(this)) {
            String parts = app.exact
                    ? getString(R.string.app_parts, Sizes.text(app.code), Sizes.text(app.data), Sizes.text(app.cache))
                    : getString(R.string.app_part_only);
            boolean locked = !Protect.mayUninstall(app.guard);
            Row row = new Row(app.name, locked && app.guard != Protect.Guard.SYSTEM ? guardText(app.guard) + " · " + parts : parts,
                    () -> openApp(app));
            row.size = app.exact ? Sizes.text(app.total()) : getString(R.string.at_least, Sizes.text(app.total()));
            row.icon = app.info;
            row.locked = locked;
            result.rows.add(row);
        }
        return result;
    }

    private String guardText(Protect.Guard guard) {
        switch (guard) {
            case SELF: return getString(R.string.guard_self);
            case STREAMBOX: return getString(R.string.guard_streambox);
            case SUPPORT: return getString(R.string.guard_support);
            case HOME: return getString(R.string.guard_home);
            case SYSTEM: return getString(R.string.guard_system);
            default: return "";
        }
    }

    private void openApp(AppSizes.App app) {
        String sizes = app.exact
                ? getString(R.string.app_sizes, Sizes.text(app.code), Sizes.text(app.data), Sizes.text(app.cache))
                : getString(R.string.app_part_only);
        if (!Protect.mayUninstall(app.guard)) {
            // No way on to Android's page from here: that page offers to uninstall it and to clear its data.
            ask(app.name, sizes + "\n\n" + guardText(app.guard), R.string.back, 0, null, 0, null);
            return;
        }
        String note = getString(R.string.uninstall_note);
        if (AppSizes.elsewhere(this, app.info.packageName)) note += "\n\n" + getString(R.string.elsewhere_note, Sizes.text(app.code));
        ask(app.name, sizes + "\n\n" + note, R.string.back,
                R.string.uninstall, () -> uninstall(app.info.packageName, app.name),
                R.string.app_info, () -> openAppInfo(app.info.packageName));
    }

    /** Android asks the person itself; the answer comes back to the receiver above. */
    private void uninstall(String pkg, String name) {
        if (!Protect.mayUninstall(AppSizes.guardNow(this, pkg))) {
            status.setText(getString(R.string.refused, name));
            return;
        }
        uninstallingName = name;
        uninstallingElsewhere = AppSizes.elsewhere(this, pkg);
        status.setText(getString(R.string.uninstalling, name));
        Intent done = new Intent(ACTION_DONE).setPackage(getPackageName());
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        getPackageManager().getPackageInstaller()
                .uninstall(pkg, PendingIntent.getBroadcast(this, nextRequest++, done, flags).getIntentSender());
    }

    private void openAppInfo(String pkg) {
        open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)));
    }

    // Leftover installers.

    private Result installers() {
        Result result = new Result();
        if (!filesAccess()) {
            result.status = getString(R.string.installers_need_access);
            result.rows.add(new Row(getString(R.string.files_title), getString(R.string.files_row), this::askFilesAccess));
            return result;
        }
        File root = Environment.getExternalStorageDirectory();
        Set<String> seen = new HashSet<>();
        long total = 0;
        for (Installers.Found found : Installers.find(root)) {
            total += found.size;
            String what = describe(found, seen);
            String date = DateFormat.getMediumDateFormat(this).format(new Date(found.modified));
            Row row = new Row(found.file.getName(), getString(R.string.file_detail, date, what), () -> askDelete(root, found, date, what));
            row.size = Sizes.text(found.size);
            result.rows.add(row);
        }
        int count = result.rows.size();
        result.status = count == 0 ? getString(R.string.installers_none)
                : getResources().getQuantityString(R.plurals.installers_found, count, count, Sizes.text(total));
        return result;
    }

    /** What is in the file, and whether that app is on the box. seen collects app and version, to point out copies. */
    private String describe(Installers.Found found, Set<String> seen) {
        Installers.Kind kind = Installers.kind(found.file.getName());
        if (kind == Installers.Kind.BUNDLE) return getString(R.string.file_bundle);
        if (kind == Installers.Kind.PARTIAL) return getString(R.string.file_partial);
        PackageManager pm = getPackageManager();
        String path = found.file.getPath();
        PackageInfo inside = pm.getPackageArchiveInfo(path, 0);
        if (inside == null || inside.applicationInfo == null) return getString(R.string.file_bad);
        inside.applicationInfo.sourceDir = path;
        inside.applicationInfo.publicSourceDir = path;
        String label = inside.applicationInfo.loadLabel(pm).toString();
        String version = inside.versionName == null ? "" : inside.versionName;
        long installed = -1;
        try {
            installed = version(pm.getPackageInfo(inside.packageName, 0));
        } catch (PackageManager.NameNotFoundException ignored) {
            // Not on this box.
        }
        int text;
        switch (Installers.state(version(inside), installed)) {
            case SAME: text = R.string.file_same; break;
            case NEWER: text = R.string.file_newer; break;
            case OLDER: text = R.string.file_older; break;
            default: text = R.string.file_absent;
        }
        String what = getString(text, label, version);
        return seen.add(inside.packageName + "/" + version(inside)) ? what : getString(R.string.file_copy, what);
    }

    @SuppressWarnings("deprecation")
    private static long version(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private void askDelete(File root, Installers.Found found, String date, String what) {
        ask(getString(R.string.delete_title),
                getString(R.string.delete_text, found.file.getName(), Sizes.text(found.size), date, what, found.file.getParent()),
                R.string.cancel, R.string.delete, () -> {
                    outcome = outcome(Installers.delete(root, found), found);
                    show(tab);
                }, 0, null);
    }

    private String outcome(Installers.Deleted deleted, Installers.Found found) {
        switch (deleted) {
            case DONE: return getString(R.string.deleted, found.file.getName(), Sizes.text(found.size));
            case GONE: return getString(R.string.delete_gone);
            case CHANGED: return getString(R.string.delete_changed);
            case REFUSED: return getString(R.string.refused, found.file.getName());
            default: return getString(R.string.delete_failed);
        }
    }

    // Clearing by hand, on Android's own page.

    private Result clearing() {
        Result result = new Result();
        result.status = getString(R.string.clear_hint);
        if (!AppSizes.usageAccess(this)) result.rows.add(usageRow());
        guide(result, Protect.SPEECH, R.string.speech_name, R.string.speech_row, R.string.speech_text);
        guide(result, Protect.TV_GUIDE, R.string.guide_name, R.string.guide_row, R.string.guide_text);
        guide(result, Protect.PLAY_SERVICES, R.string.play_name, R.string.play_row, R.string.play_text);
        if (getSystemService(UserManager.class).getUserProfiles().size() > 1) {
            result.rows.add(new Row(getString(R.string.profile_name), getString(R.string.profile_row),
                    () -> ask(getString(R.string.profile_name), getString(R.string.profile_text), R.string.back, 0, null, 0, null)));
        }
        return result;
    }

    private void guide(Result result, String pkg, int name, int detail, int text) {
        AppSizes.App app = AppSizes.one(this, pkg);
        if (app == null) return;
        Row row = new Row(getString(name), getString(detail), () -> askClear(pkg, name, text));
        row.icon = app.info;
        // The data is what clearing frees.
        if (app.exact) row.size = Sizes.text(app.data + app.cache);
        result.rows.add(row);
    }

    private void askClear(String pkg, int name, int text) {
        Runnable go = () -> {
            if (Protect.mayGuideClearing(pkg)) openAppInfo(pkg);
        };
        if (!pkg.equals(Protect.PLAY_SERVICES)) {
            ask(getString(name), getString(text) + "\n\n" + getString(R.string.clear_steps),
                    R.string.cancel, R.string.continue_word, go, 0, null);
            return;
        }
        // Its own warning first, then the steps.
        ask(getString(R.string.play_title), getString(text), R.string.cancel, R.string.play_continue,
                () -> ask(getString(name), getString(R.string.clear_steps), R.string.cancel, R.string.continue_word, go, 0, null), 0, null);
    }

    // Permissions.

    private Row usageRow() {
        return new Row(getString(R.string.usage_title), getString(R.string.usage_row),
                () -> ask(getString(R.string.usage_title), getString(R.string.usage_text), R.string.cancel, R.string.open_settings,
                        () -> {
                            if (!open(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))) noPage("GET_USAGE_STATS");
                        }, 0, null));
    }

    private boolean filesAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void askFilesAccess() {
        if (Build.VERSION.SDK_INT < 30) {
            requestPermissions(new String[] {android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            return;
        }
        ask(getString(R.string.files_title), getString(R.string.files_text), R.string.cancel, R.string.open_settings, () -> {
            if (!open(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", getPackageName(), null)))
                    && !open(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))) noPage("MANAGE_EXTERNAL_STORAGE");
        }, 0, null);
    }

    private void noPage(String op) {
        ask(getString(R.string.no_page_title),
                getString(R.string.no_page_text, "adb shell appops set " + getPackageName() + " " + op + " allow"),
                R.string.back, 0, null, 0, null);
    }

    private boolean open(Intent intent) {
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    /** A question whose focus starts on the button that changes nothing. */
    private void ask(String title, String message, int safe, int act, Runnable onAct, int other, Runnable onOther) {
        outcome = null;
        Dialog dialog = new Dialog(this, R.style.Theme_Question);
        dialog.setContentView(R.layout.question);
        ((TextView) dialog.findViewById(R.id.title)).setText(title);
        ((TextView) dialog.findViewById(R.id.message)).setText(message);
        button(dialog, R.id.safe, safe, null);
        button(dialog, R.id.act, act, onAct);
        button(dialog, R.id.other, other, onOther);
        dialog.show();
        dialog.findViewById(R.id.safe).requestFocus();
    }

    private static void button(Dialog dialog, int id, int text, Runnable action) {
        if (text == 0) return;
        TextView button = dialog.findViewById(id);
        button.setText(text);
        button.setVisibility(View.VISIBLE);
        button.setOnClickListener(v -> {
            dialog.dismiss();
            if (action != null) action.run();
        });
    }

    private final class Rows extends BaseAdapter {
        private List<Row> shown = new ArrayList<>();

        void set(List<Row> next) {
            shown = next;
            notifyDataSetChanged();
        }

        @Override public int getCount() {
            return shown.size();
        }

        @Override public Row getItem(int position) {
            return shown.get(position);
        }

        @Override public long getItemId(int position) {
            return position;
        }

        @Override public View getView(int position, View old, ViewGroup parent) {
            View view = old != null ? old : getLayoutInflater().inflate(R.layout.row, parent, false);
            Row row = shown.get(position);
            ((TextView) view.findViewById(R.id.name)).setText(row.name);
            ((TextView) view.findViewById(R.id.detail)).setText(row.detail);
            ((TextView) view.findViewById(R.id.size)).setText(row.size);
            view.findViewById(R.id.lock).setVisibility(row.locked ? View.VISIBLE : View.GONE);
            ImageView icon = view.findViewById(R.id.icon);
            icon.setVisibility(row.icon == null ? View.GONE : View.VISIBLE);
            icon.setImageDrawable(row.icon == null ? null : icon(row.icon));
            return view;
        }

        private Drawable icon(ApplicationInfo info) {
            Drawable drawable = icons.get(info.packageName);
            if (drawable == null) {
                drawable = info.loadIcon(getPackageManager());
                icons.put(info.packageName, drawable);
            }
            return drawable;
        }
    }
}
