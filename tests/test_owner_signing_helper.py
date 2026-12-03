import os
import subprocess
import tempfile
import unittest
from pathlib import Path


REPO = Path(__file__).resolve().parents[1]
HELPER = REPO / "scripts" / "build-owner-debug.sh"


class OwnerSigningHelperTests(unittest.TestCase):
    def test_relative_keystore_path_is_normalized_and_passwords_are_hidden(self):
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
            fake_java.write_text("#!/bin/sh\nexit 0\n", encoding="utf-8")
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
            environment["EXPECTED_KEY"] = str(keystore.resolve())
            result = subprocess.run(
                ["bash", str(helper)],
                cwd=work,
                env=environment,
                input="keys/owner key.jks\nstore-secret\nowner-alias\nkey-secret\n",
                text=True,
                capture_output=True,
                check=False,
            )

            self.assertEqual(0, result.returncode, result.stderr)
            self.assertIn("FAKE_GRADLE_OK", result.stdout)
            self.assertNotIn("store-secret", result.stdout)
            self.assertNotIn("key-secret", result.stdout)


if __name__ == "__main__":
    unittest.main()
