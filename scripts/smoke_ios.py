"""Run one simulator smoke session against both bundled emulator cores."""
from pathlib import Path
import json
import gzip
import struct
import os
import subprocess
import sys
import threading
import time
import zipfile

ROOT = Path(__file__).resolve().parents[1]
if len(sys.argv)==3 and sys.argv[1]=='--fixtures':
    fixtures=Path(sys.argv[2])
    fixtures.mkdir(parents=True, exist_ok=True)
    header = bytearray(0x2b0); header[0x1c:0x20] = len(header).to_bytes(4, 'little')
    (fixtures / 'UI-Disks.d88').write_bytes(header * 2)
    (fixtures / 'UI-Second.d88').write_bytes(header * 2)
    (fixtures / 'UI-Bad.d88').write_bytes(b'incomplete disk')
    # Use the distributable FreeDOS disk for the PC-98 Files picker and mount test.
    fdi = gzip.decompress((ROOT/'app/src/main/assets/dos/boot/freedos-v2.fdi.gz').read_bytes())
    (fixtures/'テスト1.fdi').write_bytes(fdi)
    (fixtures/'テスト2.fdi').write_bytes(fdi)
    offset, length, sector_size, sectors, heads, cylinders = struct.unpack_from('<6I', fdi, 8)
    assert sector_size == 1024 and heads == 2 and cylinders * heads <= 163 and sectors <= 26
    assert length == cylinders * heads * sectors * sector_size
    nfd = bytearray(288 + 16 * 163 * 26 + 16)
    nfd[:15] = b'T98FDDIMAGE.R0\0'
    struct.pack_into('<I', nfd, 272, len(nfd)); nfd[277] = heads
    for track in range(163):
        for sector in range(26):
            at = 288 + (track * 26 + sector) * 16
            nfd[at] = 255
            if track < heads * cylinders and sector < sectors:
                nfd[at:at + 5] = bytes([track // heads, track % heads, sector + 1, 3, 1])
                nfd[at + 10] = 0x90
    (fixtures/'UI-NFD.nfd').write_bytes(nfd + fdi[offset:offset + length])
    folder = fixtures / 'UIFolder'; folder.mkdir(exist_ok=True)
    (folder / 'disk.d88').write_bytes(header)
    (folder / 'EMPTY.TXT').write_bytes(b'')
    dos = fixtures / 'UIDOS'; dos.mkdir(exist_ok=True)
    (dos / 'START.BAT').write_bytes(b'@ECHO OFF\r\nECHO UI DOS\r\nPAUSE\r\n')
    with zipfile.ZipFile(fixtures / 'UI-Archive.zip', 'w', zipfile.ZIP_DEFLATED) as archive:
        archive.writestr('disk.d88', header)
    raise SystemExit(0)

def run(*args, timeout=60): return subprocess.check_output(list(args), text=True, timeout=timeout).strip()
runtimes = json.loads(run('xcrun','simctl','list','runtimes','-j',timeout=180))['runtimes']
sdk_version=run('xcrun','--sdk','iphonesimulator','--show-sdk-version')
sdk=tuple(int(v) for v in sdk_version.split('.')[:2])
compatible=[r for r in runtimes if r.get('isAvailable') and '.iOS-' in r['identifier'] and int(r['version'].split('.')[0])==sdk[0] and tuple(map(int,r['version'].split('.')[:2]))<=sdk]
if not compatible: raise SystemExit('No iOS simulator runtime matching '+sdk_version)
runtime=max(compatible,key=lambda r:tuple(map(int,r['version'].split('.'))))
available=json.loads(run('xcrun','simctl','list','devices','available','-j',timeout=180))['devices'].get(runtime['identifier'],[])
group=os.environ.get('NEC_FLOW_GROUP','all')
family='iPad' if group=='ipad' else 'iPhone'
devices=[d for d in available if d['name'].startswith(family)]
prepared=next((d for d in devices if d['name'].startswith('iPad mini')),next(iter(devices),None))
created=prepared is None
model='iPad-Air-11-inch-M2' if family=='iPad' else 'iPhone-16'
device=run('xcrun','simctl','create','NEC Mobile CI','com.apple.CoreSimulator.SimDeviceType.'+model,runtime['identifier']) if created else prepared['udid']
print('Testing iOS '+runtime['version']+' with '+family+' '+device,flush=True)
try:
    if not prepared or prepared['state']!='Booted': run('xcrun','simctl','boot',device)
    subprocess.run(['xcrun','simctl','bootstatus',device,'-b'],check=True,timeout=600)
    result_bundle = ROOT / 'work/ios-import-ui.xcresult'
    plans = list((ROOT / 'work/ios-simulator').rglob('*.xctestrun'))
    if len(plans) != 1: raise SystemExit(f'Expected one simulator XCTest plan, found {plans}')
    cases={'imports':['testFolderZIPAndDOSImport','testMultiDiskAndInvalidInput'],
           'nfd':['testSingleNFDAndStorage'],'player':['testManualNameAndSession'],'ipad':['testIPadFDI']}
    single={'folders':['testFolderZIPAndDOSImport'],'multi':['testMultiDiskAndInvalidInput'],
            'session':['testManualNameAndSession'],'core':[],
            'phone':['testFolderZIPAndDOSImport','testManualNameAndSession']}
    methods=single.get(group, cases.get(group, sum(cases.values(),[])))
    tests=['-only-testing:NECMobileImportUITests/ImportUITests/'+method for method in methods]
    ui_passed = False
    if group=='core':
        app=ROOT / 'work/ios-simulator/Release-iphonesimulator/NECMobile.app'
        run('xcrun','simctl','install',device,str(app),timeout=150)
        ui_passed=True
    with (ROOT / 'work/ios-import-ui.log').open('w', encoding='utf-8') as log:
      if methods:
        try:
            check = subprocess.Popen(['xcodebuild', 'test-without-building','-xctestrun',str(plans[0]), '-destination', 'id=' + device,
            '-resultBundlePath', str(result_bundle), '-parallel-testing-enabled', 'NO',
            *tests,'CODE_SIGNING_ALLOWED=NO'],
                stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,errors='replace')
            def report():
                for line in check.stdout:
                    log.write(line)
                    if line.startswith('Test Case ') or ': error:' in line:
                        log.flush();print(line.strip()[:1500],flush=True)
            reader=threading.Thread(target=report,daemon=True);reader.start()
            ui_passed=check.wait(timeout=900)==0
            reader.join()
        except subprocess.TimeoutExpired:
            check.kill();check.wait();reader.join(timeout=5)
            (ROOT / 'work/ios-import-ui').mkdir(exist_ok=True)
            run('xcrun','simctl','io',device,'screenshot',str(ROOT/'work/ios-import-ui/timeout.png'))
            print((ROOT / 'work/ios-import-ui.log').read_text(encoding='utf-8')[-14000:], flush=True)
            print('UI flow timed out; screenshot and partial log retained.',flush=True)
    if result_bundle.exists():
        try:
            subprocess.run(['xcrun','xcresulttool','export','attachments','--path',str(result_bundle),
                            '--output-path',str(ROOT/'work/ios-import-ui')],check=False,timeout=120)
        except subprocess.TimeoutExpired: print('Attachment export timed out; application and runner logs retained.')
    if not ui_passed:
        with (ROOT/'work/ios-runtime.log').open('w',encoding='utf-8') as runtime_log:
            try:
                subprocess.run(['xcrun','simctl','spawn',device,'log','show','--last','3m','--style','compact',
                                '--predicate','process == "NECMobile" AND subsystem != "com.apple.dt.xctest"'],
                               stdout=runtime_log,timeout=45,check=False)
            except subprocess.TimeoutExpired:
                print('Partial runtime log retained.')
        print((ROOT / 'work/ios-import-ui.log').read_text(encoding='utf-8')[-14000:])
    if methods: print('Files and library UI: ' + ('passed' if ui_passed else 'failed'),flush=True)
    if group not in ['all','player','core']: raise SystemExit(0 if ui_passed else 1)
    data = Path(run('xcrun', 'simctl', 'get_app_container', device, 'org.necmobile.ios', 'data'))
    startup=data/'Documents/ios-startup-error.txt'
    if startup.is_file():
        details=startup.read_text(encoding='utf8')
        (ROOT/'work/ios-startup-error.txt').write_text(details,encoding='utf8')
        print(details,flush=True)
    (data / 'Documents').mkdir(exist_ok=True)
    fixture = data / 'Documents/ios-import.zip'
    header = bytearray(0x2b0)
    header[0x1c:0x20] = len(header).to_bytes(4, 'little')
    with zipfile.ZipFile(fixture, 'w', zipfile.ZIP_DEFLATED) as archive:
        archive.writestr('sample.d88', header * 2)
    fixture.write_bytes(fixture.read_bytes().replace(b'sample.d88', 'テスト.d88'.encode('cp932')))
    run('xcrun', 'simctl', 'launch', '--terminate-running-process', device, 'org.necmobile.ios', '--smoke-test','-guideSeen','YES')
    output = data / 'Documents/ios-smoke.json'
    captures = ROOT / 'work/ios-smoke'
    captures.mkdir(exist_ok=True)
    deadline = time.monotonic() + 240
    while not output.is_file() and time.monotonic() < deadline:
        time.sleep(1)
    if not output.is_file():
        log = run('xcrun', 'simctl', 'spawn', device, 'log', 'show', '--last', '3m', '--style', 'compact', '--predicate', 'process == "NECMobile"')
        (ROOT / 'work/ios-smoke.log').write_text(log, encoding='utf-8')
        raise SystemExit('Simulator smoke timed out. See ios-smoke.log.')
    result = json.loads(output.read_text(encoding='utf-8'))
    (ROOT / 'work/ios-smoke.log').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps(result, ensure_ascii=False, indent=2))
    for frame in (data / 'Documents').glob('pc*-frame.png'):
        (captures / frame.name).write_bytes(frame.read_bytes())
    for frame in (data/'Documents').glob('flow-*.png'):
        (captures/frame.name).write_bytes(frame.read_bytes())
    if result['status'] != 'passed':
        run('xcrun', 'simctl', 'io', device, 'screenshot', str(captures / 'failure.png'))
        log = run('xcrun', 'simctl', 'spawn', device, 'log', 'show', '--last', '2m', '--style', 'compact', '--predicate', 'process == "NECMobile"')
        (ROOT / 'work/ios-core-runtime.log').write_text(log, encoding='utf-8')
        raise SystemExit(1)
    if not ui_passed: raise SystemExit('UI checks failed; see ios-import-ui.log and screenshots. Core checks passed.')
finally:
    for operation in ['shutdown', 'delete'] if created else ['shutdown']:
        try: subprocess.run(['xcrun', 'simctl', operation, device], check=False, timeout=30)
        except subprocess.TimeoutExpired: print('Simulator cleanup timed out: ' + operation, flush=True)
