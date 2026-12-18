"""deploy/clean-storage.ps1 against a fake box: it changes nothing unless asked and confirmed, and refuses the profiles
and apps it must not touch. Needs Windows PowerShell, so it is skipped elsewhere."""
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "deploy" / "clean-storage.ps1"
PROTECT = ROOT / "addons/streambox-storage/app/src/main/java/ca/techshop/streamboxstorage/Protect.java"

# Reads and writes state.json beside it, and logs every shell command that isn't a read.
FAKE_ADB = r'''
import json, pathlib, sys
here = pathlib.Path(__file__).parent
state = json.loads((here / "state.json").read_text())
args = sys.argv[1:]
if args[0] == "connect": print("connected"); sys.exit()
args = args[2:]
if args == ["get-state"]: print(state.get("state", "device")); sys.exit()
# Like the real one, shell swallows what was typed unless it is told not to read it.
if args[1] == "-n": del args[1]
else: sys.stdin.read()
cmd = " ".join(args[1:])
users = state["users"]
def info(i): return "UserInfo{%s:%s:1010}" % (i, users[i]["name"])
def save(): (here / "state.json").write_text(json.dumps(state))
if cmd == "pm list users":
    if state.get("nousers"): print("Error: boom"); sys.exit()
    print("Users:")
    for i in users: print("\t" + info(i) + (" running" if users[i].get("running") else ""))
elif cmd == "am get-current-user": print(state.get("current", "0"))
elif cmd.startswith("pm list packages -3 --user "):
    if state.get("noapps"): print("Error: boom"); sys.exit()
    for p in users[cmd.split()[-1]]["apps"]: print("package:" + p)
elif cmd == "dumpsys user":
    for i in users: print("  %s serialNo=%s\n    Type: %s" % (info(i), i, users[i]["type"]))
elif cmd == "dumpsys account":
    for i in users: print("User %s:\n  Accounts: %d\n    Account {name=someone@example.com}" % (info(i), users[i].get("accounts", 0)))
elif cmd == "df -k /data": print("Filesystem 1K-blocks Used Available Use% Mounted\n/dev/x 4096000 3000000 512000 90% /data")
elif cmd.startswith("getprop"): print("Fake")
else:
    with open(here / "log.txt", "a") as f: f.write(cmd + "\n")
    if cmd.startswith("pm remove-user ") and not state.get("stuck"):
        del users[cmd.split()[-1]]; save(); print("Success: removed user")
    elif cmd.startswith("pm clear "): print(state.get("clear", "Success"))
    else: print("Error")
'''


def box(**changes):
    state = {"users": {
        "0": {"name": "Owner", "type": "android.os.usertype.full.SYSTEM", "running": True, "accounts": 1,
              "apps": ["com.netflix.ninja", "com.orbit.tv"]},
        "10": {"name": "new_user", "type": "com.android.tv.profile", "apps": ["com.netflix.ninja", "com.old.app"]}}}
    state["users"]["10"].update(changes.pop("profile", {}))
    state.update(changes)
    return state


class ProtectedListTest(unittest.TestCase):
    def test_same_list_as_the_app(self):
        java = PROTECT.read_text(encoding="utf-8")
        in_app = set()
        for name in ("STREAMBOX", "SUPPORT"):
            body = re.search(name + r" = set\((.*?)\);", java, re.S).group(1)
            in_app |= set(re.findall(r'"([^"]+)"', body))
        block = re.search(r"\$protected = @\((.*?)\)", SCRIPT.read_text(encoding="utf-8"), re.S).group(1)
        self.assertEqual(set(re.findall(r"'([^']+)'", block)), in_app)


