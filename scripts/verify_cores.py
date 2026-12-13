"""Verify the reviewed vendor adaptations without rewriting sources during builds."""
from pathlib import Path
import hashlib
import json
import sys

root = Path(__file__).resolve().parents[1]
manifest = json.loads((root / 'scripts/core_sources.json').read_text(encoding='utf8'))
def verify(which):
    expected = manifest[which]
    for path,digest in expected.items():
        data = (root / 'third_party' / which / path).read_bytes().replace(b'\r\n', b'\n')
        if hashlib.sha256(data).hexdigest() != digest:
            raise SystemExit(f'Unreviewed core change: {which}/{path}. Review the adaptation before updating scripts/core_sources.json.')
    print(f'{which}: verified {len(expected)} adapted files')

if __name__ == '__main__':
    for which in sys.argv[1:] or manifest:
        verify(which)
