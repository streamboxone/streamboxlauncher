StreamBox: setting up a new box

You need a Windows PC on the same network as the box, and Android platform-tools (adb). If adb isn't found, unzip
platform-tools into this folder: https://developer.android.com/tools/releases/platform-tools

1. Finish the box's own setup, and join your Wi-Fi.

2. On the box: Settings > System > About, press Android TV OS build seven times to unlock Developer options.
   Then Settings > System > Developer options > turn on Wireless debugging.

3. Pair once. Under Wireless debugging, choose "Pair device with pairing code", then on the PC:

       adb pair <box ip>:<pairing port>

   Type the code it shows. Then use the IP address and port shown on the Wireless debugging page below.

4. Run:

       install.bat <box ip>:<port>

   Add -Debloat on an Onn 4K Pro, Onn Full HD or Chromecast with Google TV to also turn off or remove the unwanted apps in debloat-onn-4k-pro.txt.

   If it stops, it says why, and running it again is safe. The usual one on a new box: the saved Wi-Fi belongs to the
   setup wizard. On the box, forget the network and join it again, then run this again. The port may change.

5. On the box, Home asks once whether to load the StreamBox layout (https://streambox.online/layout.zip). Choose
   Load layout. To do it later, or from another file: on Home, hold OK on Settings, then Launcher settings, Backup and
   restore. Restore from a web address, or from a file.

6. Close debugging. Turn off Wireless debugging and USB debugging, choose to forget this PC, restart the box, then:

       install.bat <box ip> -CheckClosed

   Only CLOSED counts. UNKNOWN means the box didn't answer, so check that it's awake and try again.

The install also puts StreamBox Storage, StreamBox TV and StreamBox Support on the box, and turns on three accessibility services:
Home (remote buttons) and Home button from the launcher, and StreamBox Support's remote control, which stays idle
until a support session starts. They show under Settings > Accessibility and can be turned off there. StreamBox Storage
gets Usage access, for the size of each app, and All files access, to find and delete leftover installers. If one of
these three apps is already on the box signed with another key (an old test build), it says so and carries on:
uninstall that app and run this again.

Other apps come from the Update pill on Home, which reads https://streambox.online/updates.txt.
-UndoDebloat turns the listed apps back on, and brings back removed apps that came with the box. A removed app that
was installed later has to be installed again from the Play Store.

The install also declines Play Protect's app scanning (package_verifier_user_consent -1), so sideloaded apps aren't
checked for harmful behaviour. To undo it: adb shell settings delete global package_verifier_user_consent

It also puts a file at /sdcard/Download/TiviMate/Recordings, in place of the folder TiviMate records into, so recordings
can't fill the box. To undo it: adb shell rm /sdcard/Download/TiviMate/Recordings

It copies files\edge-settings.bak to /sdcard/Download, ready to restore in Edge. This package includes that file, so
share the package only with people who should have those settings.

If Aerial Views is installed, it becomes the screensaver. If it isn't, the screensaver is left alone: install it,
then run the script again.

Freeing space on a box
----------------------

With debugging on, as in steps 2 and 3:

       clean-storage.bat <box ip>:<port>

That only looks: free space, the profiles on the box, and which apps are in each. An old profile called new_user, left
over from first setup, can hold several hundred MB. StreamBox Storage on the box shows the size of each app and
uninstalls them; this does what an app can't:

       clean-storage.bat <box ip>:<port> -RemoveProfile 10      remove old profile 10 with its apps and data
       clean-storage.bat <box ip>:<port> -ClearSpeech           erase downloaded Text-to-Speech voices
       clean-storage.bat <box ip>:<port> -ClearGuide            erase the TV guide
       clean-storage.bat <box ip>:<port> -ClearPlayServices     erase Google Play Services' data; read its warning

Each shows what will be lost and goes ahead only when you type the words it asks for. None can be undone. It never
removes the main profile, one that is running, or one that holds the only copy of a StreamBox app. A profile with its
own name may be a child's: ask before removing it. Close debugging afterwards, as in step 6.
