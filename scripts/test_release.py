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

    def test_local_template_and_environment_precedence(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            store = folder / "test key.p12"
            store.touch()
            file = folder / "signing.properties"
            template = (release.ROOT / "signing.properties.example").read_text(encoding="utf-8")
            file.write_text(template, encoding="utf-8")
            env = {"MYCLASH_SIGNING_FILE": str(file)}
            fields = release.signing_source(env)
            self.assertEqual(set(fields), {"MYCLASH_" + k for k in release.FIELDS})
            with self.assertRaisesRegex(ValueError, "MYCLASH_STORE_PASSWORD"):
                release.production_config(fields)
            fields.update(MYCLASH_STORE_FILE=str(store), MYCLASH_STORE_PASSWORD="a=#b c",
                          MYCLASH_KEY_PASSWORD="key", MYCLASH_CERT_SHA256="AB:" * 31 + "AB")
            file.write_text("".join(f"{k}={v}\n" for k, v in fields.items()), encoding="utf-8")
            cfg = release.production_config(release.signing_source(env))
            self.assertEqual(cfg["STORE_PASSWORD"], "a=#b c")
            self.assertEqual(cfg["CERT_SHA256"], "ab" * 32)
            # A partial CI configuration must never pick up the rest from disk.
            env["MYCLASH_KEY_ALIAS"] = "ci"
            with self.assertRaisesRegex(ValueError, "MYCLASH_STORE_FILE"):
                release.production_config(release.signing_source(env))

    def test_bad_configuration_is_rejected_without_echoing_secrets(self):
        with tempfile.TemporaryDirectory() as tmp:
            file = Path(tmp) / "signing.properties"
            env = {"MYCLASH_SIGNING_FILE": str(file)}
            for data in ["MYCLASH_KEY_PASSWORD=secret\n" * 2, "UNKNOWN=secret", "secret"]:
                file.write_text(data)
                with self.assertRaisesRegex(ValueError, "Invalid signing configuration") as error:
                    release.signing_source(env)
                self.assertNotIn("secret", str(error.exception))
            # A developer's local signing.properties can be a link to the
            # external keystore configuration. Exercise only the test fixture.
            with patch.object(release, "ROOT", file.parent.resolve()):
                for path in ["signing.properties", str(file.resolve())]:
                    with self.assertRaisesRegex(ValueError, "outside the project"):
                        release.signing_source({"MYCLASH_SIGNING_FILE": path})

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
        env = {"MYCLASH_STORE_PASSWORD": "dummy", "MYCLASH_SIGNING_FILE": "/some/config"}
        with patch.dict(release.os.environ, env):
            with patch("release.subprocess.run") as command:
                release.run("./gradlew", ":app:assembleRelease")
                self.assertTrue(env.keys().isdisjoint(command.call_args.kwargs["env"]))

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
