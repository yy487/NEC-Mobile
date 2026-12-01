import { defineConfig } from 'astro/config';

export default defineConfig({
  site: 'https://yy487.github.io',
  base: '/NEC-Mobile',
  trailingSlash: 'always',
  output: 'static',
  build: { format: 'directory' }
});
