import MarkdownIt from 'markdown-it';

export const ORIGIN = 'https://yy487.github.io';
export const BASE = '/NEC-Mobile';
export const REPO = 'https://github.com/yy487/NEC-Mobile';
export const languages = ['zh', 'en', 'ja'] as const;
export type Language = typeof languages[number];
export const pages = ['home', 'features', 'download', 'changelog', 'docs', 'compatibility', 'about', 'roadmap'] as const;
export type Page = typeof pages[number];
export const languageNames = { zh: '简体中文', en: 'English', ja: '日本語' };
export const locale = { zh: 'zh-CN', en: 'en', ja: 'ja' };

export function href(lang: Language, page: Page = 'home') {
  return `${BASE}/${lang === 'zh' ? '' : lang + '/'}${page === 'home' ? '' : page + '/'}`;
}
export function bytes(size: number) {
  return size >= 1e6 ? `${(size / 1e6).toFixed(1)} MB` : `${Math.ceil(size / 1000)} KB`;
}
export function date(value: string, lang: Language, time = false) {
  if (!value) return '—';
  return new Intl.DateTimeFormat(locale[lang], { dateStyle: 'medium', ...(time ? { timeStyle: 'short' as const } : {}), timeZone: 'Asia/Shanghai' }).format(new Date(value));
}
export function number(value: number, lang: Language) {
  return new Intl.NumberFormat(locale[lang]).format(value);
}
export const markdown = new MarkdownIt({ html: false, linkify: false, typographer: false });
export function slug(text: string) { return text.toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '-').replace(/^-|-$/g, ''); }
markdown.renderer.rules.heading_open = (tokens, index, options, environment, renderer) => {
  tokens[index].attrSet('id', (environment?.idPrefix || '') + slug(tokens[index + 1]?.content || ''));
  return renderer.renderToken(tokens, index, options);
};

export interface Asset { name: string; size: number; downloads: number; url: string; }
export interface Release { id: number; tag: string; name: string; publishedAt: string; prerelease: boolean; url: string; body: string; assets: Asset[]; }
export interface ReleaseData { fetchedAt: string; latestId: number | null; releases: Release[]; }
export function apk(release?: Release) {
  return release?.assets.find(asset => /builtin-bios.*arm64.*\.apk$/i.test(asset.name))
    ?? release?.assets.find(asset => /arm64.*\.apk$/i.test(asset.name))
    ?? release?.assets.find(asset => /\.apk$/i.test(asset.name));
}
export function source(release?: Release) { return release?.assets.find(asset => /sources.*\.zip$/i.test(asset.name)); }
export function windowsZip(release?: Release) {
  return release?.assets.find(asset => /windows-x64-portable\.zip$/i.test(asset.name));
}
