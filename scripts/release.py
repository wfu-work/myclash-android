#!/usr/bin/env python3
"""Build, sign and verify a local distribution. No upload or publishing."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import struct
import subprocess
import tempfile
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
ABIS = {"arm64-v8a", "x86_64"}
PACKAGE = "com.xiaoxi.myclash"
JAVA_EN = ["-J-Duser.language=en", "-J-Duser.country=US"]
FIELDS = ("STORE_FILE", "STORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD", "CERT_SHA256")


def require(ok, message):
    if not ok:
        raise ValueError(message)


def run(*args, auth=None, capture=False):
    env = {k: v for k, v in os.environ.items() if not k.startswith("MYCLASH_")}
    if auth:
        env.update(STORE_SECRET=auth["STORE_PASSWORD"], KEY_SECRET=auth["KEY_PASSWORD"])
    return subprocess.run(args, env=env, cwd=ROOT, check=True,
                          stdout=subprocess.PIPE if capture else None).stdout


def sdk_path():
    config = ROOT / "local.properties"
    if config.exists():
        for line in config.read_text().splitlines():
            if line.startswith("sdk.dir="):
                return Path(line.split("=", 1)[1])
    return Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])


def normalize(pin):
    pin = pin.replace(":", "").strip().lower()
    require(re.fullmatch("[0-9a-f]{64}", pin), "Expected SHA-256 certificate fingerprint")
    return pin


def signing_source(env):
    # Never mix a partially configured CI environment with a local signing key.
    names = {"MYCLASH_" + field for field in FIELDS}
    if names.intersection(env):
        return env
    default = Path.home() / ".config/myclash-android/signing.properties"
    path = Path(env.get("MYCLASH_SIGNING_FILE", default))
    require(path.is_absolute() and ROOT not in path.resolve().parents,
            "Use an absolute signing configuration path outside the project")
    if not path.exists() and "MYCLASH_SIGNING_FILE" not in env:
        return {}
    values = {}
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        name, separator, value = line.partition("=")
        require(separator and name in names and name not in values,
                f"Invalid signing configuration at line {number}")
        values[name] = value
    return values


def production_config(env):
    cfg = {k: env.get("MYCLASH_" + k, "") for k in FIELDS}
    missing = ["MYCLASH_" + k for k, v in cfg.items() if not v]
    require(not missing, "Missing " + ", ".join(missing))
    cfg["CERT_SHA256"] = normalize(cfg["CERT_SHA256"])
    path = Path(cfg["STORE_FILE"]).expanduser()
    require(path.is_absolute(), "Use an absolute keystore path")
    path = path.resolve()
    require(path.is_file() and ROOT not in path.parents, "Use a keystore outside the project")
    cfg["STORE_FILE"] = str(path)
    require(not cfg["KEY_ALIAS"].startswith("-"), "Invalid key alias")
    return cfg


def signing_config(rehearsal, private):
    if rehearsal:
        secret = secrets.token_hex(32)
        cfg = dict(STORE_FILE=str(private / "temporary.p12"), KEY_ALIAS="rehearsal",
                   STORE_PASSWORD=secret, KEY_PASSWORD=secret)
        run("keytool", "-genkeypair", "-storetype", "PKCS12", "-keystore", cfg["STORE_FILE"],
            "-alias", cfg["KEY_ALIAS"], "-keyalg", "RSA", "-keysize", "3072", "-validity", "30",
            "-dname", "CN=MyClash Rehearsal", "-storepass:env", "STORE_SECRET",
            "-keypass:env", "KEY_SECRET", auth=cfg)
    else:
        cfg = production_config(signing_source(os.environ))
    cert = run("keytool", "-exportcert", "-keystore", cfg["STORE_FILE"], "-alias", cfg["KEY_ALIAS"],
               "-storepass:env", "STORE_SECRET", auth=cfg, capture=True)
    pin = hashlib.sha256(cert).hexdigest()
    if not rehearsal:
        require(cfg["CERT_SHA256"] == pin, "Unexpected signing certificate")
        require(not any(x in cert.lower() for x in (b"android debug", b"myclash rehearsal")),
                "Refusing development certificate")
    cfg["CERT_SHA256"] = pin
    return cfg


def check_libs(path, abis):
    prefix = "base/lib/" if path.suffix == ".aab" else "lib/"
    with ZipFile(path) as z:
        libs = [n for n in z.namelist() if n.startswith(prefix) and n.endswith(".so")]
        require({n[len(prefix):].split("/")[0] for n in libs} == abis, "Wrong native ABIs")
        for abi in abis:
            for lib in ("libmyclash.so", "libmyclash_bridge.so"):
                require(f"{prefix}{abi}/{lib}" in libs, f"Missing {abi}/{lib}")
        for name in libs:
            with z.open(name) as stream:
                header = stream.read(64)
                require(header[:6] == b"\x7fELF\x02\x01", f"Invalid 64-bit ELF {name}")
                offset, = struct.unpack_from("<Q", header, 32)
                size, count = struct.unpack_from("<HH", header, 54)
                stream.seek(offset)
                entries = [stream.read(size) for _ in range(count)]
                loads = [struct.unpack_from("<Q", h, 48)[0] for h in entries if h[:4] == b"\1\0\0\0"]
                require(loads and min(loads) >= 16384, f"ELF alignment below 16 KiB: {name}")


def sign_apk(tools, src, dst, abis, package, cfg, args):
    run(tools/"apksigner", "sign", "--ks", cfg["STORE_FILE"], "--ks-key-alias", cfg["KEY_ALIAS"],
        "--ks-pass", "env:STORE_SECRET", "--key-pass", "env:KEY_SECRET", "--v4-signing-enabled",
        "false", "--out", dst, src, auth=cfg)
    info = run(tools/"apksigner", "verify", "--verbose", "--print-certs", dst, capture=True).decode()
    pins = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([\da-f]+)", info)
    require(pins == [cfg["CERT_SHA256"]], "Unexpected APK signer")
    require(re.search(r"Verified using v[23] scheme .*: true", info), "Missing APK v2/v3 signature")
    run(tools/"zipalign", "-c", "-P", "16", "4", dst)
    meta = run(tools/"aapt", "dump", "badging", dst, capture=True).decode()
    expected = f"package: name='{package}' versionCode='{args.version_code}' versionName='{args.version_name}'"
    require(meta.startswith(expected) and "application-debuggable" not in meta, "Unexpected APK metadata")
    check_libs(dst, abis)
    print(dst.name, "signature, package, version, ABIs and alignment verified")


def sign_bundle(src, dst, cfg):
    flags = ["-keystore", cfg["STORE_FILE"], "-storepass:env", "STORE_SECRET"]
    run("jarsigner", *JAVA_EN, *flags, "-keypass:env", "KEY_SECRET", "-signedjar", dst,
        src, cfg["KEY_ALIAS"], auth=cfg)
    run("jarsigner", *JAVA_EN, "-verify", "-strict", *flags, dst, cfg["KEY_ALIAS"], auth=cfg)
    info = run("keytool", *JAVA_EN, "-printcert", "-jarfile", dst, capture=True).decode()
    match = re.search(r"SHA256:\s*([0-9A-F:]+)", info)
    require(match and normalize(match[1]) == cfg["CERT_SHA256"], "Unexpected AAB signer")
    check_libs(dst, ABIS)
    print(dst.name, "signature, ABIs and alignment verified")


def build(args):
    require(0 < args.version_code <= 2100000000, "Invalid version code")
    require(re.fullmatch(r"[0-9][\w.+-]*", args.version_name), "Invalid version name")
    mode = "rehearsal" if args.rehearsal else "production"
    package = PACKAGE + (".rehearsal" if args.rehearsal else "")
    out = ROOT / "app/build"
    folder = out / "distributions" / mode
    with tempfile.TemporaryDirectory() as private:
        cfg = signing_config(args.rehearsal, Path(private))
        tools = sdk_path() / "build-tools/35.0.1"
        require((tools/"apksigner").is_file(), "Install Android SDK build-tools 35.0.1")
        cmd = ["./gradlew", "--max-workers=2", "--console=plain", "-PmyclashExternalSigning=true",
               "-PmyclashRehearsal=" + str(args.rehearsal).lower(),
               f"-PmyclashVersionCode={args.version_code}", f"-PmyclashVersionName={args.version_name}"]
        run(*cmd, "-PmyclashSplitApks=true", ":app:assembleRelease", ":app:lintRelease", "testDebugUnitTest")
        apk_dir = out / "outputs/apk/release"
        meta = json.loads((apk_dir / "output-metadata.json").read_text())
        require(meta["applicationId"] == package, "Wrong package for signing mode")
        folder.mkdir(exist_ok=True, parents=True)
        with tempfile.TemporaryDirectory(dir=folder) as tmp:
            stage = Path(tmp) / "verified"
            stage.mkdir()
            stem = f"myclash-{mode}-{args.version_name}-{args.version_code}"
            seen = set()
            for entry in meta["elements"]:
                abi = next((f["value"] for f in entry["filters"] if f["filterType"] == "ABI"), "universal")
                require(abi in ABIS | {"universal"} and abi not in seen, "Invalid split metadata")
                seen.add(abi)
                sign_apk(tools, apk_dir / entry["outputFile"], stage/f"{stem}-{abi}.apk",
                         ABIS if abi == "universal" else {abi}, package, cfg, args)
            require(seen == ABIS | {"universal"}, "Incomplete APK set")
            shutil.copyfile(out/"outputs/mapping/release/mapping.txt", stage/"mapping-apk.txt")
            run(*cmd, "-PmyclashSplitApks=false", ":app:bundleRelease")
            sign_bundle(out/"outputs/bundle/release/app-release.aab", stage/f"{stem}.aab", cfg)
            shutil.copyfile(out/"outputs/mapping/release/mapping.txt", stage/"mapping-aab.txt")
            summary = dict(mode=mode, package=package, versionCode=args.version_code,
                           versionName=args.version_name, certificateSha256=cfg["CERT_SHA256"])
            (stage/"release.json").write_text(json.dumps(summary, indent=2) + "\n")
            hashes = [hashlib.sha256(p.read_bytes()).hexdigest() + "  " + p.name for p in sorted(stage.iterdir())]
            (stage/"SHA256SUMS").write_text("\n".join(hashes) + "\n")
            dest = folder / (stem + "-" + secrets.token_hex(4))
            stage.rename(dest)
            print("Verified distribution:", dest)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--rehearsal", action="store_true")
    mode.add_argument("--production", action="store_true")
    parser.add_argument("--version-code", type=int, required=True)
    parser.add_argument("--version-name", required=True)
    try:
        build(parser.parse_args())
    except (ValueError, OSError, subprocess.CalledProcessError) as exc:
        raise SystemExit(f"Release aborted: {exc}")
