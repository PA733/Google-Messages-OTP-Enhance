#!/usr/bin/env python3
"""Sign only the two release artifacts using the existing Android hybrid identities."""
import getpass
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
HOME = Path.home()
SDK = Path(os.getenv("ANDROID_HOME", HOME / "Android/Sdk")) / "build-tools/37.0.0"
JDK = Path(os.getenv("SIGNING_JAVA_HOME", next((HOME / ".jdks").glob("*25*"), Path(os.getenv("JAVA_HOME", "/usr")))))
KEYS = HOME / ".android/keystores"
BASE = Path(os.getenv("KEYGUARD_BASE_KEYSTORE", KEYS / "keyguard-shortcuts.p12"))
ALIAS = os.getenv("KEYGUARD_BASE_ALIAS", "keyguard-shortcuts")
KEYDIR = Path(os.getenv("KEYGUARD_HYBRID_DIR", KEYS / "keyguard-shortcuts-hybrid"))
PAIR = KEYDIR / "hybrid.p12"
CLI = [JDK / "bin/java", "--enable-native-access=ALL-UNNAMED", "-jar", SDK / "lib/apksigner.jar"]
DEST = ROOT / "dist"
PKG = "com.ypemc.messagesotpenhance"
ARTIFACTS = [(ROOT, PKG, "MessagesOTPEnhance.apk"),
             (ROOT / "otphelper-plugin", PKG + ".otphelper", "OTPHelperPlugin.apk")]


def check_key(keystore, alias, password):
    command = [JDK / "bin/keytool", "-list", "-keystore", keystore, "-alias", alias,
               "-storepass:env", "APK_SIGNING_SECRET"]
    return subprocess.run(command, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                          stderr=subprocess.DEVNULL, env=dict(os.environ, APK_SIGNING_SECRET=password)).returncode == 0


def identity(ks, alias):
    return ["--ks", ks, "--ks-key-alias", alias, "--ks-pass", "env:APK_SIGNING_SECRET"]


def preflight(file, package):
    if not file.exists():
        raise ValueError(f"Missing release build for {package}")
    text = subprocess.check_output([SDK / "aapt2", "dump", "badging", file], text=True)
    if (not text.startswith(f"package: name='{package}' ") or "minSdkVersion:'32'" not in text
            or "targetSdkVersion:'37'" not in text or "compileSdkVersion='37'" not in text):
        raise ValueError(f"Unexpected package or SDK range for {package}")
    if package == PKG and "application-label:'Messages OTP Enhance'" not in text.splitlines():
        raise ValueError("Unexpected module label")
    subprocess.run([SDK / "zipalign", "-c", "-P", "16", "4", file], check=True)


def verify(apk):
    def report(lo, hi):
        return subprocess.check_output([*CLI, "verify", "--min-sdk-version", str(lo),
                                        "--max-sdk-version", str(hi), "--verbose", "--print-certs", apk],
                                       text=True).splitlines()
    legacy = report(32, 36)
    hybrid = report(37, 37)
    for version, rows in (("v3", legacy), ("v3", hybrid), ("v3.2", hybrid)):
        if f"Verified using {version} scheme (APK Signature Scheme {version}): true" not in rows:
            raise ValueError("Signature verification failed: " + version)
    for role in ("classical", "pqc"):
        lineage = subprocess.check_output([*CLI, "lineage", "--in", KEYDIR / (role + ".lineage"),
                                            "--print-certs"], text=True)
        expected = [line.split(": ")[-1] for line in lineage.splitlines()
                    if line.startswith("Signer #1 in lineage certificate SHA-256 digest: ")]
        if len(expected) != 1 or "V3.0 Signer: certificate SHA-256 digest: " + expected[0] not in hybrid:
            raise ValueError("Signing identity and lineage do not agree")
    print(f"{apk.name}  API 32–36 v3 ✓   API 37 v3.2 ✓   SHA-256 {hashlib.sha256(apk.read_bytes()).hexdigest()}")


def sign(password):
    args = [*CLI, "sign", "--hybrid-min-sdk-version", "37", "--v4-signing-enabled", "false",
            *identity(BASE, ALIAS)]
    for role in ("classical", "pqc"):
        args.extend(["--next-signer", *identity(PAIR, role), "--hybrid-signer-role", role,
                     "--signer-lineage", KEYDIR / (role + ".lineage")])
    DEST.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=DEST) as temporary:
        for directory, package, name in ARTIFACTS:
            source = directory / "app/build/outputs/apk/release/app-release-unsigned.apk"
            local = Path(temporary) / "input.apk"
            shutil.copyfile(source, local)
            preflight(local, package)
            signed = Path(temporary) / name
            subprocess.run([*args, "--out", signed, local], check=True,
                           stdin=subprocess.DEVNULL, env=dict(os.environ, APK_SIGNING_SECRET=password))
            verify(signed)
        for _, _, name in ARTIFACTS:
            (Path(temporary) / name).replace(DEST / name)


def main():
    os.umask(0o077)
    if sys.argv[1:] == ["--verify"]:
        for _, _, name in ARTIFACTS:
            verify(DEST / name)
        return
    wait = sys.argv[1:] == ["--interactive-wait"]
    if not wait and len(sys.argv) != 1:
        raise SystemExit("Usage: hybrid_sign.py [--verify|--interactive-wait]")
    if not sys.stdin.isatty():
        raise SystemExit("An interactive terminal is required.")
    print("Messages OTP Enhance + OTPHelper  ·  Android 17 hybrid signing")
    print("仅签名本地两个发行包。口令不回显，不写入文件。")
    if wait:
        print("验证成功后可按 Ctrl+B 再按 D 离开。无需在此执行其他命令。")
    for path in (BASE, PAIR, JDK / "bin/keytool", SDK / "lib/apksigner.jar"):
        if not path.is_file():
            raise SystemExit(f"Missing signing input {path}")
    while True:
        password = getpass.getpass("Keystore password / 签名口令：")
        if not password:
            return
        if all(check_key(ks, alias, password) for ks, alias in
               ((BASE, ALIAS), (PAIR, "classical"), (PAIR, "pqc"))):
            break
        print("无法打开签名库。请确认口令和所选密钥配置。空行退出。")
    if wait:
        print("两份密钥库已验证，可以按 Ctrl+B 再按 D 离开。")
        input("Waiting for release artifacts · 等待 Codex 完成构建 > ")
    sign(password)


if __name__ == "__main__":
    main()
