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

import { createElement, useState, type MouseEvent } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { afterEach, describe, expect, it, vi } from 'vitest';

import client from '@/api/client';
import { Button, type ButtonProps } from '@/components/ui/button';
import type { CopilotConfigView, CopilotLegacyFieldState } from '@/lib/copilot-config';
import SettingCenterPage from '../index';

vi.mock('react', async (importOriginal) => {
  const react = await importOriginal<typeof import('react')>();
  return { ...react, useState: vi.fn(react.useState) };
});
vi.mock('react-i18next', () => ({
  useTranslation: () => ({ t: (key: string) => key }),
}));
vi.mock('react-router-dom', () => ({ useNavigate: () => vi.fn() }));
vi.mock('@/api/client', () => ({
  default: { get: vi.fn().mockResolvedValue({ data: {} }), post: vi.fn().mockResolvedValue(undefined) },
}));
vi.mock('@/components/ui/button', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/components/ui/button')>();
  // Keep the real SSR markup while exposing the save callback for entry-point validation.
  return { ...actual, Button: vi.fn((props: ButtonProps) => createElement(actual.Button, props)) };
});
vi.mock('@/stores/server-store', () => ({
  useServerStore: (selector: (state: object) => unknown) => selector({
    copilotEnabled: true,
    stateLoaded: true,
  }),
}));

afterEach(() => vi.clearAllMocks());

function renderLoadedSettings(
  config: CopilotConfigView,
  current: CopilotLegacyFieldState & { selectedConnection?: string } = {}
): string {
  // SSR cannot run loadConfig's effect; seed only the page's loaded form state.
  const storedSelection = config.selectedConnection ?? '';
  const loadedLegacy = { apiKey: config.apiKey || '', model: config.model || 'qwen-turbo' };
  const formState = [
    false, false, false, config, current.selectedConnection ?? storedSelection, storedSelection,
    current.apiKey ?? loadedLegacy.apiKey, current.model ?? loadedLegacy.model, loadedLegacy,
  ];
  for (const value of formState) {
    vi.mocked(useState).mockImplementationOnce(() => [value, vi.fn()]);
  }
  return renderToStaticMarkup(createElement(SettingCenterPage));
}

async function invokeSave() {
  const onClick = vi.mocked(Button).mock.lastCall?.[0].onClick;
  if (!onClick) throw new Error('Save callback was not rendered');
  await onClick({} as MouseEvent<HTMLButtonElement>);
}

describe('Copilot write compatibility', () => {
  const config = {
    apiKey: 'st******ey',
    connections: [{ name: 'prod-qwen', enabled: true, configValid: true }],
  };
  const changes = { model: 'qwen-plus', selectedConnection: 'prod-qwen' };

  it.each([
    ['explicit false', { writeEnabled: false }],
    ['omitted flag', {}],
    ['string true', { writeEnabled: 'true' as unknown as boolean }],
  ] as const)('shows read-only guidance and disables all controls with %s', (_case, flag) => {
    const html = renderLoadedSettings({ ...config, ...flag });

    expect(html).toContain('settings.copilotReadOnly');
    expect(html).toContain('settings.copilotMigration');
    expect(html).not.toContain('settings.copilotWriteDeprecated');
    expect(html).toMatch(/<input[^>]*id="copilot-api-key"[^>]*disabled=""/);
    expect(html).toMatch(/<button[^>]*role="combobox"[^>]*disabled=""/);
    for (const id of ['automatic', 'prod-qwen']) {
      const radio = html.match(new RegExp(`<button[^>]*id="copilot-connection-${id}"[^>]*>`))?.[0];
      expect(radio).toContain('disabled=""');
    }
    expect(vi.mocked(Button).mock.lastCall?.[0].disabled).toBe(true);
  });

  it.each([
    ['explicit false', { writeEnabled: false }],
    ['omitted flag', {}],
  ] as const)('does not POST even if the save callback is invoked with %s', async (_case, flag) => {
    renderLoadedSettings({ ...config, ...flag }, changes);

    await invokeSave();
    expect(client.post).not.toHaveBeenCalled();
  });

  it('keeps saving available with explicit true and warns that POST is deprecated', async () => {
    const html = renderLoadedSettings({ ...config, writeEnabled: true }, changes);

    expect(html).toContain('settings.copilotWriteDeprecated');
    expect(html).toContain('settings.copilotMigration');
    expect(html).not.toContain('settings.copilotReadOnly');
    expect(html).not.toContain('disabled=""');
    await invokeSave();
    expect(client.post).toHaveBeenCalledExactlyOnceWith(
      'v3/console/copilot/config', JSON.stringify({ selectedConnection: 'prod-qwen', model: 'qwen-plus' }),
      { headers: { 'Content-Type': 'application/json' } }
    );
  });
});

