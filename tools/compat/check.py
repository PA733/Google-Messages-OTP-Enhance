#!/usr/bin/env python3
"""Verify local Google Messages APKs and optionally exercise their rule loaders on ART."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
MODULE = "com.ypemc.messagesotpenhance"
MESSAGES = "com.google.android.apps.messaging"
# V3.0 signer on the Pixel's factory and installed copies. Not the Play source stamp.
MESSAGES_CERT = "cc75526d6c0f80ac3b3a84eb44838440dbbe6b124443a7c7d7bd19182ac022c9"


def run(*cmd):
    return subprocess.run(cmd, check=True, stdout=subprocess.PIPE, text=True,
                          encoding="utf-8", errors="replace").stdout.strip()


def verify(tools, path, expected):
    with path.open("rb") as f:
        digest = hashlib.file_digest(f, "sha256").hexdigest()
    # The v3.2 hybrid signature requires a Java runtime with ML-DSA support.
    jdk = os.getenv("SIGNING_JAVA_HOME") or next((Path.home() / ".jdks").glob("*25*"),
                                                 os.getenv("JAVA_HOME"))
    java = Path(jdk) / "bin/java" if jdk else "java"
    certs = run(java, "--enable-native-access=ALL-UNNAMED", "-jar", tools / "lib/apksigner.jar",
                "verify", "--verbose", "--print-certs", path)
    if expected == MESSAGES:
        v3 = re.findall(r"^V3\.0 Signer: (?:\([^\n]*?\) )?certificate SHA-256 digest: ([\da-f]{64})$",
                        certs, re.MULTILINE)
        if v3 != [MESSAGES_CERT] or "Number of signers: 1" not in certs.splitlines():
            raise ValueError(f"{path}: unexpected Google Messages signing certificate")
    package = run(tools / "aapt2", "dump", "badging", path).partition("\n")[0]
    if not package.startswith(f"package: name='{expected}' ") or " split=" in package:
        raise ValueError(f"{path}: expected a base APK for {expected}")
    print(path.name, package.split(" platformBuildVersion")[0], digest, flush=True)
    return digest


def build_probe(sdk, tools, work):
    # Use the release outputs as compile-only dependencies. Runtime classes come from the APK.
    classes = ROOT / "app/build/intermediates/javac/release/compileReleaseJavaWithJavac/classes"
    if not (classes / MODULE.replace(".", "/") / "GrammarLocator.class").is_file():
        raise ValueError("Build :app:assembleRelease from the same source before running the probe")
    android = sdk / "platforms/android-37/android.jar"
    out = work / "classes"
    out.mkdir()
    run("javac", "--release", "17", "-encoding", "UTF-8", "-cp",
        os.pathsep.join(map(str, (classes, android))), "-d", out, HERE / "CheckGrammar.java")
    run(tools / "d8", "--lib", android, "--classpath", classes, "--min-api", "32",
        "--output", work, *out.rglob("*.class"))


def probe(serial, work, module, module_digest, samples):
    def adb(*args):
        return run("adb", "-s", serial, *args)

    if int(adb("shell", "getprop", "ro.build.version.sdk")) < 32:
        raise ValueError("The module requires Android API 32 or later")
    abi = adb("shell", "getprop", "ro.product.cpu.abi")
    if abi not in {"arm64-v8a", "armeabi-v7a", "x86_64", "x86"}:
        raise ValueError(f"Unknown ABI: {abi}")
    with zipfile.ZipFile(module) as archive:
        (work / "libdexkit.so").write_bytes(archive.read(f"lib/{abi}/libdexkit.so"))

    remote = adb("shell", "mktemp -d /data/local/tmp/otpgrammar-XXXXXX")
    if not re.fullmatch(r"/data/local/tmp/otpgrammar-[A-Za-z0-9]{6}", remote):
        raise ValueError("Unexpected temporary directory")

    def push(local, name, digest=None):
        target = f"{remote}/{name}"
        adb("push", local, target)
        adb("shell", f"chmod 400 {target}")
        if digest and adb("shell", f"sha256sum {target}").split()[0] != digest:
            raise ValueError(f"{target}: digest changed after verification")

    try:
        push(module, "module.apk", module_digest)
        push(work / "libdexkit.so", "libdexkit.so")
        push(work / "classes.dex", "probe.dex")
        loader = (f"LD_LIBRARY_PATH={remote} CLASSPATH={remote}/probe.dex:{remote}/module.apk "
                  f"app_process /system/bin {MODULE}.CheckGrammar {remote}")
        # One isolated runtime and one sample at a time, even for a large archive.
        for i, (path, digest) in enumerate(samples):
            print(f"Checking {path.name}", flush=True)
            name = f"sample{i}.apk"
            push(path, name, digest)
            print(adb("shell", f"{loader} {remote}/{name}"), flush=True)
            adb("shell", f"rm {remote}/{name}")
    finally:
        print(f"Cleaning up {remote}", flush=True)
        adb("shell", f"rm -r {remote}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group(required=True)
    action.add_argument("--verify-only", action="store_true", help="Local verification, no ADB")
    action.add_argument("-s", "--serial", help="Single explicit ADB serial")
    parser.add_argument("--module", type=Path, help="Your own signed MessagesOTPEnhance.apk")
    parser.add_argument("samples", nargs="+", type=Path, metavar="MESSAGES.apk")
    args = parser.parse_args()
    if not args.verify_only and not args.serial.strip():
        parser.error("Specify a device serial")
    sdk = Path(os.environ["ANDROID_HOME"])
    tools = sdk / "build-tools/37.0.0"
    samples = [(p.resolve(), verify(tools, p.resolve(), MESSAGES)) for p in args.samples]
    if args.verify_only and not args.module:
        return
    with tempfile.TemporaryDirectory(prefix="otpgrammar-") as temp:
        work = Path(temp)
        # Verify, extract DexKit and upload exactly the same local copy.
        module = work / "MessagesOTPEnhance.apk"
        shutil.copyfile(args.module or ROOT / "dist/MessagesOTPEnhance.apk", module)
        digest = verify(tools, module, MODULE)
        build_probe(sdk, tools, work)
        if not args.verify_only:
            probe(args.serial, work, module, digest, samples)


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, signal.default_int_handler)
    try:
        main()
    except (OSError, ValueError, KeyError, zipfile.BadZipFile, subprocess.CalledProcessError) as exc:
        sys.exit(f"Check failed: {exc}")
