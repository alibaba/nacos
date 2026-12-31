/// <reference types="vitest/config" />
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';
import path from 'path';

const isTest = !!process.env.VITEST;
const objectHasOwnPolyfillBanner =
  "if(typeof Object.hasOwn!=='function'){Object.defineProperty(Object,'hasOwn',{configurable:true,writable:true,value:function(o,p){return Object.prototype.hasOwnProperty.call(Object(o),p);}});}";

export default defineConfig(({ command }) => ({
  base: command === 'build' ? './' : '/',
  plugins: [react(), tailwindcss()],
  test: {
    globals: true,
    environment: 'node',
  },
  define: isTest
    ? {}
    : {
        // Polyfill Node.js `process` global for browser-incompatible libs (e.g. swagger2openapi)
        'process.env': {},
        'process.version': JSON.stringify(''),
      },
  resolve: {
    alias: [
      { find: '@', replacement: path.resolve(__dirname, './src') },
      {
        // Monaco embeds DOMPurify, so the npm override alone does not patch its runtime.
        // Route its sanitizer to the patched package (GHSA-55q2-fjhq-7xh7).
        find: './dompurify/dompurify.js',
        replacement: path.resolve(__dirname, './node_modules/dompurify/dist/purify.es.mjs'),
      },
    ],
  },
  server: {
    port: 8000,
    proxy: {
      // Auth/admin endpoints → 8848 (server has contextPath=/nacos, so add prefix)
      '/v1/auth': {
        target: 'http://localhost:8848',
        changeOrigin: true,
        rewrite: (path) => `/nacos${path}`,
      },
      '/v3/auth': {
        target: 'http://localhost:8848',
        changeOrigin: true,
        rewrite: (path) => `/nacos${path}`,
      },
      // Console endpoints → 8080 (console has empty contextPath, no rewrite needed)
      '/v1': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
      '/v2': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
      '/v3': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },
  worker: {
    rolldownOptions: {
      output: {
        banner: objectHasOwnPolyfillBanner,
      },
    },
  },
  build: {
    // Lower Chrome to 90 for #15899, but keep Vite's other browser targets so
    // CSS still emits Safari -webkit-* prefixes (cssTarget inherits build.target).
    target: ['chrome90', 'edge111', 'firefox114', 'safari16.4', 'ios16.4'],
    cssTarget: ['chrome90', 'edge111', 'firefox114', 'safari16.4', 'ios16.4'],
    outDir: 'dist',
    rollupOptions: {
      output: {
        // Workers use their own build options and receive the same banner above.
        banner: objectHasOwnPolyfillBanner,
        entryFileNames: 'js/main.js',
        chunkFileNames: 'js/[name].js',
        assetFileNames: (info) => {
          if (info.name === 'index.css') return 'css/main.css';
          if (info.name?.endsWith('.css')) return 'css/[name][extname]';
          return 'assets/[name]-[hash][extname]';
        },
        codeSplitting: {
          // Claim shared runtimes and preload helper before grouping lazy editor dependencies.
          groups: [
            { name: 'vendor-react', test: /\/node_modules\/(react|react-dom|react-router(-dom)?|react-i18next|i18next)\// },
            { name: 'vendor-icons', test: /\/node_modules\/lucide-react\// },
            { name: 'vendor-ui', test: /\/node_modules\/(@radix-ui|class-variance-authority|clsx|tailwind-merge)\// },
            { name: 'preload-helper', test: /vite\/preload-helper/ },
            { name: 'oxc-runtime', test: /@oxc-project[+/]runtime/ },
            { name: 'vendor-monaco', test: /\/node_modules\/(@monaco-editor|monaco-editor)\// },
          ],
        },
      },
    },
  },
}));
