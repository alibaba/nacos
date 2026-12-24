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
import { toast } from 'sonner';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { configApi } from '@/api/config';
import { useConfigStore } from '@/stores/config-store';
import type { ConflictPolicy } from '@/types/config';
import ConfigurationManagementPage from '../index';

vi.mock('@/api/config', () => ({
  configApi: { importFile: vi.fn(), clone: vi.fn(), list: vi.fn() },
}));

vi.mock('@/stores/namespace-store', () => ({
  useNamespaceStore: () => ({
    currentNamespace: 'public',
    namespaceShowName: 'public',
    namespaces: [{ namespace: 'target', namespaceShowName: 'Target' }],
  }),
}));

vi.mock('react-i18next', () => ({
  useTranslation: () => ({
    t: (key: string, values?: { count?: number; group?: string; dataId?: string }) => {
      if (values?.count !== undefined) return key + ':' + values.count;
      if (values?.group && values.dataId) return key + ':' + values.group + '/' + values.dataId;
      return key;
    },
  }),
}));

vi.mock('sonner', () => ({
  toast: { error: vi.fn(), success: vi.fn() },
}));

function findButton(element: ParentNode, label = 'config.import'): HTMLButtonElement {
  const button = Array.from(element.querySelectorAll('button'))
    .find((candidate) => candidate.textContent?.trim() === label);
  if (!button) {
    throw new Error('Button not found: ' + label);
  }
  return button;
}

async function selectOption(select: HTMLElement, label: string) {
  await act(async () => select.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true })));
  const option = Array.from(document.querySelectorAll<HTMLElement>('[role="option"]'))
    .find((item) => item.textContent?.trim() === label);
  if (!option) {
    throw new Error('Select option not found: ' + label);
  }
  await act(async () => option.click());
}

