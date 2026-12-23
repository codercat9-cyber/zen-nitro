"""Offline regression tests for the Android release robot."""
import importlib.util
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch

TOOLS = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("apk", TOOLS / "build-apk.py")
apk = importlib.util.module_from_spec(spec)
spec.loader.exec_module(apk)


class RobotTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)

    def test_auto_runs_apks_even_if_modules_fail(self):
        tools = self.root / "tools"
        tools.mkdir()
        shutil.copy(TOOLS / "zen-cores.sh", tools)
        for name, cmd in {
            "build-apk.py": 'echo "apk $*" >> "$WORK/calls"; exit "$APK_RC"',
            "cores-bot.sh": 'echo "modules $*" >> "$WORK/calls"; exit "$MODULE_RC"',
            "git": "exit 1", "curl": "exit 1", "notify-send": "exit 0",
        }.items():
            script = tools / name
            script.write_text("#!/bin/sh\n" + cmd + "\n")
            script.chmod(0o755)
        conf = self.root / "conf"
        for auto, app, modules in [(1, 0, 7), (0, 0, 0), (1, 1, 0)]:
            with self.subTest(auto=auto, app=app, modules=modules):
                calls = self.root / "calls"
                calls.write_text("")
                conf.write_text(f"AUTO_PUBLISH={auto}\n")
                env = dict(PATH=f"{tools}:/usr/bin:/bin", HOME=str(self.root), CONF=str(conf),
                           WORK=str(self.root), APK_RC=str(app), MODULE_RC=str(modules))
                result = subprocess.run(["bash", tools / "zen-cores.sh", "auto"], env=env)
                self.assertEqual(result.returncode, app or modules)
                flag = " --publish" if auto else ""
                self.assertEqual(calls.read_text().strip(), f"apk --robot{flag}\nmodules{flag}")

    def test_rejects_bad_signer_and_duplicate_signers(self):
        cert = "Signer #1 certificate SHA-256 digest: " + "a" * 64
        with patch.dict(os.environ, ZEN_APK_CERT_SHA256="a" * 64):
            for value in [cert + "\n" + cert, "", cert[:-1] + "b"]:
                with patch.object(apk, "output", return_value=value), self.assertRaises(SystemExit):
                    apk.signer(Path("test.apk"))

    def test_old_queue_cannot_overwrite_newer_channel(self):
        pending = self.root / "queue.json"
        pending.write_text(json.dumps(dict(version="4.0.6", code=58, core="v1.14.10")))
        live = self.root / "server/updates/zen"
        live.mkdir(parents=True)
        (live / "zen.json").write_text('{"versionCode":59}')
        with patch.object(apk, "PENDING_PUBLICATION", pending), patch.dict(os.environ, SM=str(self.root)):
            with self.assertRaisesRegex(SystemExit, "более новая"):
                apk.publish_pending()
        self.assertTrue(pending.exists())

    def test_catalog_must_reference_both_variants(self):
        cat = self.root / "catalog.json"
        manifest = {"apk": {"universal": "app.apk", "universal-stealth": "s.apk"}}
        apps = [{"id": name, "manifest": "zen/zen.json"} for name in ("zen-nitro", "zen-nitro-stealth")]
        for fields in [{}, {"apk": "app.apk"}, {"apk": "s.apk", "hidden": True},
                       {"apk": "s.apk", "versionCode": 57}]:
            cat.write_text(json.dumps({"apps": [apps[0], {**apps[1], **fields}]}))
            with self.assertRaises(SystemExit):
                apk.check_store(cat, manifest)
        apps[1]["apk"] = "s.apk"
        cat.write_text(json.dumps({"apps": apps}))
        apk.check_store(cat, manifest)

    def test_failed_live_check_restores_previous_directory(self):
        live = self.root / "server/updates/zen"
        live.mkdir(parents=True)
        (live / "zen.json").write_text('{"versionCode":58,"apk":{"sample":"sample.apk"}}')
        (live / "sample.apk").write_text("previous")
        old = apk.inventory(live)
        publisher = self.root / "tools/publish-zen.sh"
        publisher.parent.mkdir()
        publisher.write_text("""#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
mkdir -p backups/zen/old
cp server/updates/zen/* backups/zen/old/
echo next > server/updates/zen/sample.apk
""")
        publisher.chmod(0o755)
        with patch.object(apk, "check_channel", side_effect=[None, SystemExit("test")]):
            with self.assertRaisesRegex(SystemExit, "test"):
                apk.publish_bundle(self.root, self.root, dict(core="v1.14.11", code=59), {})
        self.assertEqual(apk.inventory(live), old)
        self.assertEqual(apk.inventory(self.root / "backups/zen/old"), old)


if __name__ == "__main__":
    unittest.main()
