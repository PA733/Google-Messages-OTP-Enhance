#!/usr/bin/env python3
"""Archive an explicit list of sources. Do not copy signing material or build outputs."""
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import hashlib

root = Path(__file__).resolve().parents[1]
output = root / "dist"
output.mkdir(exist_ok=True)
plugin = root / "otphelper-plugin"


def collect(project, extra):
    standard = [".gitignore", "build.gradle", "gradle.properties", "gradlew", "gradlew.bat",
                "settings.gradle", "gradle/wrapper", "app/build.gradle", "app/src",
                "README.md", "LICENSE", "NOTICE.md"]
    result = []
    for name in standard + extra:
        item = project / name
        if not item.exists():
            raise FileNotFoundError(item)
        for p in sorted(item.rglob("*")) if item.is_dir() else [item]:
            if p.is_symlink():
                raise ValueError(f"Unexpected symlink: {p.name}")
            if "__pycache__" in p.parts or not p.is_file():
                continue
            if p.suffix in {".p12", ".key", ".pem", ".jks", ".password", ".lineage", ".apk", ".dex"}:
                raise ValueError(f"Unexpected file: {p.name}")
            result.append(p)
    return result


def bundle(name, base, files):
    with ZipFile(output / (name + ".zip"), "w", ZIP_DEFLATED, compresslevel=9) as archive:
        for p in files:
            archive.write(p, name + "/" + p.relative_to(base).as_posix())
    with ZipFile(output / (name + ".zip")) as archive:
        if archive.testzip() is not None:
            raise ValueError("Archive integrity failure")
        print(name, len(archive.namelist()), "files")


standalone = collect(plugin, [".gitattributes"])
combined = collect(root, ["README.en.md", "docs", "tools", "third_party", "Google-Messages-OTP.md", "otp-test-cases.csv"])
bundle("MessagesOTPEnhance-source", root, combined + standalone)
bundle("OTPHelperPlugin-source", plugin, standalone)
filenames = ["MessagesOTPEnhance.apk", "OTPHelperPlugin.apk",
             "MessagesOTPEnhance-source.zip", "OTPHelperPlugin-source.zip"]
with (output / "SHA256SUMS").open("w", encoding="utf-8") as manifest:
    for name in filenames:
        digest = hashlib.sha256((output / name).read_bytes()).hexdigest()
        print(digest, name, sep="  ", file=manifest)
