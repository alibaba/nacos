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

import { act, useEffect } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter, useNavigate } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import PromptDetailPage from '../index';

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

const state = vi.hoisted(() => {
  const listeners = new Set<() => void>();
  const fixtures: Record<string, Record<string, unknown>> = {};
  return {
    fixtures,
    governance: null as Record<string, unknown> | null,
    setGovernance(next: Record<string, unknown> | null) {
      state.governance = next;
      listeners.forEach((listener) => listener());
    },
    subscribe(listener: () => void) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    getGovernance() {
      return state.governance;
    },
  };
});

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

vi.mock('@/stores/server-store', () => ({
  useServerStore: (selector: (value: { copilotEnabled: boolean }) => unknown) =>
    selector({ copilotEnabled: false }),
}));

vi.mock('@/stores/auth-store', () => ({
  useAuthStore: () => ({ globalAdmin: false, username: 'owner' }),
}));

vi.mock('@/stores/prompt-store', async () => {
  const React = await import('react');
  const services = {
    fetchGovernanceDetail: async (namespaceId: string, promptKey: string) => {
      state.setGovernance(state.fixtures[`${namespaceId}/${promptKey}`] ?? null);
    },
    fetchVersionDetail: async () => undefined,
    submitVersion: async () => true,
    publishVersion: async () => true,
    forcePublishVersion: async () => true,
    onlineVersion: async () => true,
    offlineVersion: async () => true,
    deleteDraft: async () => true,
    updateDraft: async () => true,
    updateLabels: async () => true,
    clearCurrentPrompt: () => undefined,
  };
  const currentVersion = { status: 'online', template: 'Hello {{name}}' };
  return {
    usePromptStore: () => ({
      ...services,
      currentGovernance: React.useSyncExternalStore(
        state.subscribe,
        state.getGovernance,
        state.getGovernance,
      ),
      currentVersion,
    }),
  };
});

vi.mock('@/api/prompt', () => ({
  promptApi: {
    updateScope: vi.fn(async () => undefined),
    redraft: vi.fn(async () => undefined),
    updateBizTags: vi.fn(async () => undefined),
    updateDescription: vi.fn(async () => undefined),
    deletePrompt: vi.fn(async () => undefined),
    downloadVersion: vi.fn(async () => new Blob()),
  },
}));

vi.mock('@/components/LazyMonaco', () => ({ Editor: () => null }));
vi.mock('@/pages/promptManagement/components/PromptVersionTimeline', () => ({
  PromptVersionTimeline: () => null,
}));
vi.mock('@/pages/skillManagement/components/PipelineStatusDisplay', () => ({
  PipelineStatusDisplay: () => null,
}));
vi.mock('@/components/ai/LabelBindDialog', () => ({ LabelBindDialog: () => null }));
vi.mock('@/components/ai/AiVersionSelectOption', () => ({
  AiVersionSelectOption: () => null,
}));
vi.mock('@/components/ai/CreateDraftFromVersionButton', () => ({
  CreateDraftFromVersionButton: () => null,
}));
vi.mock('@/components/ai/VersionLifecycleActionBar', () => ({
  VersionLifecycleActionBar: () => null,
  VersionLifecycleActionDivider: () => null,
}));
vi.mock('@/components/ai/BizTagEditDialog', () => ({ BizTagEditDialog: () => null }));
vi.mock('@/components/ai/DetailTagChip', () => ({ DetailTagChip: () => null }));
vi.mock('@/components/ai/CliCommandCard', () => ({ CliCommandCard: () => null }));
vi.mock('../PromptVersionDiffPanel', () => ({ PromptVersionDiffPanel: () => null }));

vi.mock('@/components/ai/AiResourceStatusControls', () => ({
  AiResourceStatusControls: ({
    visibilityLabel,
    onVisibilityClick,
  }: {
    visibilityLabel?: string;
    onVisibilityClick?: () => void;
  }) => visibilityLabel ? (
    <button data-testid="visibility-entry" onClick={onVisibilityClick}>
      {visibilityLabel}
    </button>
  ) : null,
}));

vi.mock('@/components/ai/VisibilityAuthorizationDialog', () => ({
  VisibilityAuthorizationDialog: ({
    open,
    namespaceId,
    resourceType,
    resourceName,
  }: {
    open: boolean;
    namespaceId: string;
    resourceType: string;
    resourceName: string;
  }) => open ? (
    <div
      data-testid="visibility-dialog"
      data-namespace-id={namespaceId}
      data-resource-type={resourceType}
      data-resource-name={resourceName}
    />
  ) : null,
}));

