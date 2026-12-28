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
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import NewAgentPage from '../index';
import type { AgentDraftCreateData } from '@/types/agent';

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

const createDraft = vi.hoisted(() => vi.fn(async (data: AgentDraftCreateData) => ({
  data: { agentName: data.agentName, version: data.version },
})));

vi.mock('react-i18next', () => {
  const t = (key: string) => key;
  return { useTranslation: () => ({ t }) };
});

vi.mock('sonner', () => ({
  toast: { success: vi.fn(), error: vi.fn() },
}));

vi.mock('@/stores/namespace-store', () => ({
  useNamespaceStore: () => ({ currentNamespace: 'public' }),
}));

vi.mock('@/api/agent', () => ({
  agentApi: { createDraft },
}));

const ACP_ENTRY = {
  id: 'code-agent',
  name: 'Code Agent',
  version: '1.2.3',
  description: 'Initial description',
  distribution: {
    npx: { package: '@acme/code-agent@1.2.3', args: ['acp'] },
  },
};

function setInputValue(element: HTMLInputElement | HTMLTextAreaElement, value: string) {
  const prototype = element instanceof HTMLTextAreaElement
    ? HTMLTextAreaElement.prototype
    : HTMLInputElement.prototype;
  Object.getOwnPropertyDescriptor(prototype, 'value')?.set?.call(element, value);
  element.dispatchEvent(new Event('input', { bubbles: true }));
}

async function renderPage(): Promise<{ container: HTMLDivElement; root: Root }> {
  const container = document.createElement('div');
  document.body.appendChild(container);
  const root = createRoot(container);
  await act(async () => {
    root.render(
      <MemoryRouter initialEntries={['/newAgent?namespaceId=public']}>
        <NewAgentPage />
      </MemoryRouter>,
    );
  });
  return { container, root };
}

async function selectAcpProtocol(container: HTMLElement) {
  const trigger = container.querySelector<HTMLButtonElement>('[role="combobox"]');
  expect(trigger).not.toBeNull();
  await act(async () => {
    trigger?.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
  });
  const option = Array.from(document.querySelectorAll<HTMLElement>('[role="option"]'))
    .find((item) => item.textContent === 'ACP');
  expect(option).toBeDefined();
  await act(async () => {
    option?.click();
  });
}

async function openAcpImport(container: HTMLElement) {
  const importButton = Array.from(container.querySelectorAll('button'))
    .find((button) => button.textContent?.includes('agent.importKnownProtocol'));
  expect(importButton).toBeDefined();
  await act(async () => importButton?.click());
  await selectAcpProtocol(container);
  const entryEditor = container.querySelector<HTMLTextAreaElement>(
    'textarea[placeholder="agent.acpRegistryEntryPlaceholder"]',
  );
  expect(entryEditor).not.toBeNull();
  return entryEditor!;
}

function submitButton(container: HTMLElement) {
  return Array.from(container.querySelectorAll('button'))
    .find((button) => button.textContent?.includes('agent.importAndCreate'));
}

afterEach(() => {
  document.body.innerHTML = '';
  createDraft.mockClear();
});

describe('ACP import identity editing', () => {
  it('keeps a manually edited Agent name after changing the Registry description', async () => {
    const { container, root } = await renderPage();
    const entryEditor = await openAcpImport(container);
    await act(async () => setInputValue(entryEditor, JSON.stringify(ACP_ENTRY)));

    const nameInput = container.querySelector<HTMLInputElement>('input[value="code-agent"]');
    expect(nameInput).not.toBeNull();
    await act(async () => setInputValue(nameInput!, 'team-a'));

    const editedEntry = { ...ACP_ENTRY, description: 'Updated description' };
    await act(async () => setInputValue(entryEditor, JSON.stringify(editedEntry)));

    expect(container.querySelector('input[value="team-a"]')).not.toBeNull();
    const preview = container.textContent ?? '';
    expect(preview).toContain('agent.importPreview');

    const submit = submitButton(container);
    expect(submit).toBeDefined();
    expect(submit?.disabled).toBe(false);
    await act(async () => submit?.click());
    await act(async () => {
      await Promise.resolve();
    });

    expect(createDraft).toHaveBeenCalledTimes(1);
    expect(createDraft.mock.calls[0][0]).toMatchObject({
      agentName: 'team-a',
      displayName: 'Code Agent',
    });
    expect(JSON.parse(createDraft.mock.calls[0][0].callInterfaces ?? '[]')[0].nativeDescriptor)
      .toEqual({ registry: editedEntry });

    await act(async () => root.unmount());
  });

  it('follows the Registry id until the Agent name is manually edited', async () => {
    const { container, root } = await renderPage();
    const entryEditor = await openAcpImport(container);
    await act(async () => setInputValue(entryEditor, JSON.stringify(ACP_ENTRY)));
    expect(container.querySelector('input[value="code-agent"]')).not.toBeNull();

    const nextEntry = { ...ACP_ENTRY, id: 'research-agent' };
    await act(async () => setInputValue(entryEditor, JSON.stringify(nextEntry)));
    expect(container.querySelector('input[value="research-agent"]')).not.toBeNull();

    await act(async () => root.unmount());
  });

  it('rejects an overlong Registry display name in preview and keeps import disabled', async () => {
    const { container, root } = await renderPage();
    const entryEditor = await openAcpImport(container);

    const tooLongEntry = { ...ACP_ENTRY, name: '😀'.repeat(129) };
    await act(async () => setInputValue(entryEditor, JSON.stringify(tooLongEntry)));
    expect(container.textContent).toContain('agent.acpRegistryDisplayNameTooLong');
    expect(submitButton(container)?.disabled).toBe(true);

    const boundaryEntry = { ...ACP_ENTRY, name: '😀'.repeat(128) };
    await act(async () => setInputValue(entryEditor, JSON.stringify(boundaryEntry)));
    expect(container.textContent).not.toContain('agent.acpRegistryDisplayNameTooLong');
    expect(container.textContent).toContain('agent.importPreview');
    expect(submitButton(container)?.disabled).toBe(false);

    await act(async () => root.unmount());
  });
});
