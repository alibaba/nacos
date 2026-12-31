/*
 * Copyright 1999-2026 Alibaba Group Holding Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import { build } from 'vite';
import path from 'node:path';
import vm from 'node:vm';
import { describe, expect, it } from 'vitest';
import viteConfig from '../../vite.config';

describe('browser compatibility target', () => {
  it('keeps a multi-browser build target so Safari CSS prefixes survive', () => {
    const config = viteConfig({ command: 'build', mode: 'production' });
    expect(config.build?.target).toEqual([
      'chrome90',
      'edge111',
      'firefox114',
      'safari16.4',
      'ios16.4',
    ]);
    expect(config.build?.cssTarget).toEqual([
      'chrome90',
      'edge111',
      'firefox114',
      'safari16.4',
      'ios16.4',
    ]);
  });

  it('transforms syntax unsupported by Chromium 90', async () => {
    const config = viteConfig({ command: 'build', mode: 'production' });
    const fixture = 'class BrowserCompatFixture { static { this.value = 1; } }';

    const result = await build({
      configFile: false,
      logLevel: 'silent',
      plugins: [
        {
          name: 'browser-compat-fixture',
          resolveId(id) {
            return id === 'browser-compat-fixture' ? '\0browser-compat-fixture' : null;
          },
          load(id) {
            return id === '\0browser-compat-fixture' ? fixture : null;
          },
        },
      ],
      build: {
        write: false,
        minify: false,
        target: config.build?.target,
        rollupOptions: { input: 'browser-compat-fixture' },
      },
    });

    const bundles = Array.isArray(result) ? result : [result];
    const code = bundles
      .flatMap((bundle) => bundle.output)
      .filter((output) => output.type === 'chunk')
      .map((output) => output.code)
      .join('\n');

    expect(code).not.toMatch(/\bstatic\s*\{/);
  });

  it('emits Object.hasOwn and Array.prototype.at polyfill banners for Chromium 90 runtimes', () => {
    const config = viteConfig({ command: 'build', mode: 'production' });
    const banner = config.build?.rollupOptions?.output;
    const output = Array.isArray(banner) ? banner[0] : banner;
    const bannerText = String(output?.banner ?? '');
    expect(bannerText).toMatch(/Object\.hasOwn/);
    expect(bannerText).toMatch(/hasOwnProperty/);
    expect(bannerText).toMatch(/Array\.prototype\.at/);
  });

  it('polyfills Array.prototype.at for Chromium 90 runtimes', () => {
    const config = viteConfig({ command: 'build', mode: 'production' });
    const banner = config.build?.rollupOptions?.output;
    const output = Array.isArray(banner) ? banner[0] : banner;
    const context = vm.createContext({});
    vm.runInContext(`Array.prototype.at = undefined;\n${String(output?.banner ?? '')}`, context);
    expect(
      vm.runInContext(
        '[1, 2, 3].at(0) === 1 && [1, 2, 3].at(-1) === 3 && [1, 2, 3].at(-4) === undefined && [1, 2, 3].at(3) === undefined && [1, 2, 3].at("1") === 2',
        context,
      ),
    ).toBe(true);
  });

  it('runs a built worker when Object.hasOwn is unavailable', async () => {
    const config = viteConfig({ command: 'build', mode: 'production' });
    const result = await build({
      configFile: false,
      logLevel: 'silent',
      worker: config.worker,
      build: {
        write: false,
        minify: false,
        target: config.build?.target,
        rolldownOptions: {
          input: path.resolve(__dirname, 'fixtures/worker-host.ts'),
          // Keep the exported worker constructor live when Vite prunes unused workers.
          preserveEntrySignatures: 'strict',
        },
      },
    });

    const bundles = Array.isArray(result) ? result : [result];
    const worker = bundles
      .flatMap((bundle) => bundle.output)
      .find((output) => output.type === 'asset' && output.fileName.includes('worker-runtime'));
    expect(worker?.type).toBe('asset');
    if (worker?.type !== 'asset') return;

    const messages: unknown[] = [];
    const context = { self: { postMessage: (message: unknown) => messages.push(message) } };
    vm.runInNewContext(`Object.hasOwn = undefined;\n${String(worker.source)}`, context, {
      timeout: 1000,
    });
    expect(messages).toEqual([true]);
  });

  it('lists Safari in cssTarget so prefix emission is not chrome-only', () => {
    const config = viteConfig({ command: 'build', mode: 'production' });
    const cssTarget = config.build?.cssTarget;
    expect(Array.isArray(cssTarget) ? cssTarget : [cssTarget]).toEqual(
      expect.arrayContaining(['safari16.4', 'ios16.4']),
    );
  });
});
