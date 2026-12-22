"""Copy distributable resources and the shared option schema into an iOS app."""
from pathlib import Path
import argparse
import plistlib
import platform
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser()
parser.add_argument('--app', type=Path, required=True)
parser.add_argument('--fixtures',action='store_true')
args = parser.parse_args()
app = args.app.resolve()
resources = app / 'AppResources'
shutil.copytree(ROOT / 'app/src/main/assets', resources, dirs_exist_ok=True)
if args.fixtures:
    subprocess.run(['python3',str(ROOT/'scripts/smoke_ios.py'),'--fixtures',str(resources/'ImportUI')],check=True)
(resources / 'updates').mkdir(exist_ok=True)
shutil.copy2(ROOT / 'CHANGELOG.md', resources / 'updates/changelog.md')
classes = ROOT / 'work/ios-options'
classes.mkdir(parents=True, exist_ok=True)
subprocess.run(['javac', '-encoding', 'UTF-8', '-d', str(classes), str(ROOT / 'app/src/main/java/org/necmobile/MachineOptions.java'), str(ROOT / 'app/src/main/java/org/necmobile/InputPresets.java'),
                str(ROOT / 'ios/Tools/ExportOptions.java'), str(ROOT / 'ios/Tools/MuseumMesh.java')], check=True)
subprocess.run(['java','-cp',str(classes),'org.necmobile.MuseumMesh',str(resources / 'museum')],check=True)
shutil.copy2(ROOT / 'ios/Resources/desktop_coast.webp', resources / 'museum/desktop_coast.webp')
subprocess.run(['java', '-cp', str(classes), 'org.necmobile.ExportOptions', str(resources / 'machine-options.json')], check=True)
mac_sdk = subprocess.check_output(['xcrun', '--sdk', 'macosx', '--show-sdk-path'], text=True).strip()
subprocess.run(['xcrun', '--sdk', 'macosx', 'swift', '-sdk', mac_sdk, '-target', platform.machine() + '-apple-macosx13.0',
                str(ROOT / 'ios/Tools/AppIcon.swift'), str(app)], check=True)
version = dict(line.split('=', 1) for line in (ROOT / 'version.properties').read_text(encoding='utf-8').splitlines() if '=' in line)
plist = app / 'Info.plist'
with plist.open('rb') as source: info = plistlib.load(source)
info['CFBundleShortVersionString'] = version['versionName']
info['CFBundleVersion'] = version['versionCode']
info['CFBundleIcons'] = {'CFBundlePrimaryIcon': {'CFBundleIconFiles': ['AppIcon60'], 'UIPrerenderedIcon': False}}
info['CFBundleIcons~ipad'] = {'CFBundlePrimaryIcon': {'CFBundleIconFiles': ['AppIcon60', 'AppIcon76', 'AppIcon83.5'], 'UIPrerenderedIcon': False}}
with plist.open('wb') as output: plistlib.dump(info, output)
