import { mkdir, writeFile, rename } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { resolve } from 'node:path';

const endpoint = 'https://api.github.com/repos/yy487/NEC-Mobile';
const token = process.env.GITHUB_TOKEN || process.env.GH_TOKEN;
const headers = { Accept: 'application/vnd.github+json', 'X-GitHub-Api-Version': '2022-11-28', 'User-Agent': 'NEC-Mobile-website' };
if (token) headers.Authorization = `Bearer ${token}`;

async function request(path, optional = false) {
  const response = await fetch(endpoint + path, { headers, signal: AbortSignal.timeout(25000) });
  if (optional && response.status === 404) return null;
  if (!response.ok) throw new Error(`GitHub ${path}: HTTP ${response.status}; keeping the previous deployment`);
  return response.json();
}

// Authenticated requests can include drafts. Only published data enters the public site.
export function published(releases) {
  return releases.filter(item => !item.draft && item.published_at).map(item => ({
    id: item.id,
    tag: item.tag_name,
    name: item.name || item.tag_name,
    publishedAt: item.published_at,
    prerelease: Boolean(item.prerelease),
    url: item.html_url,
    body: item.body || '',
    assets: (item.assets || []).filter(asset => asset.state === 'uploaded').map(asset => ({
      id: asset.id, name: asset.name, size: asset.size, downloads: asset.download_count, url: asset.browser_download_url
    }))
  })).sort((a, b) => Date.parse(b.publishedAt) - Date.parse(a.publishedAt));
}

async function sync() {
  const latest = await request('/releases/latest', true);
  const all = [];
  for (let page = 1; ; page++) {
    const batch = await request(`/releases?per_page=100&page=${page}`);
    if (!Array.isArray(batch)) throw new Error('Invalid release response');
    all.push(...batch);
    if (batch.length < 100) break;
  }
  if (latest && !all.some(item => item.id === latest.id)) all.push(latest);
  const releases = published(all);
  const stable = releases.find(item => item.id === latest?.id && !item.prerelease);
  const data = { fetchedAt: new Date().toISOString(), latestId: stable?.id ?? null, releases };
  const directory = new URL('../src/data/', import.meta.url);
  await mkdir(directory, { recursive: true });
  const target = new URL('releases.json', directory);
  const staging = new URL('releases.pending.json', directory);
  await writeFile(staging, JSON.stringify(data, null, 2) + '\n');
  await rename(staging, target);
  console.log(`Synced ${releases.length} published releases. Latest: ${stable?.tag ?? 'none'}.`);
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  await sync();
}
