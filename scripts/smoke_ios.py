"""Run one simulator smoke session against both bundled emulator cores."""
from pathlib import Path
import json
import gzip
import struct
import os
import subprocess
import time
import zipfile

ROOT = Path(__file__).resolve().parents[1]
def run(*args): return subprocess.check_output(list(args), text=True, timeout=45).strip()
runtimes = json.loads(run('xcrun', 'simctl', 'list', 'runtimes', '-j'))['runtimes']
sdk_version = run('xcrun', '--sdk', 'iphonesimulator', '--show-sdk-version')
sdk = tuple(int(value) for value in sdk_version.split('.')[:2])
compatible = [item for item in runtimes if item.get('isAvailable') and '.iOS-' in item['identifier']
              and int(item['version'].split('.')[0]) == sdk[0]
              and tuple(int(value) for value in item['version'].split('.')[:2]) <= sdk]
if not compatible: raise SystemExit('No iOS simulator runtime matching active SDK ' + sdk_version)
runtime = max(compatible, key=lambda item: tuple(int(value) for value in item['version'].split('.')))
print('Testing iOS ' + runtime['version'] + ' with simulator SDK ' + sdk_version, flush=True)
available = json.loads(run('xcrun', 'simctl', 'list', 'devices', 'available', '-j'))['devices'].get(runtime['identifier'], [])
device_type = next((item['deviceTypeIdentifier'] for item in available if item['name'].startswith('iPhone') and item.get('deviceTypeIdentifier')), 'com.apple.CoreSimulator.SimDeviceType.iPhone-16')
prepared = next((item for item in available if item['name'].startswith('iPhone')), None) if os.environ.get('GITHUB_ACTIONS') else None
created = prepared is None
device = run('xcrun', 'simctl', 'create', 'NEC Mobile CI', device_type, runtime['identifier']) if created else prepared['udid']
try:
    if not prepared or prepared['state'] != 'Booted': run('xcrun', 'simctl', 'boot', device)
    subprocess.run(['xcrun', 'simctl', 'bootstatus', device, '-b'], check=True, timeout=600)
    app = ROOT / 'work/ios-simulator/Release-iphonesimulator/NECMobile.app'
    subprocess.run(['xcrun', 'simctl', 'install', device, str(app)], check=True, timeout=120)
    initial_data = Path(run('xcrun', 'simctl', 'get_app_container', device, 'org.necmobile.ios', 'data'))
    fixtures = initial_data / 'Documents/ImportUI'
    fixtures.mkdir(parents=True, exist_ok=True)
    header = bytearray(0x2b0); header[0x1c:0x20] = len(header).to_bytes(4, 'little')
    (fixtures / 'UI-Disks.d88').write_bytes(header * 2)
    (fixtures / 'UI-Bad.d88').write_bytes(b'incomplete disk')
    # Use the distributable FreeDOS disk for the PC-98 Files picker and mount test.
    fdi = gzip.decompress((ROOT/'app/src/main/assets/dos/boot/freedos-v2.fdi.gz').read_bytes())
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
    result_bundle = ROOT / 'work/ios-import-ui.xcresult'
    plans = list((ROOT / 'work/ios-simulator').rglob('*.xctestrun'))
    if len(plans) != 1: raise SystemExit(f'Expected one simulator XCTest plan, found {plans}')
    ui_passed = False
    with (ROOT / 'work/ios-import-ui.log').open('w', encoding='utf-8') as log:
        try:
            check = subprocess.run(['xcodebuild', 'test-without-building','-xctestrun',str(plans[0]), '-destination', 'id=' + device,
            '-resultBundlePath', str(result_bundle), '-parallel-testing-enabled', 'NO',
            '-only-testing:NECMobileImportUITests', 'CODE_SIGNING_ALLOWED=NO'],
                stdout=log, stderr=subprocess.STDOUT, timeout=900)
            ui_passed = check.returncode == 0
        except subprocess.TimeoutExpired:
            (ROOT / 'work/ios-import-ui').mkdir(exist_ok=True)
            run('xcrun','simctl','io',device,'screenshot',str(ROOT/'work/ios-import-ui/timeout.png'))
            print((ROOT / 'work/ios-import-ui.log').read_text(encoding='utf-8')[-14000:], flush=True)
            print('UI flow timed out; screenshot and partial log retained.',flush=True)
    if result_bundle.exists():
        subprocess.run(['xcrun', 'xcresulttool', 'export', 'attachments', '--path', str(result_bundle),
                        '--output-path', str(ROOT / 'work/ios-import-ui')], check=False, timeout=45)
    if not ui_passed:
        with (ROOT/'work/ios-runtime.log').open('w',encoding='utf-8') as runtime_log:
            try: subprocess.run(['xcrun','simctl','spawn',device,'log','show','--last','3m','--style','compact','--predicate','process == "NECMobile"'],stdout=runtime_log,timeout=45,check=False)
            except subprocess.TimeoutExpired: print('Partial runtime log retained.')
        print((ROOT / 'work/ios-import-ui.log').read_text(encoding='utf-8')[-14000:])
    print('Files and library UI: ' + ('passed' if ui_passed else 'failed; continuing independent core checks'),flush=True)
    data = Path(run('xcrun', 'simctl', 'get_app_container', device, 'org.necmobile.ios', 'data'))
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
    stage = data / 'Documents/ios-smoke-stage.txt'
    previous = ''
    deadline = time.monotonic() + 240
    while not output.is_file() and time.monotonic() < deadline:
        current = stage.read_text(encoding='utf-8') if stage.is_file() else ''
        if current and current != previous:
            if not current.replace('-', '').isalnum(): raise SystemExit('Invalid screenshot name')
            time.sleep(0.8)
            run('xcrun', 'simctl', 'io', device, 'screenshot', str(captures / (current + '.png')))
            (data / 'Documents/ios-smoke-ack.txt').write_text(current, encoding='utf-8')
            previous = current
        time.sleep(0.2)
    if not output.is_file():
        log = run('xcrun', 'simctl', 'spawn', device, 'log', 'show', '--last', '3m', '--style', 'compact', '--predicate', 'process == "NECMobile"')
        (ROOT / 'work/ios-smoke.log').write_text(log, encoding='utf-8')
        raise SystemExit('Simulator smoke timed out. See ios-smoke.log.')
    result = json.loads(output.read_text(encoding='utf-8'))
    (ROOT / 'work/ios-smoke.log').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps(result, ensure_ascii=False, indent=2))
    for frame in (data / 'Documents').glob('pc*-frame.png'):
        (captures / frame.name).write_bytes(frame.read_bytes())
    if result['status'] != 'passed':
        run('xcrun', 'simctl', 'io', device, 'screenshot', str(captures / 'failure.png'))
        log = run('xcrun', 'simctl', 'spawn', device, 'log', 'show', '--last', '2m', '--style', 'compact', '--predicate', 'process == "NECMobile"')
        (ROOT / 'work/ios-runtime.log').write_text(log, encoding='utf-8')
        raise SystemExit(1)
    if not ui_passed: raise SystemExit('UI checks failed; see ios-import-ui.log and screenshots. Core checks passed.')
finally:
    for operation in ['shutdown', 'delete'] if created else ['shutdown']:
        try: subprocess.run(['xcrun', 'simctl', operation, device], check=False, timeout=30)
        except subprocess.TimeoutExpired: print('Simulator cleanup timed out: ' + operation, flush=True)
