from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import release
import verify_device


class SigningTests(unittest.TestCase):
    def test_missing_credentials_fail_before_build(self):
        with self.assertRaisesRegex(ValueError, "MYCLASH_STORE_FILE"):
            release.production_config({})

    def test_pin_format(self):
        self.assertEqual("aa" * 32, release.normalize(":".join(["AA"] * 32)))
        for pin in ["", "xx" * 32, "a" * 65]:
            with self.assertRaises(ValueError):
                release.normalize(pin)

    def test_wrong_pin_and_development_certs_rejected(self):
        with tempfile.NamedTemporaryFile() as f:
            for cert in [b"unknown", b"Android Debug", b"MyClash Rehearsal"]:
                pin = release.hashlib.sha256(cert).hexdigest() if cert != b"unknown" else "0" * 64
                env = dict(MYCLASH_STORE_FILE=f.name, MYCLASH_STORE_PASSWORD="store",
                           MYCLASH_KEY_ALIAS="alias", MYCLASH_KEY_PASSWORD="key", MYCLASH_CERT_SHA256=pin)
                with patch.dict(release.os.environ, env), patch.object(release, "run", return_value=cert):
                    with self.assertRaisesRegex(ValueError, "certificate"):
                        release.signing_config(False, None)

    def test_secrets_are_not_sent_to_gradle(self):
        with patch.dict(release.os.environ, {"MYCLASH_STORE_PASSWORD": "dummy"}):
            with patch("release.subprocess.run") as command:
                release.run("./gradlew", ":app:assembleRelease")
                self.assertNotIn("MYCLASH_STORE_PASSWORD", command.call_args.kwargs["env"])

    def test_incomplete_split_fails(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "test.apk"
            with ZipFile(path, "w") as archive:
                archive.writestr("lib/arm64-v8a/libmyclash.so", b"")
            with self.assertRaisesRegex(ValueError, "bridge"):
                release.check_libs(path, {"arm64-v8a"})
            with self.assertRaisesRegex(ValueError, "ABIs"):
                release.check_libs(path, release.ABIS)


class DeviceTests(unittest.TestCase):
    def test_skipped_tests_do_not_count_as_success(self):
        log = "INSTRUMENTATION_STATUS_CODE: 1\nINSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)\nINSTRUMENTATION_CODE: -1"
        verify_device.verify_log(log, 1)
        for data in [log.replace("CODE: 0", "CODE: -4"), log + "\nFAILURES", log.replace("CODE: -1", "CODE: 0")]:
            with self.assertRaises(ValueError):
                verify_device.verify_log(data, 1)
        with self.assertRaises(ValueError):
            verify_device.verify_log(log, 2)

    def test_restore_only_known_values(self):
        self.assertEqual("default", verify_device.vpn_mode("No operations."))
        self.assertEqual("allow", verify_device.vpn_mode("ACTIVATE_VPN: allow; time=1s"))
        self.assertEqual("disable", verify_device.radio("0"))
        with self.assertRaises(ValueError):
            verify_device.radio("null")
        with self.assertRaises(ValueError):
            verify_device.vpn_mode("Unknown response")


if __name__ == "__main__":
    unittest.main()
