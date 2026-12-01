# NEC Mobile website

Astro static site for GitHub Pages, with Chinese, English, and Japanese routes. The site lives independently of the Android build.

```sh
npm ci
npm run sync
npm run dev
```

Open the printed local URL with `/NEC-Mobile/`. `npm run build` writes `dist/`; `npm run preview` previews that output.

## Release data

`scripts/sync-releases.mjs` fetches GitHub's latest stable release and all published releases, including prereleases. It follows pagination, filters drafts and unfinished assets, and stores only public display fields in `src/data/releases.json`. APK and source download counts stay separate. Markdown notes render with raw HTML disabled.

The committed snapshot supports local builds without a network request. The Pages workflow refreshes it on release events and once per hour, builds the static pages, and deploys the resulting artifact without creating hourly data commits. A failed synchronization stops that deployment and leaves the previous site available. `GITHUB_TOKEN` or `GH_TOKEN` is optional for local synchronization; tokens never enter site output.

## Deployment

`.github/workflows/site.yml` deploys from `main` through GitHub Pages with **Source: GitHub Actions**. The configured URL is `https://yy487.github.io/NEC-Mobile/`. Base URL and public origin are defined in `astro.config.mjs` and `src/lib/site.ts`.

Page content is in `content/`, interface text in `src/lib/copy.ts`, and the shared layout in `src/layouts/Layout.astro`. Compatibility records describe observed progress, not inferred support for every title. The control demonstration is a browser-local illustration; downloads point directly to GitHub release assets.
