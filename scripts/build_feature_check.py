"""Build the small, separately installed Android feature-check instrumentation."""
from pathlib import Path
import os
import subprocess
import argparse
import shutil

parser=argparse.ArgumentParser()
parser.add_argument('--jdk',type=Path)
parser.add_argument('--sdk',type=Path)
parser.add_argument('--offline',action='store_true')
parser.add_argument('--compiled',action='store_true',help='Reuse the release classes from a just completed assembleRelease')
args=parser.parse_args()

root=Path(__file__).resolve().parents[1]
sdk=(args.sdk or root/'.cache/android-sdk').resolve()
tools=sdk/'build-tools/36.0.0'
android=sdk/'platforms/android-36-ext19/android.jar'
jdk=(args.jdk or Path(shutil.which('javac') or '').resolve().parent.parent)/'bin'
work=root/'work/instrumentation'
work.mkdir(parents=True,exist_ok=True)
classes=work/'classes'
env = os.environ.copy()
env.update(JAVA_HOME=str(jdk.parent), ANDROID_HOME=str(sdk), ANDROID_SDK_ROOT=str(sdk))
if not args.compiled:
    subprocess.run([str(root/'gradlew.bat'), ':app:compileReleaseJavaWithJavac', '--no-daemon',
                '-Pnec.sdk='+sdk.as_posix(), *(['--offline'] if args.offline else [])],
               cwd=root, env=env, check=True)
app_classes=root/'app/build/intermediates/javac/release/compileReleaseJavaWithJavac/classes'
if not (app_classes/'org/necmobile/Native.class').is_file():
    raise SystemExit('Missing release classes from Gradle')
def run(*args): subprocess.run([str(x) for x in args],cwd=root,check=True)
run(tools/'aapt2.exe','link','-o',work/'base.apk','-I',android,'--manifest',root/'tests/android/AndroidManifest.xml')
sources=sorted((root/'tests/android').glob('*.java'))
if classes.exists(): shutil.rmtree(classes)
classes.mkdir()
run(jdk/'javac.exe','-encoding','UTF-8','--release','17','-classpath',str(android)+os.pathsep+str(app_classes),'-d',classes,*sources)
run(jdk/'jar.exe','--create','--file',work/'classes.jar','-C',classes,'.')
dex=work/'dex'
if dex.exists(): shutil.rmtree(dex)
dex.mkdir()
run(jdk/'java.exe','-cp',tools/'lib/d8.jar','com.android.tools.r8.D8','--release','--lib',android,'--min-api','26','--output',dex,work/'classes.jar')
import zipfile
with zipfile.ZipFile(work/'base.apk') as src, zipfile.ZipFile(work/'unsigned.apk','w') as dest:
    for entry in src.infolist(): dest.writestr(entry,src.read(entry))
    dest.write(dex/'classes.dex','classes.dex')
run(tools/'zipalign.exe','-f','4',work/'unsigned.apk',work/'aligned.apk')
run(jdk/'java.exe','--enable-native-access=ALL-UNNAMED','-jar',tools/'lib/apksigner.jar','sign','--ks',root/'.cache/signing/development.jks','--ks-pass','pass:android','--ks-key-alias','necmobile','--out',work/'check.apk',work/'aligned.apk')
print(work/'check.apk')
