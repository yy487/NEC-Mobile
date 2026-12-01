"""Build the Kotlin/Compose application and matching native cores through Gradle."""
import argparse
from pathlib import Path
import os
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser()
parser.add_argument('--jdk', type=Path)
parser.add_argument('--cmake', default='cmake')
parser.add_argument('--sdk', type=Path, default=ROOT / '.cache/android-sdk')
parser.add_argument('--gradle-arg', action='append', default=[])
parser.add_argument('--bundle-dos', action='store_true', help='Include optional local DOS assets')
parser.add_argument('--dos-assets', type=Path, default=ROOT / '.cache/private-dos-0.26.6-assets')
parser.add_argument('--bundle-bios', action='store_true', help='Include local PC-98 BIOS and N88-BASIC ROM')
parser.add_argument('--bios-assets', type=Path, default=ROOT / '.cache/private-bios-assets')
args = parser.parse_args()
environment = os.environ.copy()
if args.jdk:
    environment['JAVA_HOME'] = str(args.jdk.resolve())
    environment['PATH'] = str(args.jdk.resolve() / 'bin') + os.pathsep + environment.get('PATH', '')
environment['ANDROID_HOME'] = str(args.sdk.resolve())
environment['ANDROID_SDK_ROOT'] = str(args.sdk.resolve())
key = ROOT / '.cache/signing/development.jks'
if not key.is_file():
    raise SystemExit('Signing key missing: restore .cache/signing/development.jks before building an update.')
wrapper = ROOT / ('gradlew.bat' if os.name == 'nt' else 'gradlew')
dos_arguments = []
if args.bundle_dos:
    if not (args.dos_assets / 'dos').is_dir():
        raise SystemExit('Local DOS asset directory is missing: ' + str(args.dos_assets / 'dos'))
    dos_arguments = ['-Pnec.dosAssets=' + args.dos_assets.resolve().as_posix()]
if args.bundle_bios:
    if not (args.bios_assets / 'firmware/pc98/bios.rom').is_file():
        raise SystemExit('Local PC-98 BIOS asset is missing: ' + str(args.bios_assets))
    dos_arguments.append('-Pnec.biosAssets=' + args.bios_assets.resolve().as_posix())
subprocess.run([str(wrapper), 'assembleRelease', '-Pnec.cmake=' + args.cmake,
                '-Pnec.sdk=' + args.sdk.resolve().as_posix(), '--no-daemon', *dos_arguments, *args.gradle_arg],
               cwd=ROOT, env=environment, check=True)
version = dict(line.split('=', 1) for line in (ROOT / 'version.properties').read_text(encoding='utf-8').splitlines() if '=' in line)['versionName']
release = ROOT / 'release'
release.mkdir(exist_ok=True)
target = release / f'NEC-Mobile-{version}{"-builtin-dos" if args.bundle_dos else ""}{"-builtin-bios" if args.bundle_bios else ""}-arm64.apk'
temporary = target.with_suffix('.apk.pending')
shutil.copy2(ROOT / 'app/build/outputs/apk/release/app-release.apk', temporary)
os.replace(temporary, target)
print('APK: ' + str(target))
print('Bytes: ' + str(target.stat().st_size))