@unittest.skipUnless(os.name == "nt" and shutil.which("powershell"), "needs Windows PowerShell")
class CleanStorageTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.dir, True)
        shutil.copy(SCRIPT, self.dir)
        (self.dir / "fake.py").write_text(FAKE_ADB)
        (self.dir / "adb.cmd").write_text('@"%s" "%%~dp0fake.py" %%*\n' % sys.executable)

    def run_script(self, state, *args, typed=""):
        (self.dir / "state.json").write_text(json.dumps(state))
        env = {**os.environ, "LOCALAPPDATA": str(self.dir), "PATH": str(self.dir) + os.pathsep + os.environ["PATH"]}
        done = subprocess.run(["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                               str(self.dir / "clean-storage.ps1"), "192.168.1.50", *args],
                              input=typed + "\n", capture_output=True, text=True, env=env, timeout=120)
        log = self.dir / "log.txt"
        self.changes = log.read_text().splitlines() if log.is_file() else []
        return done.returncode, done.stdout + done.stderr

    def refused(self, state, why, *args):
        code, out = self.run_script(state, *(args or ("-RemoveProfile", "10")), typed="remove 10")
        self.assertEqual(self.changes, [], out)
        self.assertEqual(code, 1, out)
        self.assertIn(why, out)

    def test_looking_changes_nothing(self):
        code, out = self.run_script(box())
        self.assertEqual((code, self.changes), (0, []), out)
        self.assertIn("Only in this profile: com.old.app", out)
        self.assertIn("-RemoveProfile 10", out)
        self.assertNotIn("someone@example.com", out)

    def test_removes_the_profile_once_confirmed(self):
        code, out = self.run_script(box(), "-RemoveProfile", "10", typed="remove 10")
        self.assertEqual((code, self.changes), (0, ["pm remove-user 10"]), out)
        self.assertIn("all 2 apps still there", out)

    def test_anything_else_typed_skips(self):
        for typed in ("", "y", "yes", "remove", "remove 11", "REMOVE 10"):
            with self.subTest(typed=typed):
                code, out = self.run_script(box(), "-RemoveProfile", "10", typed=typed)
                self.assertEqual((code, self.changes), (0, []), out)
                self.assertIn("Skipped", out)

    def test_never_the_main_profile(self):
        self.refused(box(), "never removed", "-RemoveProfile", "0")
        self.refused(box(), "never removed", "-RemoveProfile", "-1")

    def test_refuses_a_profile_in_use_or_unknown(self):
        self.refused(box(current="10"), "in use now")
        self.refused(box(current="Error"), "could not read which profile")
        self.refused(box(profile={"running": True}), "is running")
        self.refused(box(), "no profile 12", "-RemoveProfile", "12")

    def test_refuses_other_kinds_of_profile(self):
        for kind in ("android.os.usertype.profile.MANAGED", "android.os.usertype.full.SECONDARY"):
            self.refused(box(profile={"type": kind}), "Only com.android.tv.profile")

    def test_refuses_when_a_protected_app_is_only_there(self):
        self.refused(box(profile={"apps": ["com.streambox.support"]}), "protected app is only in profile")
        # In both profiles, the main copy stays.
        code, out = self.run_script(box(profile={"apps": ["com.orbit.tv"]}), "-RemoveProfile", "10", typed="remove 10")
        self.assertEqual((code, self.changes), (0, ["pm remove-user 10"]), out)

    def test_stops_when_the_box_gives_no_answer(self):
        self.refused(box(nousers=True), "could not read the list of profiles")
        self.refused(box(noapps=True), "could not read the apps")
        self.refused(box(state="offline"), "the box answered 'offline'")

    def test_warns_about_a_profile_someone_may_use(self):
        _, out = self.run_script(box(profile={"name": "Sam", "accounts": 1}), "-RemoveProfile", "10")
        self.assertIn("name of its own", out)
        self.assertIn("1 accounts are signed in", out)
        self.assertEqual(self.changes, [])

    def test_clears_only_what_was_asked_and_confirmed(self):
        for flag, words, pkg in (("-ClearSpeech", "clear speech", "com.google.android.tts"),
                                 ("-ClearGuide", "clear guide", "com.android.providers.tv"),
                                 ("-ClearPlayServices", "clear play services", "com.google.android.gms")):
            with self.subTest(flag=flag):
                (self.dir / "log.txt").unlink(missing_ok=True)
                _, out = self.run_script(box(), flag, typed="yes")
                self.assertEqual(self.changes, [], out)
                code, out = self.run_script(box(), flag, typed=words)
                self.assertEqual((code, self.changes), (0, ["pm clear --user 0 " + pkg]), out)

    def test_a_profile_that_stays_is_reported(self):
        code, out = self.run_script(box(stuck=True), "-RemoveProfile", "10", typed="remove 10")
        self.assertEqual(code, 1, out)
        self.assertIn("STILL THERE", out)

    def test_a_failed_clear_is_reported(self):
        code, out = self.run_script(box(clear="Failed"), "-ClearSpeech", typed="clear speech")
        self.assertEqual(code, 1, out)
        self.assertIn("NOT CLEARED", out)


if __name__ == "__main__":
    unittest.main()