describe('canonical connection IDs', () => {
  it('uses the backend ID independently of the display name and model', () => {
    const html = renderLoadedSettings({
      selectedConnection: 'prodqwen',
      activeConnection: 'prodqwen',
      connections: [
        { name: 'alpha', displayName: 'Alpha', enabled: true, configValid: true },
        {
          name: 'prodqwen',
          displayName: 'Prod-Qwen / Production',
          model: 'qwen-turbo',
          enabled: true,
          configValid: true,
        },
      ],
    });

    expect(html).toContain('id="copilot-connection-prodqwen"');
    expect(html).toContain('value="prodqwen"');
    expect(html).toContain('Prod-Qwen / Production');
    expect(html).toContain('qwen-turbo');
    expect(html).not.toContain('settings.connectionMissing');
    expect(html).toContain('lucide-circle-check');
  });
});

describe('stored and effective selection diagnostics', () => {
  it.each([
    { source: 'STORED' as const, stored: 'prod-qwen', effective: 'prod-qwen', mismatch: false },
    { source: 'NONE' as const, stored: 'prod-qwen', effective: '', mismatch: true },
    { source: 'NONE' as const, stored: '', effective: '', mismatch: false },
  ])('keeps the saved selection for $source with stored="$stored"', async ({ source, stored, effective, mismatch }) => {
    const html = renderLoadedSettings({
      writeEnabled: true,
      selectedConnection: stored,
      effectiveSelectedConnection: effective,
      selectedConnectionSource: source,
      apiKey: 'st******ey',
      connections: [{ name: 'prod-qwen', enabled: true, configValid: true }],
    }, { model: 'qwen-plus' });

    expect(html.includes('settings.storedSelectionNotEffective')).toBe(mismatch);
    expect(html).not.toContain('settings.selectionOverriddenByDeployment');
    const selectedId = stored || 'automatic';
    const selectedRadio = html.match(new RegExp(`<button[^>]*id="copilot-connection-${selectedId}"[^>]*>`))?.[0];
    expect(selectedRadio).toContain('aria-checked="true"');
    await invokeSave();
    expect(client.post).toHaveBeenCalledExactlyOnceWith(
      'v3/console/copilot/config', JSON.stringify({ model: 'qwen-plus' }),
      { headers: { 'Content-Type': 'application/json' } }
    );
  });

  it('retains the deployment-specific diagnostic when the source is DEPLOYMENT', () => {
    const html = renderLoadedSettings({
      selectedConnection: 'prod-qwen',
      effectiveSelectedConnection: 'alpha',
      selectedConnectionSource: 'DEPLOYMENT',
    });
    expect(html).toContain('settings.selectionOverriddenByDeployment');
    expect(html).not.toContain('settings.storedSelectionNotEffective');
  });
});

