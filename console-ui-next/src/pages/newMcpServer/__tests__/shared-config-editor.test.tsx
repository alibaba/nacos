/* @vitest-environment happy-dom */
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

import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, expect, it, vi } from 'vitest';
import NewMcpServerPage from '../index';

const { updateDraft, createDraft, sharedConfig } = vi.hoisted(() => ({
  updateDraft: vi.fn(),
  createDraft: vi.fn(),
  sharedConfig: { format: 'yaml', content: '# route\nregion: west\n' },
}));

vi.mock('react-i18next', () => {
  const t = (key: string) => key;
  return { useTranslation: () => ({ t }) };
});
vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }));
vi.mock('@/stores/namespace-store', () => ({ useNamespaceStore: () => ({}) }));
vi.mock('@/stores/mcp-store', () => ({ useMcpStore: () => ({}) }));
vi.mock('../tool-manager', () => ({ default: () => null }));
vi.mock('@/api/service', () => ({ serviceApi: { listServices: async () => ({}) } }));
vi.mock('@/api/mcp', () => ({
  mcpApi: {
    createDraft,
    updateDraft,
    getMcpServer: async () => ({
      data: {
        name: 'demo',
        enabled: true,
        protocol: 'stdio',
        version: '1.0.0',
        localServerConfig: { command: 'echo' },
        toolSpec: { tools: [{ name: 'lookup' }, { name: 'search' }] },
      },
    }),
    getVersion: async () => ({ data: { status: 'draft', serverSpecification: { sharedConfig } } }),
  },
}));

async function renderEditor(mode: string) {
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
  const container = document.createElement('div');
  const root = createRoot(container);
  const url = '/newMcpServer?mode=' + mode + '&mcpName=demo&version=1.0.0';
  await act(async () => {
    root.render(
      <MemoryRouter initialEntries={[url]}>
        <NewMcpServerPage />
      </MemoryRouter>,
    );
  });
  const editor = container.querySelector<HTMLTextAreaElement>('#mcp-shared-config')!;
  const save = Array.from(container.querySelectorAll('button'))
    .find(button => button.textContent === 'mcp.saveDraft')!;
  return {
    editor,
    save: () => act(async () => save.click()),
    input: (text: string) => act(async () => {
      const setter = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value')!.set!;
      setter.call(editor, text);
      editor.dispatchEvent(new Event('input', { bubbles: true }));
    }),
    unmount: () => act(() => root.unmount()),
  };
}

afterEach(() => {
  vi.unstubAllGlobals();
  vi.clearAllMocks();
});

it('prefills a new version from the selected server definition without rewriting tools', async () => {
  const page = await renderEditor('draft-create');
  try {
    expect(page.editor.value).toBe(sharedConfig.content);
    await page.save();
    const payload = createDraft.mock.calls[0][0];
    expect(JSON.parse(payload.serverSpecification).sharedConfig).toEqual(sharedConfig);
    expect(JSON.parse(payload.toolSpecification).tools).toEqual([
      { name: 'lookup' }, { name: 'search' },
    ]);
  } finally {
    page.unmount();
  }
});

it('blocks invalid YAML, then sends an explicit clear when editing a draft', async () => {
  const page = await renderEditor('draft-edit');
  try {
    await page.input('region: [');
    await page.save();
    expect(updateDraft).not.toHaveBeenCalled();
    expect(page.editor.getAttribute('aria-invalid')).toBe('true');
    await page.input('');
    await page.save();
    const payload = updateDraft.mock.calls[0][0];
    expect(JSON.parse(payload.serverSpecification).sharedConfig).toEqual({
      format: 'yaml',
      content: '',
    });
  } finally {
    page.unmount();
  }
});
