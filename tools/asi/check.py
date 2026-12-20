#!/usr/bin/env python3
"""Check ASI bindings or run synthetic ASI/ExtServices regressions in a separate ART VM."""
import argparse
import csv
import hashlib
import os
from pathlib import Path
import re
import shlex
import shutil
import signal
import subprocess
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
APP = 'com.ypemc.messagesotpenhance'
ASI_DIGEST = '5e85da2d238adfe4eabb7d00db6a6fb16978b6783554681cc88bfa8e817e3716'
JNI_DIGEST = 'cfc0f1ac2db53ae1ca8cbe0529bc31781fe106eea705b2c1ca73284087f740a9'
API_DIGEST = 'a515dd7a53cd7a47c05e101dff77d61acb3091a97b20a885b9ea3494412db985'
# Test fixtures depend on private platform types. Production detects capabilities instead.
EXT_FIXTURES = {
    'android.ext.services': (
        '656cd326abdb45462e00b68abe1e4c5fa66c1f608d4468151d1803e36e5404cf',
        '87aa3e50fa6644d4bf0ea32e059af99716edbebefff6dcc61b5071ef05cfc674'),
    'com.google.android.ext.services': (
        '9a5733ef834d8d8612be65f07f38f6b6dcabe174b4df2aa4790a178c3d2663ab',
        '3ff97afc9f98e4af7db13733036dac3ab414e24dd5467203c2f4a02cb4f61adf'),
}


def run(*cmd):
    return subprocess.check_output(cmd, text=True).strip()


def digest(file):
    with file.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def build(work, release):
    sdk = Path(os.environ['ANDROID_HOME'])
    android = sdk / 'platforms/android-37/android.jar'
    tools = sdk / 'build-tools/37.0.0'
    module = work / 'module.apk'
    variant = 'release' if release else 'debug'
    filename = 'app-release-unsigned.apk' if release else 'app-debug.apk'
    shutil.copyfile(ROOT / 'app/build/outputs/apk' / variant / filename, module)
    if not run(tools / 'aapt2', 'dump', 'badging', module).startswith(f"package: name='{APP}' "):
        raise ValueError('Unexpected module package')
    with zipfile.ZipFile(module) as z:
        if z.read('META-INF/xposed/scope.list').decode().splitlines() != [
                'com.google.android.apps.messaging', 'system', 'android.ext.services',
                'com.google.android.ext.services', 'com.google.android.as']:
            raise ValueError('Unexpected module scope')
        (work / 'libdexkit.so').write_bytes(z.read('lib/arm64-v8a/libdexkit.so'))
        (work / 'libotphook.so').write_bytes(z.read('lib/arm64-v8a/libotphook.so'))
    cache = Path(os.getenv('GRADLE_USER_HOME', Path.home() / '.gradle'))
    aar = cache / 'caches/modules-2/files-2.1/io.github.libxposed/api/102.0.0'
    api = work / 'api.jar'
    for item in aar.glob('*/api-102.0.0.aar'):
        with zipfile.ZipFile(item) as z:
            api.write_bytes(z.read('classes.jar'))
        if digest(api) == API_DIGEST:
            break
    else:
        raise ValueError('Build the module first. Missing matching API 102 artifact.')
    cp = (ROOT / 'app/build/intermediates/javac' / variant
          / f'compile{variant.capitalize()}JavaWithJavac/classes')
    classes = work / 'classes'
    classes.mkdir()
    run('javac', '--release', '17', '-encoding', 'UTF-8', '-cp',
        os.pathsep.join(map(str, (android, cp, api))), '-d', classes,
        HERE / 'CheckAsi.java', HERE / 'CheckPcc.java', HERE / 'CheckExt.java')
    run(tools / 'd8', '--lib', android, '--min-api', '32', '--classpath', cp,
        '--output', work, api, *classes.rglob('*.class'))
    print(variant, 'module SHA-256', digest(module), flush=True)


def fixtures(work):
    # Only version-controlled fictitious templates. No user-supplied SMS input.
    with (ROOT / 'docs/asi-template-results.csv').open(encoding='utf-8-sig') as source:
        rows = list(csv.reader(source))[1:]
    if len(rows) != 35 or len({row[0] for row in rows}) != len(rows):
        raise ValueError('Recheck the template corpus before changing the baseline')
    with (work / 'cases.tsv').open('w', encoding='utf-8') as out:
        for template, kind, lang, size, *_ in rows:
            if (template.count('N') != 1 or kind not in {'验证码', '订单号'} or size != '6'
                    or any(c in template for c in '\t\n\r')):
                raise ValueError('Unexpected template')
            print(lang, 'positive' if kind == '验证码' else 'negative', template, sep='\t', file=out)
    shutil.copyfile(ROOT / 'otphelper-plugin/app/src/main/res/raw/otphelper.txt', work / 'profile.txt')
    shutil.copyfile(ROOT / 'app/src/test/resources/languages.tsv', work / 'languages.tsv')


