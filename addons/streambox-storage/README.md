# StreamBox Storage

Shows what is filling the box and helps clear it with the remote: apps by size, leftover installer files, and the few
pieces of Android data worth clearing by hand. It shows a warning or a question before anything is removed, and there is
no "clean everything" button.

## The screens

- **Apps**: every app with its live size, largest first, split into app, data and cache. Selecting one offers Uninstall,
  which goes through Android's own confirmation. Android's own parts under 1 MB are left out.
- **Leftover installers**: `.apk`, `.xapk`, `.apkm` and `.apks` files in shared storage, and unfinished downloads of
  them, with the date, the app inside and whether that app is installed. One is deleted at a time, after a question.
  Files in `/sdcard/Android` belong to apps and are never listed.
- **Clear data**: Text-to-Speech, the TV guide and Google Play Services. An app can't clear another app's data, so this
  explains what will be lost and opens Android's own page. Play Services has a warning of its own first.

Back goes from a list to the buttons above it, and from there closes the app.

## Protected apps

These show a lock and offer no uninstall or way to Android's page, and the uninstall code checks again right before it
acts (`Protect.java`):

- StreamBox Launcher, StreamBox Updates, StreamboxTV, Streambox Support and this app
- any app signed with the same key as this one
- RustDesk, used for remote support
- whichever app is Home now, or every app that could be when none is chosen
- anything that is part of Android

This only covers this app. Someone can still uninstall a protected app in Android's Settings: stopping that needs device
owner, which is set up before a Google account is added.

## Old profiles

Some boxes have a second profile (`new_user`) that nobody uses. An app can see that it is there but can't remove it or
measure it, so Clear data only says that it exists. An app that is also in that profile keeps its app file after an
uninstall here, and the question says so. A technician can look at it over ADB with `pm list users` and
`pm list packages --user <id>`.

## Permissions

- `PACKAGE_USAGE_STATS` (Usage access): the size of each app. Without it, only the app files are counted.
- `MANAGE_EXTERNAL_STORAGE` (All files access), or `READ_EXTERNAL_STORAGE` and `WRITE_EXTERNAL_STORAGE` on Android 10
  and older: finding and deleting installer files.
- `QUERY_ALL_PACKAGES`: listing the installed apps.
- `REQUEST_DELETE_PACKAGES`: asking Android to uninstall an app.

No network access and nothing in the background. The app asks for the first two and opens the right Settings page. They
can also be set over ADB during setup:

```bash
adb shell appops set ca.techshop.streamboxstorage GET_USAGE_STATS allow
adb shell appops set ca.techshop.streamboxstorage MANAGE_EXTERNAL_STORAGE allow
```

## Build

JDK 17 and Android SDK 34, then from this folder:

```bash
sh gradlew --no-daemon testReleaseUnitTest lintRelease assembleRelease
```