let navigate: ReturnType<typeof useNavigate> | undefined;

function NavigationProbe() {
  const currentNavigate = useNavigate();
  useEffect(() => {
    navigate = currentNavigate;
  }, [currentNavigate]);
  return null;
}

function promptMeta(promptKey: string, owner: string) {
  return {
    promptKey,
    owner,
    scope: 'PRIVATE',
    writable: true,
    onlineCnt: 0,
    description: '',
    labels: {},
    versionDetails: [],
    bizTags: [],
    bizTagsStr: '',
  };
}

async function renderPage(
  path: string,
  entries: string[] = [path],
): Promise<{ container: HTMLDivElement; root: Root }> {
  const container = document.createElement('div');
  document.body.appendChild(container);
  const root = createRoot(container);
  await act(async () => {
    root.render(
      <MemoryRouter initialEntries={entries}>
        <PromptDetailPage />
        <NavigationProbe />
      </MemoryRouter>,
    );
  });
  return { container, root };
}

afterEach(() => {
  document.body.innerHTML = '';
  navigate = undefined;
  state.setGovernance(null);
});

describe('Prompt visibility authorization navigation', () => {
  it('closes the permission dialog when the current user can no longer manage visibility', async () => {
    state.fixtures['public/prompt-a'] = promptMeta('prompt-a', 'owner');
    state.setGovernance(state.fixtures['public/prompt-a']);

    const { container, root } = await renderPage(
      '/promptDetail?promptKey=prompt-a&namespaceId=public',
    );

    const entry = container.querySelector<HTMLButtonElement>('[data-testid="visibility-entry"]');
    expect(entry).not.toBeNull();
    await act(async () => entry?.click());
    expect(container.querySelector('[data-testid="visibility-dialog"]')).not.toBeNull();

    await act(async () => {
      state.setGovernance(promptMeta('prompt-a', 'someone-else'));
      await Promise.resolve();
    });

    expect(container.querySelector('[data-testid="visibility-entry"]')).toBeNull();
    expect(container.querySelector('[data-testid="visibility-dialog"]')).toBeNull();

    await act(async () => {
      state.setGovernance(promptMeta('prompt-a', 'owner'));
      await Promise.resolve();
    });

    expect(container.querySelector('[data-testid="visibility-entry"]')).not.toBeNull();
    expect(container.querySelector('[data-testid="visibility-dialog"]')).toBeNull();

    await act(async () => root.unmount());
  });

  it('resets the permission dialog when navigation changes the current Prompt', async () => {
    state.fixtures['public/prompt-a'] = promptMeta('prompt-a', 'owner');
    state.fixtures['other/prompt-b'] = promptMeta('prompt-b', 'someone-else');
    state.setGovernance(state.fixtures['public/prompt-a']);

    const routeA = '/promptDetail?promptKey=prompt-a&namespaceId=public';
    const routeB = '/promptDetail?promptKey=prompt-b&namespaceId=other';
    const { container, root } = await renderPage(routeA, [routeB, routeA]);

    const entry = container.querySelector<HTMLButtonElement>('[data-testid="visibility-entry"]');
    expect(entry).not.toBeNull();
    await act(async () => entry?.click());

    const dialog = container.querySelector<HTMLElement>('[data-testid="visibility-dialog"]');
    expect(dialog).not.toBeNull();
    expect(dialog?.dataset.namespaceId).toBe('public');
    expect(dialog?.dataset.resourceName).toBe('prompt-a');

    await act(async () => {
      navigate?.(-1);
      await Promise.resolve();
    });

    expect(container.textContent).toContain('prompt-b');
    expect(container.querySelector('[data-testid="visibility-entry"]')).toBeNull();
    expect(container.querySelector('[data-testid="visibility-dialog"]')).toBeNull();

    await act(async () => {
      navigate?.(1);
      await Promise.resolve();
    });

    expect(container.querySelector('[data-testid="visibility-entry"]')).not.toBeNull();
    expect(container.querySelector('[data-testid="visibility-dialog"]')).toBeNull();

    await act(async () => root.unmount());
  });
});