describe('deprecated legacy editor', () => {
  it.each([
    { name: 'missing runtime table', connections: undefined },
    { name: 'empty runtime table', connections: [] },
    {
      name: 'deployment-only table',
      connections: [{ name: 'prod-qwen', source: 'DEPLOYMENT' as const }],
    },
    {
      name: 'deployment connection replacing legacy',
      connections: [{ name: 'legacy', source: 'DEPLOYMENT' as const }],
    },
  ])('keeps stored fields editable with $name', ({ connections }) => {
    const html = renderLoadedSettings({
      writeEnabled: true,
      connections,
      apiKey: 'st******ey',
      model: 'qwen-max',
    });

    expect(html).toContain('settings.legacySection');
    expect(html).toContain('settings.deprecated');
    expect(html).toContain('settings.apiKey');
    expect(html).toContain('type="password"');
    expect(html).toContain('value="st******ey"');
    expect(html).toContain('settings.model');
    expect(html).not.toContain('disabled=""');
  });

  it('associates the API key label with its input', () => {
    const html = renderLoadedSettings({ apiKey: 'st******ey' });
    expect(html).toMatch(/<label[^>]*for="copilot-api-key"[^>]*>settings.apiKey<\/label>/);
    expect(html).toMatch(/<input[^>]*id="copilot-api-key"/);
  });

  it.each(['new******ey', 'st******new'])(
    'shows an accessible inline error and blocks saving a partial mask edit: %s',
    (apiKey) => {
      const html = renderLoadedSettings({ writeEnabled: true, apiKey: 'st******ey' }, { apiKey });
      const input = html.match(/<input[^>]*type="password"[^>]*>/)?.[0];
      expect(input).toContain('aria-invalid="true"');
      expect(input).toContain('aria-describedby="copilot-api-key-error"');
      expect(html).toMatch(/<p[^>]*id="copilot-api-key-error"[^>]*role="alert"[^>]*>settings.apiKeyMaskEditError<\/p>/);
      const saveButton = html.match(/<button[^>]*>(?:(?!<\/button>)[\s\S])*common.save<\/button>/)?.[0];
      expect(saveButton).toContain('disabled=""');
    }
  );

  it('rejects a partial mask edit at the save-handler entry point', async () => {
    renderLoadedSettings({ writeEnabled: true, apiKey: 'st******ey' }, { apiKey: 'new******ey' });
    // Bypass the disabled button to ensure the handler itself also rejects the edit.
    await invokeSave();
    expect(client.post).not.toHaveBeenCalled();
  });

  it.each([
    { name: 'unchanged mask', apiKey: 'st******ey', payload: { model: 'qwen-plus' } },
    { name: 'complete replacement', apiKey: 'new-key', payload: { apiKey: 'new-key', model: 'qwen-plus' } },
    { name: 'cleared key', apiKey: '', payload: { apiKey: '', model: 'qwen-plus' } },
  ])('allows saving with $name', async ({ apiKey, payload }) => {
    const html = renderLoadedSettings(
      { writeEnabled: true, apiKey: 'st******ey', model: 'qwen-turbo' },
      { apiKey, model: 'qwen-plus' }
    );
    expect(html).not.toContain('settings.apiKeyMaskEditError');
    expect(html).not.toContain('aria-invalid="true"');
    expect(html).not.toContain('disabled=""');
    await invokeSave();
    expect(client.post).toHaveBeenCalledExactlyOnceWith(
      'v3/console/copilot/config', JSON.stringify(payload),
      { headers: { 'Content-Type': 'application/json' } }
    );
  });

  it('keeps declared connections selectable and reports an invalid declaration', () => {
    const html = renderLoadedSettings({
      writeEnabled: true,
      connections: [{
        name: 'legacy',
        source: 'LEGACY',
        enabled: true,
        configValid: false,
        invalidReason: 'model is required',
      }],
    });

    expect(html).toContain('settings.connectionAutomatic');
    expect(html).toContain('id="copilot-connection-automatic"');
    expect(html).toContain('id="copilot-connection-legacy"');
    expect(html).toContain('settings.connectionInvalid');
    expect(html).toContain('model is required');
    expect(html).not.toContain('disabled=""');
    expect(html).toContain('settings.legacySection');
  });
});
