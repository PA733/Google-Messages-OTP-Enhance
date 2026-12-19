#!/usr/bin/env python3
"""Exercise the module and the installed ASI model on synthetic inputs in a separate ART VM."""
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
                'com.google.android.apps.messaging', 'system']:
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
        HERE / 'CheckAsi.java', HERE / 'CheckPcc.java')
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


def check(work, serial):
    def adb(*args):
        return run('adb', '-s', serial, *args)

    if adb('shell', 'getprop ro.build.version.sdk') != '37':
        raise ValueError('The checked ASI build requires Android 17')
    package = adb('shell', 'pm path com.google.android.as')
    if not re.fullmatch(r'package:/[A-Za-z0-9~._/+=-]+/base\.apk', package):
        raise ValueError('Unexpected ASI base APK path')
    apk = shlex.quote(package.removeprefix('package:'))
    if adb('shell', f'sha256sum {apk}').split()[0] != ASI_DIGEST:
        raise ValueError('Unverified ASI APK. Review its bindings before loading.')
    jni = work / 'libtextclassifier3_jni_aiai.so'
    jni.write_bytes(subprocess.check_output(
        ['adb', '-s', serial, 'exec-out', f'unzip -p {apk} lib/arm64-v8a/{jni.name}']))
    if digest(jni) != JNI_DIGEST:
        raise ValueError('Unexpected ASI native library')
    directory = adb('shell', 'mktemp -d /data/local/tmp/asi-languages-XXXXXX')
    if not re.fullmatch(r'/data/local/tmp/asi-languages-[A-Za-z0-9]{6}', directory):
        raise ValueError('Unexpected scratch directory')
    try:
        for name in ['module.apk', 'classes.dex', 'libdexkit.so', 'libotphook.so', jni.name,
                     'cases.tsv', 'profile.txt', 'languages.tsv']:
            file = work / name
            dst = f'{directory}/{name}'
            adb('push', file, dst)
            if adb('shell', f'chmod 400 {dst} && sha256sum {dst}').split()[0] != digest(file):
                raise ValueError('Scratch file check failed')
        cmd = (f'LD_LIBRARY_PATH={directory} CLASSPATH={directory}/classes.dex:{directory}/module.apk:{apk} '
               f'app_process /system/bin {APP}.CheckAsi {directory}')
        subprocess.run(['adb', '-s', serial, 'shell', cmd], check=True, timeout=80)
        hook_cmd = (f'LD_LIBRARY_PATH={directory} CLASSPATH={directory}/classes.dex:{directory}/module.apk '
                    f'app_process /system/bin {APP}.CheckPcc')
        subprocess.run(['adb', '-s', serial, 'shell', hook_cmd], check=True, timeout=40)
    finally:
        adb('shell', f'rm -r {directory}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('-s', '--serial', required=True, help='ADB test device serial')
    parser.add_argument('--release', action='store_true', help='Test the unsigned release build')
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix='asi-languages-') as tmp:
        work = Path(tmp)
        build(work, args.release)
        fixtures(work)
        check(work, args.serial)


if __name__ == '__main__':
    signal.signal(signal.SIGTERM, signal.default_int_handler)
    try:
        main()
    except (OSError, ValueError, KeyError, zipfile.BadZipFile, subprocess.SubprocessError) as error:
        sys.exit(f'Check failed: {error}')