def asi_apk(adb, scan_only):
    if scan_only:
        # Query the base APK alone. Factory builds can have a product-specific file name.
        flag = '--factory-only ' if scan_only == 'factory' else ''
        packages = adb('shell', f'pm list packages -f {flag}com.google.android.as')
        suffix = '=com.google.android.as'
        paths = [line.removesuffix(suffix) for line in packages.splitlines() if line.endswith(suffix)]
        if len(paths) != 1 or not re.fullmatch(r'package:/[A-Za-z0-9~._/+=-]+\.apk', paths[0]):
            raise ValueError(f'Expected one {scan_only} ASI base APK')
        return shlex.quote(paths[0].removeprefix('package:'))
    package = adb('shell', 'pm path com.google.android.as')
    if not re.fullmatch(r'package:/[A-Za-z0-9~._/+=-]+/base\.apk', package):
        raise ValueError('Unexpected ASI base APK path')
    return shlex.quote(package.removeprefix('package:'))


def check(work, serial, scan_only=None, ext=False):
    def adb(*args):
        return run('adb', '-s', serial, *args)

    sdk = int(adb('shell', 'getprop ro.build.version.sdk'))
    if not 32 <= sdk <= 37:
        raise ValueError('The notification adapters support API 32–37')
    assistant = ''
    if not scan_only and not ext and sdk < 37:
        assistant = adb('shell', 'cmd notification get_approved_assistant 0').partition('/')[0]
        ext = assistant in EXT_FIXTURES
    test = 'CheckAsi'
    owner = ''
    apk_digest, jni_digest = ASI_DIGEST, JNI_DIGEST
    jni = work / 'libtextclassifier3_jni_aiai.so'
    if ext:
        test = 'CheckExt'
        jni = work / 'libtextclassifier.so'
        for name, hashes in EXT_FIXTURES.items():
            if assistant and name != assistant:
                continue
            paths = adb('shell', f'pm list packages -f -s {name}').splitlines()
            suffix = '=' + name
            matches = [s.removeprefix('package:').removesuffix(suffix) for s in paths
                       if s.startswith('package:') and s.endswith(suffix)]
            if len(matches) == 1 and re.fullmatch(r'/[A-Za-z0-9~._/+=@-]+\.apk', matches[0]):
                owner, apk = name, shlex.quote(matches[0])
                apk_digest, jni_digest = hashes
                break
        else:
            raise ValueError('No ExtServices system package found')
    else:
        apk = asi_apk(adb, scan_only)
    files = ['module.apk', 'classes.dex', 'libdexkit.so']
    if not scan_only:
        # Only execute versions reviewed for the synthetic fixtures.
        if adb('shell', f'sha256sum {apk}').split()[0] != apk_digest:
            raise ValueError(f'Unexpected APK for {test} fixtures')
        jni.write_bytes(subprocess.check_output(
            ['adb', '-s', serial, 'exec-out', f'unzip -p {apk} lib/arm64-v8a/{jni.name}']))
        if digest(jni) != jni_digest:
            raise ValueError(f'Unexpected native library for {test}')
        files.extend(['libotphook.so', jni.name, 'cases.tsv', 'profile.txt', 'languages.tsv'])
    directory = adb('shell', 'mktemp -d /data/local/tmp/asi-languages-XXXXXX')
    if not re.fullmatch(r'/data/local/tmp/asi-languages-[A-Za-z0-9]{6}', directory):
        raise ValueError('Unexpected scratch directory')
    try:
        for name in files:
            file = work / name
            dst = f'{directory}/{name}'
            adb('push', file, dst)
            if adb('shell', f'chmod 400 {dst} && sha256sum {dst}').split()[0] != digest(file):
                raise ValueError('Scratch file check failed')
        loader = f'LD_LIBRARY_PATH={directory} CLASSPATH={directory}/classes.dex:{directory}/module.apk'
        if scan_only:
            # ASI is a data file here. Keep its code and native library out of the test VM.
            cmd = f'{loader} app_process /system/bin {APP}.CheckAsi --scan-only {apk}'
            subprocess.run(['adb', '-s', serial, 'shell', cmd], check=True, timeout=80)
            return
        cmd = f'{loader}:{apk} app_process /system/bin {APP}.{test} {directory} {owner}'
        subprocess.run(['adb', '-s', serial, 'shell', cmd], check=True, timeout=80)
        hook_cmd = f'{loader} app_process /system/bin {APP}.CheckPcc'
        subprocess.run(['adb', '-s', serial, 'shell', hook_cmd], check=True, timeout=40)
    finally:
        adb('shell', f'rm -r {directory}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('-s', '--serial', required=True, help='ADB test device serial')
    parser.add_argument('--release', action='store_true', help='Test the unsigned release build')
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--scan-only', nargs='?', const='installed', choices=('installed', 'factory'),
                      help='Check the installed or factory APK with DexKit without running ASI code')
    mode.add_argument('--ext', action='store_true',
                      help='Exercise the ExtServices assistant adapter with synthetic requests')
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix='asi-languages-') as tmp:
        work = Path(tmp)
        build(work, args.release)
        if not args.scan_only:
            fixtures(work)
        check(work, args.serial, args.scan_only, args.ext)


if __name__ == '__main__':
    signal.signal(signal.SIGTERM, signal.default_int_handler)
    try:
        main()
    except (OSError, ValueError, KeyError, zipfile.BadZipFile, subprocess.SubprocessError) as error:
        sys.exit(f'Check failed: {error}')
