import os
import subprocess
import tempfile
import unittest
from pathlib import Path


REPO = Path(__file__).resolve().parents[1]
HELPER = REPO / "scripts" / "build-owner-debug.sh"


class OwnerSigningHelperTests(unittest.TestCase):
    def test_relative_and_tilde_paths_are_normalized_and_passwords_are_hidden(self):
        self.run_valid_build("keys/owner key.jks")
        self.run_valid_build("~/keys/owner key.jks")

    def run_valid_build(self, key_path):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            project = root / "project"
            work = root / "work"
            key_dir = work / "keys"
            bin_dir = root / "bin"
            (project / "scripts").mkdir(parents=True)
            (project / "android").mkdir()
            key_dir.mkdir(parents=True)
            bin_dir.mkdir()

            helper = project / "scripts" / "build-owner-debug.sh"
            helper.write_bytes(HELPER.read_bytes())
            helper.chmod(0o755)
            keystore = key_dir / "owner key.jks"
            keystore.write_bytes(b"synthetic key fixture")

            fake_java = bin_dir / "java"
            fake_java.write_text(
                "#!/bin/sh\nprintf 'openjdk version \\\"17.0.1\\\"\\n' >&2\nexit 0\n",
                encoding="utf-8",
            )
            fake_java.chmod(0o755)
            fake_gradle = project / "android" / "gradlew"
            fake_gradle.write_text(
                "#!/usr/bin/env bash\n"
                "set -eu\n"
                "[[ \"$OPEN_AKORN_DEBUG_STORE_FILE\" == \"$EXPECTED_KEY\" ]]\n"
                "[[ \"$OPEN_AKORN_DEBUG_STORE_PASSWORD\" == \"store-secret\" ]]\n"
                "[[ \"$OPEN_AKORN_DEBUG_KEY_ALIAS\" == \"owner-alias\" ]]\n"
                "[[ \"$OPEN_AKORN_DEBUG_KEY_PASSWORD\" == \"key-secret\" ]]\n"
                "printf 'FAKE_GRADLE_OK\\n'\n",
                encoding="utf-8",
            )
            fake_gradle.chmod(0o755)

            environment = dict(os.environ)
            environment["PATH"] = f"{bin_dir}{os.pathsep}{environment['PATH']}"
            environment["HOME"] = str(work)
            environment["EXPECTED_KEY"] = str(keystore.resolve())
            result = subprocess.run(
                ["bash", str(helper)],
                cwd=work,
                env=environment,
                input=f"{key_path}\nstore-secret\nowner-alias\nkey-secret\n",
                text=True,
                capture_output=True,
                check=False,
            )

            self.assertEqual(0, result.returncode, result.stderr)
            self.assertIn("FAKE_GRADLE_OK", result.stdout)
            self.assertNotIn("store-secret", result.stdout)
            self.assertNotIn("key-secret", result.stdout)

    def test_rejects_java_older_than_17_before_prompting_for_secrets(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            project = root / "project"
            bin_dir = root / "bin"
            (project / "scripts").mkdir(parents=True)
            (project / "android").mkdir()
            bin_dir.mkdir()
            helper = project / "scripts" / "build-owner-debug.sh"
            helper.write_bytes(HELPER.read_bytes())
            helper.chmod(0o755)
            fake_java = bin_dir / "java"
            fake_java.write_text(
                "#!/bin/sh\nprintf 'openjdk version \\\"11.0.20\\\"\\n' >&2\nexit 0\n",
                encoding="utf-8",
            )
            fake_java.chmod(0o755)
            environment = dict(os.environ)
            environment["PATH"] = f"{bin_dir}{os.pathsep}{environment['PATH']}"
            result = subprocess.run(
                ["bash", str(helper)],
                cwd=root,
                env=environment,
                input="",
                text=True,
                capture_output=True,
                check=False,
            )

            self.assertEqual(2, result.returncode)
            self.assertIn("JDK 17 or newer", result.stderr)
            self.assertNotIn("password", result.stdout.lower())


if __name__ == "__main__":
    unittest.main()
