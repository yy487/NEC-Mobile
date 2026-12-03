import { readFile, writeFile, mkdtemp, rm } from 'node:fs/promises';
import { createWriteStream } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { pipeline } from 'node:stream/promises';
import { execFileSync } from 'node:child_process';

const { NEC_MIRROR_ENDPOINT: endpoint, NEC_MIRROR_BUCKET: bucket, NEC_MIRROR_PUBLIC_URL: origin } = process.env;
if (!bucket || new URL(endpoint).protocol !== 'https:' || new URL(origin).protocol !== 'https:') throw Error('Configure the HTTPS mirror endpoints and bucket');
const publicBase = new URL(origin.replace(/\/?$/, '/'));
const aws = (...args) => execFileSync('aws', ['--endpoint-url', endpoint, ...args], { encoding: 'utf8' });
const manifest = JSON.parse(await readFile(new URL('../src/data/releases.json', import.meta.url), 'utf8'));
const temporary = await mkdtemp(join(tmpdir(), 'nec-release-'));
try {
  const listing = JSON.parse(aws('s3api', 'list-objects-v2', '--bucket', bucket, '--prefix', 'nec-mobile/assets/', '--output', 'json'));
  const existing = new Map((listing.Contents ?? []).map(object => [object.Key, object.Size]));
  for (const release of manifest.releases.filter(r => !r.prerelease)) {
    for (const asset of release.assets.filter(a => /\.(apk|ipa)$/i.test(a.name))) {
      if (!Number.isSafeInteger(asset.id) || !asset.id || !/^[^/\\]+$/.test(asset.name)) throw Error('Invalid release asset');
      const key = 'nec-mobile/assets/' + asset.id + '/' + asset.name;
      if (existing.get(key) !== asset.size) {
        const response = await fetch(asset.url, { signal: AbortSignal.timeout(600000) });
        if (!response.ok || !response.body) throw Error('Release download failed: HTTP ' + response.status);
        const local = join(temporary, 'download');
        const output = createWriteStream(local);
        await pipeline(response.body, output);
        if (output.bytesWritten !== asset.size) throw Error('Incomplete release download');
        aws('s3', 'cp', local, 's3://' + bucket + '/' + key, '--only-show-errors', '--cache-control', 'public,max-age=31536000,immutable');
      }
      asset.mirror = new URL(key.split('/').map(encodeURIComponent).join('/'), publicBase).href;
    }
  }
  const feed = join(temporary, 'releases.json');
  await writeFile(feed, JSON.stringify(manifest));
  aws('s3','cp',feed,'s3://' + bucket + '/nec-mobile/releases.json','--content-type','application/json','--cache-control','max-age=300','--only-show-errors');
} finally { await rm(temporary, { recursive: true, force: true }); }