describe('configuration import and clone responses', () => {
  let container: HTMLDivElement;
  let root: Root;

  beforeEach(async () => {
    vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
    vi.clearAllMocks();
    useConfigStore.setState(useConfigStore.getInitialState());
    vi.mocked(configApi.list).mockResolvedValue({
      code: 0,
      message: 'success',
      data: { totalCount: 0, pageNumber: 1, pagesAvailable: 0, pageItems: [] },
    });

    container = document.createElement('div');
    document.body.append(container);
    root = createRoot(container);
    await act(async () => {
      root.render(<MemoryRouter><ConfigurationManagementPage /></MemoryRouter>);
    });
  });

  afterEach(async () => {
    await act(async () => root.unmount());
    container.remove();
    vi.unstubAllGlobals();
  });

  async function submitImport(policy: ConflictPolicy = 'ABORT') {
    await act(async () => findButton(container).click());
    const dialog = document.querySelector('[role="dialog"]');
    const input = dialog?.querySelector<HTMLInputElement>('input[type="file"]');
    if (!dialog || !input) {
      throw new Error('Import dialog file input not found');
    }
    if (policy !== 'ABORT') {
      const policySelect = dialog.querySelector<HTMLElement>('[role="combobox"]');
      if (!policySelect) {
        throw new Error('Import policy selector not found');
      }
      await selectOption(policySelect, policy === 'SKIP' ? 'config.policySkip' : 'config.policyOverwrite');
    }
    const file = new File(['archive data'], 'config.zip', { type: 'application/zip' });
    Object.defineProperty(input, 'files', { value: [file] });
    await act(async () => input.dispatchEvent(new Event('change', { bubbles: true })));
    await act(async () => findButton(dialog).click());
    expect(configApi.importFile).toHaveBeenCalledWith('public', policy, file);
  }

  it.each([
    { code: 100002, message: 'Imported metadata is invalid', expected: 'config.importInvalidMetadata' },
    { code: 100003, message: 'No valid data was read', expected: 'config.importNoConfigurations' },
    { code: 100004, message: 'Failed to parse data', expected: 'config.importParseFailed' },
    { code: 100005, message: 'Imported file data is empty', expected: 'config.importNoConfigurations' },
    { code: 22001, message: 'namespace not exist', expected: 'config.importNamespaceMissing' },
    { code: 500, message: 'Server failed to import configurations', expected: 'Server failed to import configurations' },
    { code: 500, message: '', expected: 'config.importFailed' },
  ])('reports business failure $code without notifying success', async ({ code, message, expected }) => {
    vi.mocked(configApi.importFile).mockResolvedValue({ code, message, data: { succCount: 0 } });

    await submitImport();

    expect(toast.error).toHaveBeenCalledWith(expected);
    expect(toast.success).not.toHaveBeenCalled();
    expect(document.querySelector('[role="dialog"]')).not.toBeNull();
  });

  it('distinguishes written, failed, unprocessed and unrecognized import entries', async () => {
    vi.mocked(configApi.importFile).mockResolvedValue({
      code: 0,
      message: 'success',
      data: {
        succCount: 1,
        skipCount: 1,
        failData: [{ group: 'GROUP', dataId: 'B' }],
        skipData: [{ group: 'GROUP', dataId: 'C' }],
        unrecognizedCount: 1,
        unrecognizedData: [{ itemName: 'notes.txt' }],
      },
    });

    await submitImport();

    const report = document.querySelector('[role="dialog"]');
    expect(report?.textContent).toContain('config.batchResult.importTitle');
    expect(report?.textContent).toContain('config.batchResult.written:1');
    expect(report?.textContent).toContain('config.batchResult.stoppedAt:GROUP/B');
    expect(report?.textContent).toContain('config.batchResult.failed:1');
    expect(report?.textContent).toContain('config.batchResult.unprocessed:1');
    expect(report?.textContent).toContain('GROUP / C');
    expect(report?.textContent).toContain('config.batchResult.unrecognized:1');
    expect(report?.textContent).toContain('notes.txt');
    expect(report?.textContent).not.toContain('config.batchResult.skipped');
    expect(toast.success).not.toHaveBeenCalled();
    expect(vi.mocked(configApi.list)).toHaveBeenCalledTimes(2);
  });

  it.each([0, 1])('shows policy skips without a success notification when %i were written', async (written) => {
    vi.mocked(configApi.importFile).mockResolvedValue({
      code: 0,
      message: 'success',
      data: { succCount: written, skipCount: 1, skipData: [{ group: 'GROUP', dataId: 'existing' }] },
    });

    await submitImport('SKIP');

    const report = document.querySelector('[role="dialog"]');
    expect(report?.textContent).toContain(`config.batchResult.written:${written}`);
    expect(report?.textContent).toContain('config.batchResult.skipped:1');
    expect(report?.textContent).toContain('GROUP / existing');
    expect(report?.textContent).not.toContain('config.batchResult.unprocessed');
    expect(toast.success).not.toHaveBeenCalled();
  });

  async function submitClone(dataIds: string[]) {
    const configs = dataIds.map((dataId, index) => ({
      id: String(index + 1), dataId, groupName: 'GROUP', type: 'text' as const,
      content: '', md5: '', appName: '', configTags: '', desc: '', createTime: '', modifyTime: '',
    }));

    await act(async () => useConfigStore.setState({
      configs, selectedIds: new Set(configs.map(({ id }) => id)),
    }));
    await act(async () => findButton(container, 'config.clone').click());
    const dialog = document.querySelector('[role="dialog"]');
    const namespaceSelect = dialog?.querySelector<HTMLElement>('[role="combobox"]');
    if (!dialog || !namespaceSelect) {
      throw new Error('Clone namespace selector not found');
    }
    await selectOption(namespaceSelect, 'Target (target)');
    await act(async () => findButton(dialog, 'config.startClone').click());

    expect(configApi.clone).toHaveBeenCalledWith(
      { namespaceId: 'public', targetNamespaceId: 'target', policy: 'ABORT' },
      configs.map(({ id, dataId }) => ({ cfgId: id, dataId, group: 'GROUP' })),
    );
  }

  it('keeps the missing-source message when a clone fails', async () => {
    vi.mocked(configApi.clone).mockResolvedValue({
      code: 100005,
      message: 'Source data is empty',
      data: { succCount: 0 },
    });

    await submitClone(['A']);

    expect(toast.error).toHaveBeenCalledWith('config.cloneSourceMissing');
    expect(toast.success).not.toHaveBeenCalled();
    const dialog = document.querySelector('[role="dialog"]');
    expect(dialog && findButton(dialog, 'config.startClone')).toBeTruthy();
    expect(dialog?.textContent).not.toContain('config.batchResult.cloneTitle');
  });

  it('shows an aborted clone as a batch result instead of a success notification', async () => {
    vi.mocked(configApi.clone).mockResolvedValue({
      code: 0,
      message: 'success',
      data: {
        succCount: 1,
        skipCount: 1,
        failData: [{ group: 'GROUP', dataId: 'B' }],
        skipData: [{ group: 'GROUP', dataId: 'C' }],
      },
    });

    await submitClone(['A', 'B', 'C']);

    const report = document.querySelector('[role="dialog"]');
    expect(report?.textContent).toContain('config.batchResult.cloneTitle');
    expect(report?.textContent).toContain('config.batchResult.written:1');
    expect(report?.textContent).toContain('config.batchResult.stoppedAt:GROUP/B');
    expect(report?.textContent).toContain('config.batchResult.unprocessed:1');
    expect(toast.success).not.toHaveBeenCalled();
  });

  it('shows zero unprocessed configurations when the last item stops the batch', async () => {
    vi.mocked(configApi.clone).mockResolvedValue({
      code: 0,
      message: 'success',
      data: {
        succCount: 1,
        skipCount: 0,
        failData: [{ group: 'GROUP', dataId: 'B' }],
      },
    });

    await submitClone(['A', 'B']);

    const report = document.querySelector('[role="dialog"]');
    expect(report?.textContent).toContain('config.batchResult.stoppedAt:GROUP/B');
    expect(report?.textContent).toContain('config.batchResult.unprocessed:0');
  });

  it.each(['ABORT', 'OVERWRITE'] as const)('still notifies success for a successful %s import', async (policy) => {
    vi.mocked(configApi.importFile).mockResolvedValue({ code: 0, message: 'success', data: { succCount: 1 } });

    await submitImport(policy);

    expect(toast.success).toHaveBeenCalledWith('config.importSuccess', {
      description: 'config.batchResult.written:1',
    });
    expect(toast.error).not.toHaveBeenCalled();
  });
});
